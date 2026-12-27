package com.aarush.vole.engine

import com.aarush.vole.data.db.PermissionMode
import com.aarush.vole.tools.KillSwitchService
import com.aarush.vole.tools.RiskClassifier
import com.aarush.vole.tools.ToolExecResult
import com.aarush.vole.tools.ToolRisk
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

enum class AgentLoopStatus {
    IDLE,
    RUNNING,
    WAITING_APPROVAL,
    PAUSED_NEEDS_USER,
    STOPPED
}

@Serializable
data class PendingRunContinuation(
    val roomId: String,
    val botId: String,
    val originalPrompt: String,
    val excludeMessageId: Long? = null,
    val remainingSteps: List<PlannedStep> = emptyList(),
    val accumulatedOutputs: List<String> = emptyList(),
    val passIndex: Int = 1,
    val needsFollowUp: Boolean = false,
    val turboSessionId: String? = null,
    val hasUntrustedContext: Boolean = false,
    val lastScreenHash: String? = null,
    val stallRetries: Int = 0
)

data class CanonicalNode(
    val role: String,
    val text: String,
    val viewIdSuffix: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

sealed interface StallDecision {
    data object Continue : StallDecision
    data class RetryWithHint(val hint: String) : StallDecision
    data object PauseNeedsUser : StallDecision
}

/**
 * Computes a normalized SHA-256 hash of the active app UI tree (excluding status bar/clock/IME)
 * and breaks loops when consecutive mutating actions leave the screen unchanged.
 */
class LoopGuard(
    initialHash: String? = null,
    initialRetries: Int = 0
) {
    var lastHash: String? = initialHash
        private set
    var consecutiveStalls: Int = initialRetries
        private set

    fun recordAfterMutatingAction(newHash: String?): StallDecision {
        if (newHash.isNullOrBlank()) return StallDecision.Continue
        val prev = lastHash
        lastHash = newHash
        if (prev == null || prev != newHash) {
            consecutiveStalls = 0
            return StallDecision.Continue
        }
        consecutiveStalls++
        return if (consecutiveStalls == 1) {
            StallDecision.RetryWithHint(STALL_HINT)
        } else {
            StallDecision.PauseNeedsUser
        }
    }

    fun reset() {
        lastHash = null
        consecutiveStalls = 0
    }

    companion object {
        const val STALL_HINT =
            "Screen unchanged after last action — try a different target, dismiss keyboard, or ask user."

        private val EXCLUDED_PACKAGES = setOf(
            "com.android.systemui",
            "com.aarush.vole"
        )
        private val EXCLUDED_VIEW_ID_HINTS = listOf(
            "status_bar", "statusbar", "clock", "battery", "signal", "wifi", "notification_icon",
            "navigation_bar", "navbar"
        )
        private val TIME_ONLY_REGEX = Regex("^\\d{1,2}:\\d{2}(\\s*[APap][Mm])?$")

        fun canonicalScreenHash(appPackage: String, nodes: List<CanonicalNode>): String {
            val cleanPkg = appPackage.trim().lowercase()
            if (cleanPkg in EXCLUDED_PACKAGES) {
                return sha256("pkg:$cleanPkg")
            }
            val canonicalLines = nodes
                .filterNot { node ->
                    val idLow = node.viewIdSuffix.lowercase()
                    val textTrim = node.text.trim()
                    EXCLUDED_VIEW_ID_HINTS.any { idLow.contains(it) } ||
                        (node.top < 110 && TIME_ONLY_REGEX.matches(textTrim))
                }
                .map { node ->
                    val normRole = node.role.substringAfterLast('.').trim()
                    val normText = node.text.replace(Regex("\\s+"), " ").trim().take(120)
                    val normId = node.viewIdSuffix.substringAfterLast('/').substringAfterLast(":id/").trim()
                    "$normRole|$normText|$normId|${node.left},${node.top},${node.right},${node.bottom}"
                }
                .sorted()
            val payload = buildString {
                append("pkg:").append(cleanPkg).append('\n')
                canonicalLines.forEach { append(it).append('\n') }
            }
            return sha256(payload)
        }

        private fun sha256(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}

data class TurboSessionGrant(
    val sessionId: String,
    val roomId: String,
    val botId: String,
    val expiresAtMs: Long,
    val maxPasses: Int = MAX_TURBO_PASSES
) {
    companion object {
        const val MAX_TURBO_PASSES = 6
        const val DEFAULT_TTL_MS = 15L * 60L * 1000L
    }
}

/**
 * Tracks user-scoped, time-boxed Turbo session grants across multi-pass runs.
 * Immediately revocable via KillSwitchService or the floating HUD STOP button.
 */
object TurboSessionRegistry {
    private val grantsById = ConcurrentHashMap<String, TurboSessionGrant>()
    private val listeners = ConcurrentHashMap<String, () -> Unit>()

    fun grant(
        roomId: String,
        botId: String,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = TurboSessionGrant.DEFAULT_TTL_MS,
        maxPasses: Int = TurboSessionGrant.MAX_TURBO_PASSES
    ): TurboSessionGrant {
        revokeForRoom(roomId)
        val grant = TurboSessionGrant(
            sessionId = UUID.randomUUID().toString(),
            roomId = roomId,
            botId = botId,
            expiresAtMs = nowMs + ttlMs,
            maxPasses = maxPasses
        )
        grantsById[grant.sessionId] = grant
        return grant
    }

    fun activeGrant(roomId: String, botId: String, nowMs: Long = System.currentTimeMillis()): TurboSessionGrant? {
        if (KillSwitchService.isKilled.get()) return null
        val grant = grantsById.values.firstOrNull { it.roomId == roomId && it.botId == botId } ?: return null
        if (nowMs > grant.expiresAtMs) {
            grantsById.remove(grant.sessionId)
            return null
        }
        return grant
    }

    fun isActive(
        roomId: String,
        botId: String,
        pass: Int,
        sessionId: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (KillSwitchService.isKilled.get()) return false
        val grant = if (sessionId != null) grantsById[sessionId] else activeGrant(roomId, botId, nowMs)
        if (grant == null) return false
        if (grant.roomId != roomId || grant.botId != botId) return false
        if (nowMs > grant.expiresAtMs) {
            grantsById.remove(grant.sessionId)
            return false
        }
        return pass in 1..grant.maxPasses
    }

    fun revoke(sessionId: String) {
        grantsById.remove(sessionId)
    }

    fun revokeForRoom(roomId: String) {
        grantsById.entries.removeIf { it.value.roomId == roomId }
    }

    fun revokeAll() {
        grantsById.clear()
        listeners.values.forEach { cb -> runCatching { cb() } }
    }

    fun registerRevokeListener(id: String, callback: () -> Unit) {
        listeners[id] = callback
    }

    fun unregisterRevokeListener(id: String) {
        listeners.remove(id)
    }
}

sealed interface TurnOutcome {
    data object Completed : TurnOutcome
    data class PausedForApproval(
        val pendingStep: PlannedStep,
        val riskReason: String,
        val continuation: PendingRunContinuation
    ) : TurnOutcome
    data class PausedNeedsUser(val reason: String) : TurnOutcome
    data class Stopped(val reason: String) : TurnOutcome
}

data class HudStepProgress(
    val active: Boolean = false,
    val label: String = "",
    val currentStep: Int = 0,
    val totalSteps: Int = 0,
    val passIndex: Int = 1,
    val maxPasses: Int = 1
)

/**
 * Shared execution state for the cross-app floating HUD and MainActivity.
 */
object AgentExecutionHudState {
    private val _state = AtomicReference(HudStepProgress())
    val stateFlow = kotlinx.coroutines.flow.MutableStateFlow(HudStepProgress())

    fun update(progress: HudStepProgress) {
        _state.set(progress)
        stateFlow.value = progress
    }

    fun clear() {
        val idle = HudStepProgress(active = false)
        _state.set(idle)
        stateFlow.value = idle
    }
}

/**
 * Pure coroutine orchestration engine for multi-step plans, approval continuation,
 * time-boxed Turbo sessions, and canonical screen-hash stall detection.
 */
class AgentLoopRunner(
    private val maxNormalPasses: Int = 2,
    private val maxTurboPasses: Int = TurboSessionGrant.MAX_TURBO_PASSES,
    private val planTurn: suspend (
        prompt: String,
        excludeMessageId: Long?,
        followUpContext: String?,
        pass: Int
    ) -> HeavyPlanResponse?,
    private val executeStep: suspend (step: PlannedStep, approved: Boolean) -> ToolExecResult,
    private val onToolResult: suspend (step: PlannedStep, out: ToolExecResult, durationMs: Long) -> Unit = { _, _, _ -> },
    private val saveContinuation: suspend (PendingRunContinuation) -> Unit,
    private val loadContinuation: suspend (String) -> PendingRunContinuation?,
    private val deleteContinuation: suspend (String) -> Unit,
    private val onMessage: suspend (senderName: String, body: String) -> Unit,
    private val onStatus: suspend (AgentLoopStatus, String) -> Unit = { _, _ -> },
    private val onSettle: suspend (PlannedStep) -> Unit = {},
    private val screenHashProvider: () -> String? = { null },
    private val activePackageProvider: () -> String = { "" },
    private val onQueueApproval: suspend (PlannedStep, String, Long) -> Unit = { _, _, _ -> },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val shouldStop: () -> Boolean = { KillSwitchService.isKilled.get() }
) {
    suspend fun runTurn(
        roomId: String,
        botId: String,
        prompt: String,
        excludeMessageId: Long? = null,
        followUpContext: String? = null,
        pass: Int = 1,
        mode: PermissionMode,
        allowIntents: Boolean,
        allowTermux: Boolean,
        allowAccessibility: Boolean,
        turboSessionActive: Boolean,
        turboSessionId: String? = null,
        hasUntrustedContext: Boolean = !followUpContext.isNullOrBlank(),
        priorScreenHash: String? = null,
        priorStallRetries: Int = 0
    ): TurnOutcome {
        if (shouldStop()) {
            onStatus(AgentLoopStatus.STOPPED, "Kill switch active")
            AgentExecutionHudState.clear()
            return TurnOutcome.Stopped("Kill switch active")
        }
        val activeTurbo = turboSessionActive && (
            turboSessionId == null || TurboSessionRegistry.isActive(roomId, botId, pass, turboSessionId, nowMs())
        )
        val maxPasses = if (activeTurbo) maxTurboPasses else maxNormalPasses
        val effectiveMode = if (activeTurbo) PermissionMode.TURBO else if (mode == PermissionMode.TURBO) PermissionMode.AUTO_SAFE else mode

        onStatus(AgentLoopStatus.RUNNING, "Planning pass $pass/$maxPasses…")
        AgentExecutionHudState.update(
            HudStepProgress(active = true, label = "Planning…", currentStep = 0, totalSteps = 0, passIndex = pass, maxPasses = maxPasses)
        )

        val plan = planTurn(prompt, excludeMessageId, followUpContext, pass)
            ?: run {
                AgentExecutionHudState.clear()
                onStatus(AgentLoopStatus.IDLE, "")
                return TurnOutcome.Completed
            }

        val guard = LoopGuard(initialHash = priorScreenHash, initialRetries = priorStallRetries)
        return executeStepList(
            roomId = roomId,
            botId = botId,
            originalPrompt = prompt,
            excludeMessageId = excludeMessageId,
            steps = plan.steps,
            accumulatedOutputs = mutableListOf(),
            passIndex = pass,
            needsFollowUp = plan.needsFollowUp,
            mode = effectiveMode,
            rawMode = mode,
            allowIntents = allowIntents,
            allowTermux = allowTermux,
            allowAccessibility = allowAccessibility,
            turboSessionActive = activeTurbo,
            turboSessionId = turboSessionId,
            hasUntrustedContext = hasUntrustedContext,
            guard = guard
        )
    }

    suspend fun resumeAfterApproval(
        roomId: String,
        botId: String,
        approvedStep: PlannedStep,
        mode: PermissionMode,
        allowIntents: Boolean,
        allowTermux: Boolean,
        allowAccessibility: Boolean
    ): TurnOutcome {
        if (shouldStop()) {
            deleteContinuation(roomId)
            onMessage("Vole Guard", "Blocked: Kill switch is active.")
            onStatus(AgentLoopStatus.STOPPED, "Kill switch active")
            AgentExecutionHudState.clear()
            return TurnOutcome.Stopped("Kill switch active")
        }

        val cont = loadContinuation(roomId)
        val t0 = nowMs()
        val firstOut = executeStep(approvedStep, true)
        val dt = (nowMs() - t0).coerceAtLeast(0L)
        onToolResult(approvedStep, firstOut, dt)

        if (cont == null) {
            AgentExecutionHudState.clear()
            onStatus(AgentLoopStatus.IDLE, "")
            return TurnOutcome.Completed
        }

        val outputs = cont.accumulatedOutputs.toMutableList()
        outputs.add("${approvedStep.layer}.${approvedStep.tool}: ${firstOut.output.take(1200)}")
        val readUntrusted = cont.hasUntrustedContext || isUntrustedReadStep(approvedStep)
        val stopOnError = !approvedStep.onError.equals("continue", ignoreCase = true)

        if (!firstOut.ok && stopOnError) {
            deleteContinuation(roomId)
            if (cont.remainingSteps.isNotEmpty()) {
                onMessage("Vole Guard", "Stopped: ${approvedStep.layer}.${approvedStep.tool} failed, so ${cont.remainingSteps.size} remaining step(s) were skipped.")
            }
            AgentExecutionHudState.clear()
            onStatus(AgentLoopStatus.IDLE, "")
            return TurnOutcome.Completed
        }

        val guard = LoopGuard(initialHash = cont.lastScreenHash, initialRetries = cont.stallRetries)
        if (isMutatingUiStep(approvedStep)) {
            onSettle(approvedStep)
            when (val stall = guard.recordAfterMutatingAction(screenHashProvider())) {
                is StallDecision.RetryWithHint -> {
                    deleteContinuation(roomId)
                    outputs.add("[LOOP_GUARD] ${stall.hint}")
                    return runTurn(
                        roomId = roomId,
                        botId = botId,
                        prompt = cont.originalPrompt,
                        excludeMessageId = cont.excludeMessageId,
                        followUpContext = outputs.joinToString("\n---\n"),
                        pass = cont.passIndex + 1,
                        mode = mode,
                        allowIntents = allowIntents,
                        allowTermux = allowTermux,
                        allowAccessibility = allowAccessibility,
                        turboSessionActive = cont.turboSessionId != null,
                        turboSessionId = cont.turboSessionId,
                        hasUntrustedContext = true,
                        priorScreenHash = guard.lastHash,
                        priorStallRetries = guard.consecutiveStalls
                    )
                }
                StallDecision.PauseNeedsUser -> {
                    deleteContinuation(roomId)
                    onMessage("Vole Guard", "Paused: screen stayed unchanged after retry. Please check the app and reply to continue.")
                    onStatus(AgentLoopStatus.PAUSED_NEEDS_USER, "Screen unchanged")
                    AgentExecutionHudState.clear()
                    return TurnOutcome.PausedNeedsUser("Screen unchanged")
                }
                StallDecision.Continue -> Unit
            }
        } else if (cont.remainingSteps.isNotEmpty() || cont.needsFollowUp) {
            onSettle(approvedStep)
        }

        val turboStillActive = cont.turboSessionId != null &&
            TurboSessionRegistry.isActive(roomId, botId, cont.passIndex, cont.turboSessionId, nowMs())
        val effectiveMode = if (turboStillActive) PermissionMode.TURBO else if (mode == PermissionMode.TURBO) PermissionMode.AUTO_SAFE else mode

        return executeStepList(
            roomId = roomId,
            botId = botId,
            originalPrompt = cont.originalPrompt,
            excludeMessageId = cont.excludeMessageId,
            steps = cont.remainingSteps,
            accumulatedOutputs = outputs,
            passIndex = cont.passIndex,
            needsFollowUp = cont.needsFollowUp,
            mode = effectiveMode,
            rawMode = mode,
            allowIntents = allowIntents,
            allowTermux = allowTermux,
            allowAccessibility = allowAccessibility,
            turboSessionActive = turboStillActive,
            turboSessionId = cont.turboSessionId,
            hasUntrustedContext = readUntrusted,
            guard = guard
        )
    }

    suspend fun abortOnDeny(roomId: String, deniedToolName: String) {
        deleteContinuation(roomId)
        TurboSessionRegistry.revokeForRoom(roomId)
        onMessage("Vole Guard", "Denied $deniedToolName — paused sequence.")
        onStatus(AgentLoopStatus.IDLE, "Denied")
        AgentExecutionHudState.clear()
    }

    private suspend fun executeStepList(
        roomId: String,
        botId: String,
        originalPrompt: String,
        excludeMessageId: Long?,
        steps: List<PlannedStep>,
        accumulatedOutputs: MutableList<String>,
        passIndex: Int,
        needsFollowUp: Boolean,
        mode: PermissionMode,
        rawMode: PermissionMode,
        allowIntents: Boolean,
        allowTermux: Boolean,
        allowAccessibility: Boolean,
        turboSessionActive: Boolean,
        turboSessionId: String?,
        hasUntrustedContext: Boolean,
        guard: LoopGuard
    ): TurnOutcome {
        val maxPasses = if (turboSessionActive) maxTurboPasses else maxNormalPasses
        var untrustedSeen = hasUntrustedContext
        var stallHint: String? = null
        var stoppedEarly = false

        for ((index, step) in steps.withIndex()) {
            if (shouldStop()) {
                deleteContinuation(roomId)
                onMessage("Vole Guard", "Stopped: kill switch is active.")
                onStatus(AgentLoopStatus.STOPPED, "Kill switch active")
                AgentExecutionHudState.clear()
                return TurnOutcome.Stopped("Kill switch active")
            }

            AgentExecutionHudState.update(
                HudStepProgress(
                    active = true,
                    label = humanLabelFor(step),
                    currentStep = index + 1,
                    totalSteps = steps.size,
                    passIndex = passIndex,
                    maxPasses = maxPasses
                )
            )

            val risk = RiskClassifier.classify(
                step = step,
                mode = mode,
                allowIntents = allowIntents,
                allowTermux = allowTermux,
                allowAccessibility = allowAccessibility,
                turboSessionActive = turboSessionActive,
                hasUntrustedContext = untrustedSeen,
                userPrompt = originalPrompt,
                activePackage = activePackageProvider()
            )
            val stopOnError = !step.onError.equals("continue", ignoreCase = true)
            val remaining = steps.drop(index + 1)

            if (risk.risk == ToolRisk.BLOCKED) {
                onMessage("Vole Guard", "Blocked ${step.layer}.${step.tool}: ${risk.reason}")
                if (stopOnError) {
                    if (remaining.isNotEmpty()) {
                        onMessage("Vole Guard", "Skipped ${remaining.size} remaining step(s).")
                    }
                    stoppedEarly = true
                    break
                }
                continue
            }

            if (risk.risk == ToolRisk.CONFIRM) {
                val continuation = PendingRunContinuation(
                    roomId = roomId,
                    botId = botId,
                    originalPrompt = originalPrompt,
                    excludeMessageId = excludeMessageId,
                    remainingSteps = remaining,
                    accumulatedOutputs = accumulatedOutputs.toList(),
                    passIndex = passIndex,
                    needsFollowUp = needsFollowUp,
                    turboSessionId = if (turboSessionActive) turboSessionId else null,
                    hasUntrustedContext = untrustedSeen,
                    lastScreenHash = guard.lastHash,
                    stallRetries = guard.consecutiveStalls
                )
                saveContinuation(continuation)
                onQueueApproval(step, risk.reason, nowMs() + index)
                onStatus(AgentLoopStatus.WAITING_APPROVAL, "Waiting for approval: ${step.tool}")
                AgentExecutionHudState.update(
                    HudStepProgress(
                        active = true,
                        label = "Approval: ${step.tool}",
                        currentStep = index + 1,
                        totalSteps = steps.size,
                        passIndex = passIndex,
                        maxPasses = maxPasses
                    )
                )
                return TurnOutcome.PausedForApproval(step, risk.reason, continuation)
            }

            val t0 = nowMs()
            val out = executeStep(step, turboSessionActive)
            val dt = (nowMs() - t0).coerceAtLeast(0L)
            onToolResult(step, out, dt)
            accumulatedOutputs.add("${step.layer}.${step.tool}: ${out.output.take(1200)}")
            if (isUntrustedReadStep(step)) untrustedSeen = true

            if (!out.ok && stopOnError) {
                if (remaining.isNotEmpty()) {
                    onMessage("Vole Guard", "Stopped: ${step.layer}.${step.tool} failed, so ${remaining.size} remaining step(s) were skipped.")
                }
                stoppedEarly = true
                break
            }

            if (remaining.isNotEmpty() || needsFollowUp) {
                onSettle(step)
            }

            if (isMutatingUiStep(step)) {
                when (val stall = guard.recordAfterMutatingAction(screenHashProvider())) {
                    is StallDecision.RetryWithHint -> {
                        stallHint = stall.hint
                        accumulatedOutputs.add("[LOOP_GUARD] ${stall.hint}")
                        break
                    }
                    StallDecision.PauseNeedsUser -> {
                        deleteContinuation(roomId)
                        onMessage("Vole Guard", "Paused: screen stayed unchanged after retry. Please check the app and reply to continue.")
                        onStatus(AgentLoopStatus.PAUSED_NEEDS_USER, "Screen unchanged")
                        AgentExecutionHudState.clear()
                        return TurnOutcome.PausedNeedsUser("Screen unchanged")
                    }
                    StallDecision.Continue -> Unit
                }
            }
        }

        deleteContinuation(roomId)
        val shouldFollowUp = (needsFollowUp || stallHint != null) &&
            !stoppedEarly &&
            passIndex < maxPasses &&
            accumulatedOutputs.isNotEmpty() &&
            !shouldStop()

        if (shouldFollowUp) {
            return runTurn(
                roomId = roomId,
                botId = botId,
                prompt = originalPrompt,
                excludeMessageId = excludeMessageId,
                followUpContext = accumulatedOutputs.joinToString("\n---\n"),
                pass = passIndex + 1,
                mode = rawMode,
                allowIntents = allowIntents,
                allowTermux = allowTermux,
                allowAccessibility = allowAccessibility,
                turboSessionActive = turboSessionActive,
                turboSessionId = turboSessionId,
                hasUntrustedContext = untrustedSeen,
                priorScreenHash = guard.lastHash,
                priorStallRetries = guard.consecutiveStalls
            )
        }

        AgentExecutionHudState.clear()
        onStatus(AgentLoopStatus.IDLE, "")
        return TurnOutcome.Completed
    }

    private fun isMutatingUiStep(step: PlannedStep): Boolean =
        step.layer.equals("accessibility", ignoreCase = true) &&
            step.tool.lowercase() in setOf("tap", "type", "scroll", "click_at")

    private fun isUntrustedReadStep(step: PlannedStep): Boolean =
        (step.layer.equals("accessibility", ignoreCase = true) && step.tool.lowercase() in setOf("snapshot", "screenshot")) ||
            (step.layer.equals("intent", ignoreCase = true) && step.tool.lowercase() in setOf("clipboard_get", "workspace_read")) ||
            (step.layer.equals("termux", ignoreCase = true))

    private fun humanLabelFor(step: PlannedStep): String = when (step.tool.lowercase()) {
        "open_app" -> "Opening ${step.args["package"]?.substringAfterLast('.') ?: "app"}…"
        "prefill_whatsapp" -> "Drafting WhatsApp…"
        "prefill_sms" -> "Drafting SMS…"
        "lookup_contact" -> "Looking up ${step.args["query"].orEmpty().take(18)}…"
        "snapshot" -> "Reading screen…"
        "screenshot" -> "Capturing screen…"
        "tap" -> "Tapping ${(step.args["target"] ?: step.args["label"]).orEmpty().take(18)}…"
        "type" -> "Typing text…"
        "scroll" -> "Scrolling ${step.args["direction"].orEmpty()}…"
        "back" -> "Going back…"
        else -> "${step.layer}.${step.tool}…"
    }
}
