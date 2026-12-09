package com.aarush.vole

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aarush.vole.data.db.*
import com.aarush.vole.engine.*
import com.aarush.vole.tools.*
import com.aarush.vole.ui.screens.*
import com.aarush.vole.ui.theme.ThemeMode
import com.aarush.vole.ui.theme.VoleTheme
import com.aarush.vole.ui.theme.VoleThemeTokens
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.util.UUID

class MainActivity : ComponentActivity() {
    // Text shared into Vole from another app's share sheet, waiting to land in a chat draft.
    private val sharedText = mutableStateOf<String?>(null)
    // Bumped on every resume so status that can change outside the app (accessibility, quotas) refreshes.
    private val resumeTick = mutableIntStateOf(0)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { KillSwitchService.start(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as VoleApp
        val dao = app.db.dao()
        sharedText.value = extractSharedText(intent)
        startKillSwitchNotification()

        setContent {
            var themeMode by remember { mutableStateOf(runCatching { ThemeMode.valueOf(app.vault.themeMode) }.getOrDefault(ThemeMode.SYSTEM)) }
            VoleTheme(mode = themeMode) {
                val scope = rememberCoroutineScope()
                val bots by dao.observeBots().collectAsState(initial = emptyList())
                var selectedTab by remember { mutableIntStateOf(0) }
                var activeBotId by remember { mutableStateOf<String?>(null) }
                var showStudio by remember { mutableStateOf(false) }
                var editingBot by remember { mutableStateOf<BotEntity?>(null) }
                var termuxOnline by remember { mutableStateOf(false) }
                val killed by KillSwitchService.killedState.collectAsState()
                var orUsed by remember { mutableIntStateOf(0) }
                var gemUsed by remember { mutableIntStateOf(0) }
                var thinking by remember { mutableStateOf(false) }
                var chatDraft by remember { mutableStateOf<String?>(null) }
                val tick = resumeTick.intValue

                LaunchedEffect(tick) {
                    val today = LocalDate.now().toString()
                    orUsed = dao.countDailyRequests(ProviderKind.OPENROUTER_FREE, today)
                    gemUsed = dao.countDailyRequests(ProviderKind.GEMINI_FREE, today)
                }

                // Shared text opens the current chat, or the first agent, with the text as a draft.
                val pendingShare = sharedText.value
                LaunchedEffect(pendingShare, bots) {
                    if (pendingShare != null && (activeBotId != null || bots.isNotEmpty())) {
                        showStudio = false
                        if (activeBotId == null) activeBotId = bots.first().id
                        chatDraft = pendingShare
                        sharedText.value = null
                    }
                }

                // System back closes the studio / chat instead of leaving the app.
                BackHandler(enabled = showStudio || activeBotId != null) {
                    if (showStudio) {
                        showStudio = false
                        editingBot = null
                    } else {
                        activeBotId = null
                    }
                }

                Scaffold(
                    containerColor = VoleThemeTokens.colors.paper,
                    bottomBar = {
                        if (activeBotId == null && !showStudio) {
                            NavigationBar(containerColor = VoleThemeTokens.colors.paper, tonalElevation = 0.dp) {
                                NavigationBarItem(
                                    selected = selectedTab == 0,
                                    onClick = { selectedTab = 0 },
                                    icon = { Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = "Roster") },
                                    label = { Text("Roster") }
                                )
                                NavigationBarItem(
                                    selected = selectedTab == 1,
                                    onClick = { selectedTab = 1 },
                                    icon = { Icon(Icons.Outlined.Tune, contentDescription = "Control") },
                                    label = { Text("Control") }
                                )
                                NavigationBarItem(
                                    selected = selectedTab == 2,
                                    onClick = { selectedTab = 2 },
                                    icon = { Icon(Icons.Outlined.Key, contentDescription = "Vault") },
                                    label = { Text("Vault") }
                                )
                            }
                        }
                    }
                ) { pad ->
                    Surface(modifier = Modifier.padding(pad), color = VoleThemeTokens.colors.paper) {
                        val current = bots.find { it.id == activeBotId }
                        if (showStudio) {
                            BotStudioScreen(
                                existing = editingBot,
                                onBack = { showStudio = false; editingBot = null },
                                onSave = { saved ->
                                    scope.launch { dao.upsertBot(saved) }
                                    showStudio = false
                                    editingBot = null
                                },
                                onImportJson = { raw ->
                                    MausBotImporter.parseToBot(raw).fold(
                                        onSuccess = { imported ->
                                            scope.launch { dao.upsertBot(imported) }
                                            showStudio = false
                                            editingBot = null
                                            null
                                        },
                                        onFailure = { err -> "Couldn't import: ${err.message ?: "invalid JSON"}" }
                                    )
                                }
                            )
                        } else if (current != null) {
                            val roomId = "dm_${current.id}"
                            val msgs by dao.observeMessages(roomId).collectAsState(initial = emptyList())
                            val approvals by dao.observePendingApprovals(roomId).collectAsState(initial = emptyList())

                            suspend fun say(senderId: String, senderName: String, body: String) {
                                dao.insertMessage(MessageEntity(roomId = roomId, senderId = senderId, senderName = senderName, isUser = false, body = body))
                            }
                            suspend fun botSays(body: String) = say(current.id, current.name, body)
                            suspend fun guardSays(body: String) = say("guard", "Vole Guard", body)
                            suspend fun toolSays(step: PlannedStep, out: ToolExecResult) =
                                say("guard", "Tool Output", "${step.layer}.${step.tool}${if (out.ok) "" else " (failed)"}\n${out.output.take(4_000)}")

                            ChatScreen(
                                bot = current,
                                messages = msgs,
                                approvals = approvals,
                                thinking = thinking,
                                initialDraft = chatDraft,
                                onDraftConsumed = { chatDraft = null },
                                onBack = { activeBotId = null },
                                onSend = onSend@{ prompt ->
                                    if (thinking) return@onSend
                                    thinking = true
                                    scope.launch {
                                        try {
                                            dao.insertMessage(MessageEntity(roomId = roomId, senderId = "user", senderName = "You", isUser = true, body = prompt))
                                            if (current.provider == ProviderKind.TERMUX_CLI) {
                                                botSays("The Termux CLI engine isn't supported yet. Edit this agent and switch it to Gemini or OpenRouter.")
                                                return@launch
                                            }
                                            val today = LocalDate.now().toString()
                                            val minute = System.currentTimeMillis() / 60_000L
                                            val availableProviders = app.vault.availableCloudProviders()
                                            val dailyCounts = availableProviders.associateWith { dao.countDailyRequests(it, today) }
                                            val minuteCounts = availableProviders.associateWith { dao.countMinuteRequests(it, minute) }
                                            val route = app.governor.decideMultiRoute(
                                                requestedProvider = current.provider,
                                                requestedModel = current.modelId,
                                                dailyCounts = dailyCounts,
                                                minuteCounts = minuteCounts,
                                                availableProviders = availableProviders
                                            )
                                            when (route) {
                                                is RouteDecision.Exhausted -> botSays(
                                                    if (!app.vault.hasAnyApiKey()) "Add at least one API key in the Vault tab first." else route.reason
                                                )
                                                is RouteDecision.Backoff -> botSays(route.reason)
                                                is RouteDecision.Proceed -> {
                                                    val fts = HeavyRequestPlanner.sanitizeFtsQuery(prompt)
                                                    val facts = if (fts.isNotBlank()) runCatching { dao.searchMemory(current.id, fts) }.getOrDefault(emptyList()) else emptyList()
                                                    // Drop the newest row (the prompt we just saved) so it isn't sent twice.
                                                    val recent = dao.recentMessages(roomId, 11).drop(1).reversed().map { it.senderName to it.body }
                                                    val sys = HeavyRequestPlanner.buildSystemInstruction(current.name, current.systemPrompt, current.allowIntents, current.allowTermux, current.allowAccessibility)
                                                    val payload = HeavyRequestPlanner.buildHeavyUserPayload(prompt, facts, recent)
                                                    var activeProvider = route.provider
                                                    var activeModel = route.modelId
                                                    var advisory = route.advisory
                                                    var resp = app.llm.callHeavy(activeProvider, activeModel, app.vault.keyFor(activeProvider), sys, payload, app.vault.cloudflareAccountId)
                                                    if (!resp.ok && (resp.httpCode == 404 || resp.httpCode == 429 || resp.httpCode in 500..504)) {
                                                        for (fallback in app.governor.runtimeFailoverCandidates(activeProvider, availableProviders)) {
                                                            val nextModel = QuotaGovernor.defaultModelFor(fallback)
                                                            val attempt = app.llm.callHeavy(fallback, nextModel, app.vault.keyFor(fallback), sys, payload, app.vault.cloudflareAccountId)
                                                            if (attempt.ok) {
                                                                advisory = "${QuotaGovernor.labelFor(activeProvider)} returned HTTP ${resp.httpCode}; failed over to ${QuotaGovernor.labelFor(fallback)}."
                                                                activeProvider = fallback
                                                                activeModel = nextModel
                                                                resp = attempt
                                                                break
                                                            }
                                                        }
                                                    }
                                                    if (!resp.ok) {
                                                        val errText = if (resp.httpCode == 429) {
                                                            val waitSec = (app.governor.computeRetryDelayMs(0, resp.retryAfterSec) / 1000L).coerceAtLeast(2L)
                                                            "Rate limited (HTTP 429). Wait ~${waitSec}s and try again."
                                                        } else {
                                                            "Error: ${resp.error}"
                                                        }
                                                        botSays(errText)
                                                        return@launch
                                                    }
                                                    val plan = HeavyRequestPlanner.parsePlan(resp.rawText)
                                                    dao.logQuota(QuotaLedgerEntity(provider = activeProvider, modelId = activeModel, dayKey = today, minuteBucket = minute, stepsCoalesced = plan.steps.size.coerceAtLeast(1), estPromptTokens = payload.length / 4))
                                                    orUsed = dao.countDailyRequests(ProviderKind.OPENROUTER_FREE, today)
                                                    gemUsed = dao.countDailyRequests(ProviderKind.GEMINI_FREE, today)
                                                    plan.memoryPatch.forEach { fact -> dao.insertMemoryFact(MemoryFtsEntity(current.id, fact)) }
                                                    val prefix = advisory?.let { "[$it]\n\n" }.orEmpty()
                                                    dao.insertMessage(MessageEntity(roomId = roomId, senderId = current.id, senderName = current.name, isUser = false, body = prefix + plan.reply, planJson = resp.rawText, requestCostUnits = 1))

                                                    // Run the plan in order. Once a step needs approval, every later step
                                                    // waits for approval too, so nothing runs ahead of it.
                                                    var waitingOnApproval = false
                                                    val baseTime = System.currentTimeMillis()
                                                    for ((index, step) in plan.steps.withIndex()) {
                                                        val risk = RiskClassifier.classify(step, current.permissionMode, current.allowIntents, current.allowTermux, current.allowAccessibility)
                                                        val stopOnError = !step.onError.equals("continue", ignoreCase = true)
                                                        val remaining = plan.steps.size - index - 1
                                                        if (risk.risk == ToolRisk.BLOCKED) {
                                                            guardSays("Blocked ${step.layer}.${step.tool}: ${risk.reason}")
                                                            if (stopOnError) {
                                                                if (remaining > 0) guardSays("Skipped $remaining remaining step(s).")
                                                                break
                                                            }
                                                            continue
                                                        }
                                                        if (risk.risk == ToolRisk.CONFIRM || waitingOnApproval) {
                                                            dao.upsertApproval(ApprovalEntity(
                                                                id = UUID.randomUUID().toString(),
                                                                roomId = roomId,
                                                                botId = current.id,
                                                                layer = step.layer,
                                                                toolName = step.tool,
                                                                summary = step.args.entries.joinToString(" ") { "${it.key}=${it.value}" }.ifBlank { step.tool },
                                                                payloadJson = Json.encodeToString(step),
                                                                riskReason = if (risk.risk == ToolRisk.CONFIRM) risk.reason else "Runs after an earlier step that needs approval.",
                                                                createdAt = baseTime + index
                                                            ))
                                                            waitingOnApproval = true
                                                            continue
                                                        }
                                                        val out = executeStep(app, step, approved = false)
                                                        toolSays(step, out)
                                                        if (!out.ok && stopOnError) {
                                                            if (remaining > 0) guardSays("Stopped: ${step.layer}.${step.tool} failed, so $remaining remaining step(s) were skipped.")
                                                            break
                                                        }
                                                    }
                                                }
                                            }
                                        } finally {
                                            thinking = false
                                        }
                                    }
                                },
                                onApprove = { item ->
                                    scope.launch {
                                        if (item.status != ApprovalStatus.PENDING) return@launch
                                        // Re-read the bot so layer toggles changed since the request still apply.
                                        val bot = dao.getBot(item.botId) ?: current
                                        val layerAllowed = when (item.layer.lowercase()) {
                                            "intent" -> bot.allowIntents
                                            "termux" -> bot.allowTermux
                                            "accessibility" -> bot.allowAccessibility
                                            else -> false
                                        }
                                        if (!layerAllowed) {
                                            dao.setApprovalStatus(item.id, ApprovalStatus.DENIED)
                                            guardSays("Denied: ${item.layer} layer is disabled for ${bot.name}.")
                                            return@launch
                                        }
                                        if (KillSwitchService.isKilled.get()) {
                                            guardSays("Blocked: Kill switch is active.")
                                            return@launch
                                        }
                                        // Atomic claim: a double tap can't run the same action twice.
                                        if (dao.claimApproval(item.id) == 0) return@launch
                                        val step = runCatching { Json.decodeFromString<PlannedStep>(item.payloadJson) }.getOrNull()
                                        if (step == null) {
                                            guardSays("Couldn't run ${item.layer}.${item.toolName}: malformed payload.")
                                            return@launch
                                        }
                                        toolSays(step, executeStep(app, step, approved = true))
                                    }
                                },
                                onDeny = { item ->
                                    scope.launch { dao.setApprovalStatus(item.id, ApprovalStatus.DENIED) }
                                }
                            )
                        } else {
                            when (selectedTab) {
                                0 -> RosterScreen(bots, orUsed, gemUsed, onOpenBot = { activeBotId = it.id }, onNewBot = { editingBot = null; showStudio = true }, onEditBot = { editingBot = it; showStudio = true })
                                1 -> ControlCenterScreen(
                                    termuxConnected = termuxOnline,
                                    accessibilityActive = remember(tick) { VoleAccessibilityService.activeInstance != null },
                                    killSwitchActive = killed,
                                    onToggleKillSwitch = { KillSwitchService.setKilled(this@MainActivity, !killed) },
                                    onPingTermux = { scope.launch { termuxOnline = app.termux.health().ok } },
                                    onOpenAccessibilitySettings = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                                )
                                else -> QuotaSettingsScreen(
                                    openRouterUsed = orUsed,
                                    geminiUsed = gemUsed,
                                    vault = app.vault,
                                    themeMode = themeMode,
                                    onThemeChange = { next -> themeMode = next; app.vault.themeMode = next.name }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        extractSharedText(intent)?.let { sharedText.value = it }
    }

    private fun extractSharedText(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND) return null
        return intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }?.take(4_000)
    }

    private fun startKillSwitchNotification() {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else KillSwitchService.start(this)
    }

    /** Runs one planned step on its layer. [approved] is true only after the user tapped Allow. */
    private suspend fun executeStep(app: VoleApp, step: PlannedStep, approved: Boolean): ToolExecResult {
        if (KillSwitchService.isKilled.get()) return ToolExecResult(false, "Blocked: kill switch is active.")
        return when (step.layer.lowercase()) {
            "intent" -> app.intentTools.execute(step.tool, step.args)
            "termux" -> when (step.tool.lowercase()) {
                "files_list" -> app.termux.listFiles(step.args["path"].orEmpty())
                "batch" -> app.termux.batch(RiskClassifier.batchCommands(step), approved)
                else -> app.termux.exec(step.args["command"].orEmpty(), approved)
            }
            "accessibility" -> {
                val svc = VoleAccessibilityService.activeInstance
                    ?: return ToolExecResult(false, "Accessibility service not enabled. Turn on Vole Phone Control in Control → Configure.")
                when (step.tool.lowercase()) {
                    "snapshot" -> ToolExecResult(true, svc.compactUiSnapshot())
                    "tap" -> svc.tapByLabel(step.args["label"].orEmpty())
                    "type" -> svc.typeIntoFocused(step.args["text"].orEmpty())
                    "scroll" -> svc.scroll(step.args["direction"].orEmpty())
                    "back", "home" -> svc.navigate(step.tool)
                    else -> ToolExecResult(false, "Unsupported accessibility action: ${step.tool}")
                }
            }
            else -> ToolExecResult(false, "Unknown layer: ${step.layer}")
        }
    }
}
