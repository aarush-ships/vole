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
import androidx.activity.enableEdgeToEdge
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.util.UUID

class MainActivity : ComponentActivity() {
    private val sharedText = mutableStateOf<String?>(null)
    private val resumeTick = mutableIntStateOf(0)
    private val isRecordingState = mutableStateOf(false)
    private var pendingAudioAction: (() -> Unit)? = null
    private var voiceErrorHook: ((String) -> Unit)? = null

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) KillSwitchService.start(this)
        }

    private val audioPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = pendingAudioAction
            pendingAudioAction = null
            if (granted) {
                action?.invoke()
            } else {
                voiceErrorHook?.invoke("Microphone permission denied.")
            }
        }

    private val contactsPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* Result checked on next lookup_contact */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as VoleApp
        val dao = app.db.dao()
        sharedText.value = extractSharedText(intent)
        startKillSwitchNotification()

        setContent {
            var themeMode by remember { mutableStateOf(runCatching { ThemeMode.valueOf(app.vault.themeMode) }.getOrDefault(ThemeMode.SYSTEM)) }
            VoleTheme(mode = themeMode) {
                val scope = rememberCoroutineScope()
                val bots by dao.observeBots().collectAsState(initial = emptyList())
                val rooms by dao.observeRooms().collectAsState(initial = emptyList())
                val routines by dao.observeRoutines().collectAsState(initial = emptyList())
                var selectedTab by remember { mutableIntStateOf(0) }
                var activeRoomId by remember { mutableStateOf<String?>(null) }
                var showStudio by remember { mutableStateOf(false) }
                var editingBot by remember { mutableStateOf<BotEntity?>(null) }
                var showGroupStudio by remember { mutableStateOf(false) }
                var editingGroup by remember { mutableStateOf<RoomEntity?>(null) }
                var termuxOnline by remember { mutableStateOf(false) }
                var termuxPinging by remember { mutableStateOf(false) }
                var termuxStatusDetail by remember { mutableStateOf<String?>(null) }
                val killed by KillSwitchService.killedState.collectAsState()
                val fgsActive by KillSwitchService.serviceActiveState.collectAsState()
                val accessibilityActive by VoleAccessibilityService.activeState.collectAsState()
                var globalTurboEnabled by remember { mutableStateOf(app.vault.turboModeEnabled) }
                var turboRooms by remember { mutableStateOf<Set<String>>(emptySet()) }
                val runningJobs = remember { mutableStateMapOf<String, Job>() }
                var orUsed by remember { mutableIntStateOf(0) }
                var gemUsed by remember { mutableIntStateOf(0) }
                var thinkingRooms by remember { mutableStateOf<Set<String>>(emptySet()) }
                var chatDraft by remember { mutableStateOf<String?>(null) }
                var isRecording by isRecordingState
                var isTranscribing by remember { mutableStateOf(false) }
                var voiceError by remember { mutableStateOf<String?>(null) }
                val tick = resumeTick.intValue
                var vaultRevision by remember { mutableIntStateOf(0) }
                val configuredProviders = remember(tick, vaultRevision) { app.vault.availableCloudProviders() }
                val providerStatuses = remember(tick, vaultRevision) { app.vault.providerBadgeStates() }
                val dozeWhitelisted = remember(tick) {
                    runCatching {
                        val pm = getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
                        pm.isIgnoringBatteryOptimizations(packageName)
                    }.getOrDefault(false)
                }

                voiceErrorHook = { msg -> voiceError = msg }

                val groups = remember(rooms) { rooms.filter { it.isGroup } }
                val activeRoom = remember(rooms, activeRoomId) { rooms.find { it.id == activeRoomId } }
                val existingHandles = remember(bots) { bots.map { it.handle.lowercase() }.toSet() }

                fun openOrCreateDmRoom(bot: BotEntity, forceNew: Boolean = false) {
                    scope.launch {
                        val existing = if (forceNew) null else dao.findDmRoomForBot(bot.id)
                        if (existing != null) {
                            activeRoomId = existing.id
                        } else {
                            val newRoom = RoomEntity(
                                id = if (!forceNew && dao.getRoom("dm_${bot.id}") == null) {
                                    "dm_${bot.id}"
                                } else {
                                    "dm_${bot.id}_${UUID.randomUUID().toString().take(6)}"
                                },
                                title = bot.name,
                                isGroup = false,
                                memberBotIdsCsv = bot.id,
                                lastPreview = "New chat",
                                lastMessageAt = System.currentTimeMillis()
                            )
                            dao.upsertRoom(newRoom)
                            activeRoomId = newRoom.id
                        }
                    }
                }

                LaunchedEffect(tick) {
                    val today = LocalDate.now().toString()
                    orUsed = dao.countDailyRequests(ProviderKind.OPENROUTER_FREE, today)
                    gemUsed = dao.countDailyRequests(ProviderKind.GEMINI_FREE, today)
                }

                // Shared text opens the current chat, or the first agent, with the text as a draft.
                val pendingShare = sharedText.value
                LaunchedEffect(pendingShare, bots) {
                    if (pendingShare != null && (activeRoomId != null || bots.isNotEmpty())) {
                        showStudio = false
                        showGroupStudio = false
                        if (activeRoomId == null) openOrCreateDmRoom(bots.first())
                        chatDraft = pendingShare
                        sharedText.value = null
                    }
                }

                BackHandler(enabled = showStudio || showGroupStudio || activeRoomId != null) {
                    when {
                        showStudio -> { showStudio = false; editingBot = null }
                        showGroupStudio -> { showGroupStudio = false; editingGroup = null }
                        else -> activeRoomId = null
                    }
                }

                Scaffold(
                    containerColor = VoleThemeTokens.colors.paper,
                    bottomBar = {
                        if (activeRoomId == null && !showStudio && !showGroupStudio) {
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
                        if (showStudio) {
                            BotStudioScreen(
                                existing = editingBot,
                                existingHandles = existingHandles,
                                configuredProviders = configuredProviders,
                                providerStatuses = providerStatuses,
                                onOpenVault = {
                                    showStudio = false
                                    editingBot = null
                                    activeRoomId = null
                                    selectedTab = 2
                                },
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
                        } else if (showGroupStudio) {
                            GroupStudioScreen(
                                existing = editingGroup,
                                allBots = bots,
                                onBack = { showGroupStudio = false; editingGroup = null },
                                onSave = { savedRoom ->
                                    scope.launch {
                                        dao.upsertRoom(savedRoom)
                                        activeRoomId = savedRoom.id
                                    }
                                    showGroupStudio = false
                                    editingGroup = null
                                }
                            )
                        } else if (activeRoom != null) {
                            val roomId = activeRoom.id
                            val memberIds = activeRoom.memberBotIdsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                            val memberBots = memberIds.mapNotNull { id -> bots.find { it.id == id } }.ifEmpty { bots.take(1) }
                            val leadBot = memberBots.firstOrNull()
                            if (leadBot != null) {
                                val msgs by dao.observeMessages(roomId).collectAsState(initial = emptyList())
                                val approvals by dao.observePendingApprovals(roomId).collectAsState(initial = emptyList())
                                val roomTurboActive = (globalTurboEnabled || roomId in turboRooms || leadBot.permissionMode == PermissionMode.TURBO) &&
                                    leadBot.permissionMode != PermissionMode.READ_ONLY

                                suspend fun say(senderId: String, senderName: String, body: String) {
                                    dao.insertMessage(MessageEntity(roomId = roomId, senderId = senderId, senderName = senderName, isUser = false, body = body))
                                }
                                suspend fun guardSays(body: String) = say("guard", "Vole Guard", body)
                                suspend fun toolSays(step: PlannedStep, out: ToolExecResult, durationMs: Long = 0L) {
                                    val status = if (out.ok) "ok" else "err"
                                    val header = "${step.layer}.${step.tool} · ${durationMs}ms · $status"
                                    val argsLine = if (step.args.isNotEmpty()) {
                                        "ARGS: " + step.args.entries.joinToString(", ") { "${it.key}=${it.value.take(120)}" } + "\n"
                                    } else {
                                        ""
                                    }
                                    say("guard", "Tool Output", "$header\n$argsLine${out.output.take(4_000)}")
                                }

                                fun buildLoopRunner(target: BotEntity): AgentLoopRunner {
                                    val jsonCodec = Json { ignoreUnknownKeys = true }
                                    var pendingScreenshot: Pair<String, String>? = null
                                    return AgentLoopRunner(
                                        maxNormalPasses = MAX_NORMAL_PASSES,
                                        maxTurboPasses = MAX_TURBO_PASSES,
                                        planTurn = { prompt, excludeMessageId, followUpContext, pass ->
                                            val isTurboForBot = (globalTurboEnabled || roomId in turboRooms || target.permissionMode == PermissionMode.TURBO) &&
                                                target.permissionMode != PermissionMode.READ_ONLY
                                            val attachedShot = pendingScreenshot
                                            pendingScreenshot = null
                                            if (attachedShot == null && pass > 1) {
                                                VoleAccessibilityService.activeInstance?.clearScreenshotGate()
                                            }
                                            if (target.provider == ProviderKind.TERMUX_CLI) {
                                                HeavyPlanResponse(
                                                    reply = "",
                                                    steps = listOf(PlannedStep(layer = "termux", tool = "exec", args = mapOf("command" to prompt))),
                                                    needsFollowUp = false
                                                )
                                            } else {
                                                val today = LocalDate.now().toString()
                                                val minute = System.currentTimeMillis() / 60_000L
                                                val availableProviders = app.vault.availableCloudProviders()
                                                val dailyCounts = availableProviders.associateWith { dao.countDailyRequests(it, today) }
                                                val minuteCounts = availableProviders.associateWith { dao.countMinuteRequests(it, minute) }
                                                val route = app.governor.decideMultiRoute(
                                                    requestedProvider = target.provider,
                                                    requestedModel = target.modelId,
                                                    dailyCounts = dailyCounts,
                                                    minuteCounts = minuteCounts,
                                                    availableProviders = availableProviders
                                                )
                                                when (route) {
                                                    is RouteDecision.Exhausted -> {
                                                        say(target.id, target.name, route.reason)
                                                        null
                                                    }
                                                    is RouteDecision.Backoff -> {
                                                        val waitSec = (route.retryAfterMs / 1000L).coerceAtLeast(2L)
                                                        say(target.id, target.name, "${route.reason} Wait ~${waitSec}s and try again.")
                                                        null
                                                    }
                                                    is RouteDecision.Proceed -> {
                                                        val fts = HeavyRequestPlanner.sanitizeFtsQuery(prompt)
                                                        val facts = if (fts.isNotBlank()) runCatching { dao.searchMemory(target.id, fts) }.getOrDefault(emptyList()) else emptyList()
                                                        val recent = dao.recentMessages(roomId, 16)
                                                            .filter { it.id != excludeMessageId && it.senderName != "Tool Output" && it.senderName != "Vole Guard" }
                                                            .take(6)
                                                            .reversed()
                                                            .map { it.senderName to it.body }
                                                        val sys = HeavyRequestPlanner.buildSystemInstruction(
                                                            botName = target.name,
                                                            botPersona = target.systemPrompt,
                                                            allowIntents = target.allowIntents,
                                                            allowTermux = target.allowTermux,
                                                            allowAccessibility = target.allowAccessibility,
                                                            turboMode = isTurboForBot && TurboSessionRegistry.isActive(roomId, target.id, pass)
                                                        )
                                                        val payload = HeavyRequestPlanner.buildHeavyUserPayload(prompt, facts, recent, untrustedContext = followUpContext)
                                                        var activeProvider = route.provider
                                                        var activeModel = route.modelId
                                                        var advisory = route.advisory
                                                        val useNativeTools = target.allowIntents || target.allowTermux || target.allowAccessibility
                                                        var resp = app.llm.callHeavy(
                                                            provider = activeProvider,
                                                            modelId = activeModel,
                                                            apiKey = app.vault.keyFor(activeProvider),
                                                            systemInstruction = sys,
                                                            userPayload = payload,
                                                            accountId = app.vault.cloudflareAccountId,
                                                            imageBase64 = attachedShot?.first,
                                                            imageMimeType = attachedShot?.second,
                                                            useNativeTools = useNativeTools
                                                        )
                                                        if (!resp.ok) {
                                                            for (fallback in app.governor.runtimeFailoverCandidates(activeProvider, availableProviders, dailyCounts, minuteCounts)) {
                                                                val nextModel = QuotaGovernor.defaultModelFor(fallback)
                                                                val attempt = app.llm.callHeavy(
                                                                    provider = fallback,
                                                                    modelId = nextModel,
                                                                    apiKey = app.vault.keyFor(fallback),
                                                                    systemInstruction = sys,
                                                                    userPayload = payload,
                                                                    accountId = app.vault.cloudflareAccountId,
                                                                    imageBase64 = attachedShot?.first,
                                                                    imageMimeType = attachedShot?.second,
                                                                    useNativeTools = useNativeTools
                                                                )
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
                                                            say(target.id, target.name, errText)
                                                            null
                                                        } else {
                                                            val plan = HeavyRequestPlanner.parsePlan(resp.rawText)
                                                            dao.logQuota(
                                                                QuotaLedgerEntity(
                                                                    provider = activeProvider,
                                                                    modelId = activeModel,
                                                                    dayKey = today,
                                                                    minuteBucket = minute,
                                                                    stepsCoalesced = plan.steps.size.coerceAtLeast(1),
                                                                    estPromptTokens = payload.length / 4
                                                                )
                                                            )
                                                            orUsed = dao.countDailyRequests(ProviderKind.OPENROUTER_FREE, today)
                                                            gemUsed = dao.countDailyRequests(ProviderKind.GEMINI_FREE, today)
                                                            plan.memoryPatch.forEach { fact -> dao.insertMemoryFact(MemoryFtsEntity(target.id, fact)) }
                                                            val prefix = advisory?.let { "[$it]\n\n" }.orEmpty()
                                                            dao.insertMessage(
                                                                MessageEntity(
                                                                    roomId = roomId,
                                                                    senderId = target.id,
                                                                    senderName = target.name,
                                                                    isUser = false,
                                                                    body = prefix + plan.reply,
                                                                    planJson = resp.rawText,
                                                                    requestCostUnits = 1
                                                                )
                                                            )
                                                            plan
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                        executeStep = { step, approved -> executeStep(app, step, approved = approved) },
                                        onToolResult = { step, out, dt ->
                                            if (out.imageBase64 != null && out.imageMimeType != null) {
                                                pendingScreenshot = out.imageBase64 to out.imageMimeType
                                            }
                                            toolSays(step, out, dt)
                                        },
                                        saveContinuation = { cont ->
                                            dao.upsertPendingContinuation(
                                                PendingContinuationEntity(
                                                    roomId = cont.roomId,
                                                    botId = cont.botId,
                                                    originalPrompt = cont.originalPrompt,
                                                    excludeMessageId = cont.excludeMessageId,
                                                    remainingStepsJson = jsonCodec.encodeToString(cont.remainingSteps),
                                                    accumulatedOutputsJson = jsonCodec.encodeToString(cont.accumulatedOutputs),
                                                    passIndex = cont.passIndex,
                                                    needsFollowUp = cont.needsFollowUp,
                                                    turboSessionId = cont.turboSessionId,
                                                    hasUntrustedContext = cont.hasUntrustedContext,
                                                    lastScreenHash = cont.lastScreenHash,
                                                    stallRetries = cont.stallRetries
                                                )
                                            )
                                        },
                                        loadContinuation = { id ->
                                            dao.getPendingContinuation(id)?.let { entity ->
                                                PendingRunContinuation(
                                                    roomId = entity.roomId,
                                                    botId = entity.botId,
                                                    originalPrompt = entity.originalPrompt,
                                                    excludeMessageId = entity.excludeMessageId,
                                                    remainingSteps = runCatching { jsonCodec.decodeFromString<List<PlannedStep>>(entity.remainingStepsJson) }.getOrDefault(emptyList()),
                                                    accumulatedOutputs = runCatching { jsonCodec.decodeFromString<List<String>>(entity.accumulatedOutputsJson) }.getOrDefault(emptyList()),
                                                    passIndex = entity.passIndex,
                                                    needsFollowUp = entity.needsFollowUp,
                                                    turboSessionId = entity.turboSessionId,
                                                    hasUntrustedContext = entity.hasUntrustedContext,
                                                    lastScreenHash = entity.lastScreenHash,
                                                    stallRetries = entity.stallRetries
                                                )
                                            }
                                        },
                                        deleteContinuation = { id -> dao.deletePendingContinuation(id) },
                                        onMessage = { sender, body -> say(if (sender == "Vole Guard") "guard" else target.id, sender, body) },
                                        onSettle = { step -> settleAfterStep(step) },
                                        screenHashProvider = { VoleAccessibilityService.activeInstance?.currentCanonicalHash() },
                                        activePackageProvider = { VoleAccessibilityService.activeInstance?.activeAppPackageName().orEmpty() },
                                        onQueueApproval = { step, riskReason, createdAt ->
                                            dao.upsertApproval(
                                                ApprovalEntity(
                                                    id = UUID.randomUUID().toString(),
                                                    roomId = roomId,
                                                    botId = target.id,
                                                    layer = step.layer,
                                                    toolName = step.tool,
                                                    summary = step.args.entries.joinToString(" ") { "${it.key}=${it.value}" }.ifBlank { step.tool },
                                                    payloadJson = jsonCodec.encodeToString(step),
                                                    riskReason = riskReason,
                                                    createdAt = createdAt
                                                )
                                            )
                                        }
                                    )
                                }

                                suspend fun runSingleBotTurn(
                                    target: BotEntity,
                                    prompt: String,
                                    excludeMessageId: Long? = null
                                ) {
                                    val isTurboForBot = (globalTurboEnabled || roomId in turboRooms || target.permissionMode == PermissionMode.TURBO) &&
                                        target.permissionMode != PermissionMode.READ_ONLY
                                    val grant = if (isTurboForBot) {
                                        TurboSessionRegistry.grant(roomId = roomId, botId = target.id, maxPasses = MAX_TURBO_PASSES)
                                    } else {
                                        TurboSessionRegistry.revokeForRoom(roomId)
                                        null
                                    }
                                    buildLoopRunner(target).runTurn(
                                        roomId = roomId,
                                        botId = target.id,
                                        prompt = prompt,
                                        excludeMessageId = excludeMessageId,
                                        followUpContext = null,
                                        pass = 1,
                                        mode = if (isTurboForBot) PermissionMode.TURBO else target.permissionMode,
                                        allowIntents = target.allowIntents,
                                        allowTermux = target.allowTermux,
                                        allowAccessibility = target.allowAccessibility,
                                        turboSessionActive = grant != null,
                                        turboSessionId = grant?.sessionId
                                    )
                                }

                                val headerTitle = if (activeRoom.isGroup) activeRoom.title else leadBot.name
                                val headerSubtitle = if (activeRoom.isGroup) {
                                    memberBots.joinToString(" · ") { "@${it.handle}" }
                                } else {
                                    "${leadBot.modelId} · ${if (roomTurboActive) "turbo" else "1-heavy-request"}"
                                }
                                val isRoomThinking = roomId in thinkingRooms

                                fun startOrStopWhisper(onTranscript: (String) -> Unit) {
                                    if (!isRecording) {
                                        val hasMic = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                        if (!hasMic) {
                                            pendingAudioAction = { startOrStopWhisper(onTranscript) }
                                            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
                                            return
                                        }
                                        voiceError = null
                                        app.voice.startRecording(
                                            onMaxDurationReached = {
                                                scope.launch {
                                                    if (!isRecording) return@launch
                                                    isRecording = false
                                                    val file = app.voice.stopRecording()
                                                    if (file != null) {
                                                        isTranscribing = true
                                                        val res = app.voice.transcribeWithGroqWhisper(file, app.vault.groqApiKey)
                                                        isTranscribing = false
                                                        if (res.ok) onTranscript(res.text) else voiceError = res.error
                                                    }
                                                }
                                            }
                                        ).onSuccess {
                                            isRecording = true
                                        }.onFailure { err ->
                                            isRecording = false
                                            voiceError = err.message ?: "Could not start microphone."
                                        }
                                    } else {
                                        isRecording = false
                                        val file = app.voice.stopRecording()
                                        if (file == null) {
                                            voiceError = "Recording was too short or empty."
                                            return
                                        }
                                        scope.launch {
                                            isTranscribing = true
                                            val res = app.voice.transcribeWithGroqWhisper(file, app.vault.groqApiKey)
                                            isTranscribing = false
                                            if (res.ok) onTranscript(res.text) else voiceError = res.error
                                        }
                                    }
                                }

                                ChatScreen(
                                    bot = leadBot,
                                    messages = msgs,
                                    approvals = approvals,
                                    thinking = isRoomThinking,
                                    turboEnabled = roomTurboActive,
                                    turboAvailable = leadBot.permissionMode != PermissionMode.READ_ONLY,
                                    onToggleTurbo = { enable ->
                                        if (enable) {
                                            turboRooms = turboRooms + roomId
                                        } else {
                                            turboRooms = turboRooms - roomId
                                            TurboSessionRegistry.revokeForRoom(roomId)
                                            if (globalTurboEnabled) {
                                                globalTurboEnabled = false
                                                app.vault.turboModeEnabled = false
                                            }
                                            if (leadBot.permissionMode == PermissionMode.TURBO) {
                                                scope.launch {
                                                    dao.upsertBot(leadBot.copy(permissionMode = PermissionMode.AUTO_SAFE))
                                                }
                                            }
                                        }
                                    },
                                    onStopExecution = {
                                        TurboSessionRegistry.revokeForRoom(roomId)
                                        AgentExecutionHudState.clear()
                                        runningJobs.remove(roomId)?.cancel()
                                        thinkingRooms = thinkingRooms - roomId
                                    },
                                    hasGroqKey = app.vault.groqApiKey.isNotBlank(),
                                    isRecording = isRecording,
                                    isTranscribing = isTranscribing,
                                    voiceError = voiceError,
                                    onDismissVoiceError = { voiceError = null },
                                    onToggleWhisperMic = ::startOrStopWhisper,
                                    onCancelRecording = {
                                        app.voice.stopAndDiscard()
                                        isRecording = false
                                        voiceError = null
                                    },
                                    headerTitle = headerTitle,
                                    headerSubtitle = headerSubtitle,
                                    configuredProviders = configuredProviders,
                                    providerStatuses = providerStatuses,
                                    onChangeModel = { nextProvider, nextModel ->
                                        scope.launch {
                                            dao.upsertBot(
                                                leadBot.copy(
                                                    provider = nextProvider,
                                                    modelId = nextModel,
                                                    updatedAt = System.currentTimeMillis()
                                                )
                                            )
                                        }
                                    },
                                    onOpenVault = {
                                        activeRoomId = null
                                        selectedTab = 2
                                    },
                                    memberHandles = if (activeRoom.isGroup) memberBots.map { it.handle } else emptyList(),
                                    activeRoomId = roomId,
                                    historyRooms = rooms,
                                    onSelectRoom = { picked -> activeRoomId = picked.id },
                                    onNewChat = {
                                        if (activeRoom.isGroup) {
                                            editingGroup = null
                                            showGroupStudio = true
                                        } else {
                                            openOrCreateDmRoom(leadBot, forceNew = true)
                                        }
                                    },
                                    onEdit = {
                                        if (activeRoom.isGroup) {
                                            editingGroup = activeRoom
                                            showGroupStudio = true
                                        } else {
                                            editingBot = leadBot
                                            showStudio = true
                                        }
                                    },
                                    initialDraft = chatDraft,
                                    onDraftConsumed = { chatDraft = null },
                                    onBack = { activeRoomId = null },
                                    onSend = onSend@{ prompt ->
                                        if (roomId in thinkingRooms) return@onSend
                                        thinkingRooms = thinkingRooms + roomId
                                        val job = scope.launch {
                                            try {
                                                val priorCount = dao.countMessages(roomId)
                                                val userMsgId = dao.insertMessage(
                                                    MessageEntity(roomId = roomId, senderId = "user", senderName = "You", isUser = true, body = prompt)
                                                )
                                                val updatedTitle = if (!activeRoom.isGroup && activeRoom.title == leadBot.name && priorCount == 0) {
                                                    "${leadBot.name} · ${prompt.take(28)}"
                                                } else {
                                                    activeRoom.title
                                                }
                                                dao.updateRoomMetadata(
                                                    id = roomId,
                                                    title = updatedTitle,
                                                    preview = prompt.take(64),
                                                    at = System.currentTimeMillis()
                                                )
                                                val targets = if (activeRoom.isGroup) {
                                                    GroupRouter.resolveTargetBots(prompt, memberBots)
                                                } else {
                                                    listOf(leadBot)
                                                }
                                                for (target in targets) {
                                                    runSingleBotTurn(target, prompt, excludeMessageId = userMsgId)
                                                }
                                            } catch (_: CancellationException) {
                                                AgentExecutionHudState.clear()
                                                guardSays("Stopped active sequence.")
                                            } catch (err: Exception) {
                                                AgentExecutionHudState.clear()
                                                guardSays("Unexpected error: ${err.message ?: "request failed"}")
                                            } finally {
                                                runningJobs.remove(roomId)
                                                thinkingRooms = thinkingRooms - roomId
                                            }
                                        }
                                        runningJobs[roomId] = job
                                    },
                                    onApprove = { item ->
                                        val job = scope.launch {
                                            try {
                                                if (item.status != ApprovalStatus.PENDING) return@launch
                                                val targetBot = dao.getBot(item.botId)
                                                if (targetBot == null) {
                                                    dao.denyApproval(item.id)
                                                    dao.deletePendingContinuation(roomId)
                                                    guardSays("Denied: agent no longer exists.")
                                                    return@launch
                                                }
                                                if (targetBot.permissionMode == PermissionMode.READ_ONLY) {
                                                    dao.denyApproval(item.id)
                                                    dao.deletePendingContinuation(roomId)
                                                    guardSays("Denied: ${targetBot.name} is in Read Only mode.")
                                                    return@launch
                                                }
                                                val layerAllowed = when (item.layer.lowercase()) {
                                                    "intent" -> targetBot.allowIntents
                                                    "termux" -> targetBot.allowTermux
                                                    "accessibility" -> targetBot.allowAccessibility
                                                    else -> false
                                                }
                                                if (!layerAllowed) {
                                                    dao.denyApproval(item.id)
                                                    dao.deletePendingContinuation(roomId)
                                                    guardSays("Denied: ${item.layer} layer is disabled for ${targetBot.name}.")
                                                    return@launch
                                                }
                                                if (KillSwitchService.isKilled.get()) {
                                                    guardSays("Blocked: Kill switch is active.")
                                                    return@launch
                                                }
                                                if (dao.claimApproval(item.id) == 0) return@launch
                                                val step = runCatching { Json.decodeFromString<PlannedStep>(item.payloadJson) }.getOrNull()
                                                if (step == null) {
                                                    dao.deletePendingContinuation(roomId)
                                                    guardSays("Couldn't run ${item.layer}.${item.toolName}: malformed payload.")
                                                    return@launch
                                                }
                                                thinkingRooms = thinkingRooms + roomId
                                                buildLoopRunner(targetBot).resumeAfterApproval(
                                                    roomId = roomId,
                                                    botId = targetBot.id,
                                                    approvedStep = step,
                                                    mode = targetBot.permissionMode,
                                                    allowIntents = targetBot.allowIntents,
                                                    allowTermux = targetBot.allowTermux,
                                                    allowAccessibility = targetBot.allowAccessibility
                                                )
                                            } catch (_: CancellationException) {
                                                AgentExecutionHudState.clear()
                                                guardSays("Stopped active sequence.")
                                            } catch (err: Exception) {
                                                AgentExecutionHudState.clear()
                                                guardSays("Unexpected error: ${err.message ?: "resume failed"}")
                                            } finally {
                                                runningJobs.remove(roomId)
                                                thinkingRooms = thinkingRooms - roomId
                                            }
                                        }
                                        runningJobs[roomId] = job
                                    },
                                    onDeny = { item ->
                                        scope.launch {
                                            if (dao.denyApproval(item.id) > 0) {
                                                val targetBot = dao.getBot(item.botId) ?: leadBot
                                                buildLoopRunner(targetBot).abortOnDeny(roomId, item.toolName)
                                            }
                                        }
                                    }
                                )
                            }
                        } else {
                            when (selectedTab) {
                                0 -> RosterScreen(
                                    bots = bots,
                                    groups = groups,
                                    openRouterUsed = orUsed,
                                    geminiUsed = gemUsed,
                                    onOpenBot = { openOrCreateDmRoom(it) },
                                    onOpenGroup = { activeRoomId = it.id },
                                    onNewBot = { editingBot = null; showStudio = true },
                                    onNewGroup = { editingGroup = null; showGroupStudio = true },
                                    onEditBot = { editingBot = it; showStudio = true },
                                    onEditGroup = { editingGroup = it; showGroupStudio = true }
                                )
                                1 -> ControlCenterScreen(
                                    termuxConnected = termuxOnline,
                                    termuxPinging = termuxPinging,
                                    termuxStatusDetail = termuxStatusDetail,
                                    accessibilityActive = accessibilityActive,
                                    dozeWhitelisted = dozeWhitelisted,
                                    fgsActive = fgsActive,
                                    turboModeEnabled = globalTurboEnabled,
                                    killSwitchActive = killed,
                                    routines = routines,
                                    bots = bots,
                                    onToggleTurboMode = { next ->
                                        globalTurboEnabled = next
                                        app.vault.turboModeEnabled = next
                                        if (!next) {
                                            turboRooms = emptySet()
                                            TurboSessionRegistry.revokeAll()
                                        }
                                    },
                                    onToggleRoutine = { rt, enabled ->
                                        scope.launch {
                                            dao.upsertRoutine(rt.copy(enabled = enabled))
                                            RoutineScheduler.sync(this@MainActivity, dao.enabledRoutines())
                                        }
                                    },
                                    onAddRoutine = { rt ->
                                        scope.launch {
                                            dao.upsertRoutine(rt)
                                            RoutineScheduler.sync(this@MainActivity, dao.enabledRoutines())
                                        }
                                    },
                                    onDeleteRoutine = { rt ->
                                        scope.launch {
                                            dao.deleteRoutine(rt.id)
                                            RoutineScheduler.sync(this@MainActivity, dao.enabledRoutines())
                                        }
                                    },
                                    onToggleKillSwitch = {
                                        val nextKilled = !killed
                                        KillSwitchService.setKilled(this@MainActivity, nextKilled)
                                        if (nextKilled) {
                                            runningJobs.values.forEach { it.cancel() }
                                            runningJobs.clear()
                                            thinkingRooms = emptySet()
                                        }
                                    },
                                    onPingTermux = {
                                        if (!termuxPinging) {
                                            termuxPinging = true
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) { app.termux.health() }
                                                termuxOnline = res.ok
                                                termuxStatusDetail = if (res.ok) {
                                                    "Connected on 127.0.0.1:${app.vault.termuxPort}"
                                                } else {
                                                    res.output.take(140)
                                                }
                                                termuxPinging = false
                                            }
                                        }
                                    },
                                    onOpenAccessibilitySettings = {
                                        runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                                    },
                                    onOpenBatterySettings = {
                                        val opened = runCatching {
                                            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                        }.isSuccess
                                        if (!opened) {
                                            runCatching {
                                                startActivity(
                                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                        data = android.net.Uri.fromParts("package", packageName, null)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                )
                                else -> QuotaSettingsScreen(
                                    openRouterUsed = orUsed,
                                    geminiUsed = gemUsed,
                                    vault = app.vault,
                                    themeMode = themeMode,
                                    onThemeChange = { next -> themeMode = next; app.vault.themeMode = next.name },
                                    onKeysChanged = { vaultRevision++ }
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

    override fun onStop() {
        super.onStop()
        (application as? VoleApp)?.voice?.stopAndDiscard()
        isRecordingState.value = false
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

    private suspend fun settleAfterStep(step: PlannedStep) {
        val svc = VoleAccessibilityService.activeInstance
        val needsSettle = (step.layer.equals("intent", true) && step.tool.lowercase() in setOf("open_app", "open_settings", "prefill_whatsapp", "prefill_sms")) ||
            (step.layer.equals("accessibility", true) && step.tool.lowercase() in setOf("tap", "click_at", "type", "scroll", "back", "home", "recents"))
        if (!needsSettle) return
        if (svc != null) {
            svc.awaitScreenSettled(debounceMs = 250L, maxWaitMs = 1_800L)
        } else {
            val fallback = if (step.layer.equals("intent", true)) 850L else 550L
            delay(fallback)
        }
    }

    private suspend fun executeStep(app: VoleApp, step: PlannedStep, approved: Boolean): ToolExecResult =
        withContext(Dispatchers.IO) {
            if (KillSwitchService.isKilled.get()) return@withContext ToolExecResult(false, "Blocked: kill switch is active.")
            when (step.layer.lowercase()) {
                "intent" -> {
                    if (step.tool.equals("lookup_contact", true)) {
                        val hasPerm = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
                        if (!hasPerm) {
                            withContext(Dispatchers.Main) {
                                contactsPermission.launch(Manifest.permission.READ_CONTACTS)
                            }
                            return@withContext ToolExecResult(false, "Requested Contacts permission. Grant it and ask again to look up '${step.args["query"].orEmpty()}'.")
                        }
                    }
                    app.intentTools.execute(step.tool, step.args)
                }
                "termux" -> when (step.tool.lowercase()) {
                    "files_list" -> app.termux.listFiles(step.args["path"].orEmpty())
                    "batch" -> app.termux.batch(RiskClassifier.batchCommands(step), approved)
                    else -> app.termux.exec(step.args["command"].orEmpty(), approved)
                }
                "accessibility" -> {
                    val tool = step.tool.lowercase()
                    if (tool == "wait") {
                        val ms = step.args["ms"]?.toLongOrNull()?.coerceIn(200L, 3_000L) ?: 700L
                        delay(ms)
                        return@withContext ToolExecResult(true, "Waited ${ms}ms")
                    }
                    val svc = VoleAccessibilityService.activeInstance
                        ?: return@withContext ToolExecResult(false, "Accessibility service not enabled. Turn on Vole Phone Control in Control → Configure.")
                    svc.resetTurnFlags()
                    when (tool) {
                        "snapshot" -> ToolExecResult(true, svc.compactUiSnapshot())
                        "screenshot" -> svc.captureScreenshot(withSetOfMarkGrid = step.args["grid"] != "false")
                        "tap" -> svc.tapNode(
                            target = (step.args["target"] ?: step.args["label"]).orEmpty(),
                            x = step.args["x"]?.toIntOrNull(),
                            y = step.args["y"]?.toIntOrNull()
                        )
                        "click_at" -> svc.tapNode(
                            target = "",
                            x = step.args["x"]?.toIntOrNull(),
                            y = step.args["y"]?.toIntOrNull()
                        )
                        "type" -> svc.typeText(
                            target = step.args["target"] ?: step.args["label"],
                            text = step.args["text"].orEmpty()
                        )
                        "scroll" -> svc.scroll(step.args["direction"].orEmpty())
                        "back", "home", "recents" -> svc.navigate(step.tool)
                        else -> ToolExecResult(false, "Unsupported accessibility action: ${step.tool}")
                    }
                }
                else -> ToolExecResult(false, "Unknown layer: ${step.layer}")
            }
        }

    companion object {
        private const val MAX_NORMAL_PASSES = 2
        private const val MAX_TURBO_PASSES = 6
    }
}
