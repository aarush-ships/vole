package com.aarush.vole

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aarush.vole.data.db.*
import com.aarush.vole.engine.*
import com.aarush.vole.tools.*
import com.aarush.vole.ui.screens.*
import com.aarush.vole.ui.theme.ThemeMode
import com.aarush.vole.ui.theme.VoleTheme
import com.aarush.vole.ui.theme.ThemeMode
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as VoleApp
        val dao = app.db.dao()

        setContent {
            var themeMode by remember { mutableStateOf(runCatching { ThemeMode.valueOf(app.vault.themeMode) }.getOrDefault(ThemeMode.SYSTEM)) }
            VoleTheme(mode = themeMode) {
                val scope = rememberCoroutineScope()
                val bots by dao.observeBots().collectAsState(initial = emptyList())
                var selectedTab by remember { mutableIntStateOf(0) }
                var activeBot by remember { mutableStateOf<BotEntity?>(null) }
                var showStudio by remember { mutableStateOf(false) }
                var editingBot by remember { mutableStateOf<BotEntity?>(null) }
                var termuxOnline by remember { mutableStateOf(false) }
                var killed by remember { mutableStateOf(KillSwitchService.isKilled.get()) }
                var orUsed by remember { mutableIntStateOf(0) }
                var gemUsed by remember { mutableIntStateOf(0) }

                LaunchedEffect(Unit) {
                    val today = LocalDate.now().toString()
                    orUsed = dao.countDailyRequests(ProviderKind.OPENROUTER_FREE, today)
                    gemUsed = dao.countDailyRequests(ProviderKind.GEMINI_FREE, today)
                }

                Scaffold(
                    containerColor = VoleThemeTokens.colors.paper,
                    bottomBar = {
                        if (activeBot == null && !showStudio) {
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
                        val current = activeBot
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
                                    MausBotImporter.parseToBot(raw).onSuccess { imported ->
                                        scope.launch { dao.upsertBot(imported) }
                                        showStudio = false
                                        editingBot = null
                                    }
                                }
                            )
                        } else if (current != null) {
                            val roomId = "dm_${current.id}"
                            val msgs by dao.observeMessages(roomId).collectAsState(initial = emptyList())
                            val approvals by dao.observePendingApprovals(roomId).collectAsState(initial = emptyList())

                            ChatScreen(
                                bot = current,
                                messages = msgs,
                                approvals = approvals,
                                onBack = { activeBot = null },
                                onSend = { prompt ->
                                    scope.launch {
                                        dao.insertMessage(MessageEntity(roomId = roomId, senderId = "user", senderName = "You", isUser = true, body = prompt))
                                        val today = LocalDate.now().toString()
                                        val minute = System.currentTimeMillis() / 60_000L
                                        val route = app.governor.decideRoute(
                                            current.provider, current.modelId,
                                            dao.countDailyRequests(ProviderKind.OPENROUTER_FREE, today),
                                            dao.countMinuteRequests(ProviderKind.OPENROUTER_FREE, minute),
                                            dao.countDailyRequests(ProviderKind.GEMINI_FREE, today),
                                            dao.countMinuteRequests(ProviderKind.GEMINI_FREE, minute),
                                            app.vault.geminiApiKey.isNotBlank(),
                                            app.vault.openRouterApiKey.isNotBlank()
                                        )
                                        when (route) {
                                            is RouteDecision.Exhausted -> dao.insertMessage(MessageEntity(roomId = roomId, senderId = current.id, senderName = current.name, isUser = false, body = route.reason))
                                            is RouteDecision.Backoff -> dao.insertMessage(MessageEntity(roomId = roomId, senderId = current.id, senderName = current.name, isUser = false, body = route.reason))
                                            is RouteDecision.Proceed -> {
                                                val key = if (route.provider == ProviderKind.GEMINI_FREE) app.vault.geminiApiKey else app.vault.openRouterApiKey
                                                val fts = HeavyRequestPlanner.sanitizeFtsQuery(prompt)
                                                val facts = if (fts.isNotBlank()) runCatching { dao.searchMemory(current.id, fts) }.getOrDefault(emptyList()) else emptyList()
                                                val recent = dao.recentMessages(roomId, 10).reversed().map { it.senderName to it.body }
                                                val sys = HeavyRequestPlanner.buildSystemInstruction(current.name, current.systemPrompt, current.allowIntents, current.allowTermux, current.allowAccessibility)
                                                val payload = HeavyRequestPlanner.buildHeavyUserPayload(prompt, facts, recent)
                                                val resp = app.llm.callHeavy(route.provider, route.modelId, key, sys, payload)
                                                if (!resp.ok) {
                                                    dao.insertMessage(MessageEntity(roomId = roomId, senderId = current.id, senderName = current.name, isUser = false, body = "Error: ${resp.error}"))
                                                } else {
                                                    val plan = HeavyRequestPlanner.parsePlan(resp.rawText)
                                                    dao.logQuota(QuotaLedgerEntity(provider = route.provider, modelId = route.modelId, dayKey = today, minuteBucket = minute, stepsCoalesced = plan.steps.size.coerceAtLeast(1), estPromptTokens = payload.length / 4))
                                                    orUsed = dao.countDailyRequests(ProviderKind.OPENROUTER_FREE, today)
                                                    gemUsed = dao.countDailyRequests(ProviderKind.GEMINI_FREE, today)
                                                    plan.memoryPatch.forEach { fact -> dao.insertMemoryFact(MemoryFtsEntity(current.id, fact)) }
                                                    val prefix = route.advisory?.let { "[$it]\n\n" }.orEmpty()
                                                    dao.insertMessage(MessageEntity(roomId = roomId, senderId = current.id, senderName = current.name, isUser = false, body = prefix + plan.reply, planJson = resp.rawText, requestCostUnits = 1))

                                                    for (step in plan.steps) {
                                                        val risk = RiskClassifier.classify(step, current.permissionMode, current.allowIntents, current.allowTermux, current.allowAccessibility)
                                                        when (risk.risk) {
                                                            ToolRisk.SAFE -> {
                                                                if (step.layer == "intent") app.intentTools.execute(step.tool, step.args)
                                                                else if (step.layer == "termux") app.termux.exec(step.args["command"].orEmpty(), approved = false)
                                                            }
                                                            ToolRisk.CONFIRM -> {
                                                                dao.upsertApproval(ApprovalEntity(
                                                                    id = UUID.randomUUID().toString(),
                                                                    roomId = roomId,
                                                                    botId = current.id,
                                                                    layer = step.layer,
                                                                    toolName = step.tool,
                                                                    summary = step.args.entries.joinToString(" ") { "${it.key}=${it.value}" }.ifBlank { step.tool },
                                                                    payloadJson = Json.encodeToString(step),
                                                                    riskReason = risk.reason
                                                                ))
                                                            }
                                                            ToolRisk.BLOCKED -> {
                                                                dao.insertMessage(MessageEntity(roomId = roomId, senderId = "guard", senderName = "Vole Guard", isUser = false, body = "Blocked ${step.layer}.${step.tool}: ${risk.reason}"))
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                                onApprove = { item ->
                                    scope.launch {
                                        if (item.status != ApprovalStatus.PENDING) return@launch
                                        val layerAllowed = when (item.layer.lowercase()) {
                                            "intent" -> current.allowIntents
                                            "termux" -> current.allowTermux
                                            "accessibility" -> current.allowAccessibility
                                            else -> false
                                        }
                                        if (!layerAllowed) {
                                            dao.setApprovalStatus(item.id, ApprovalStatus.DENIED)
                                            dao.insertMessage(MessageEntity(roomId = roomId, senderId = "guard", senderName = "Vole Guard", isUser = false, body = "Denied: ${item.layer} layer is disabled for ${current.name}."))
                                            return@launch
                                        }
                                        if (KillSwitchService.isKilled.get()) {
                                            dao.insertMessage(MessageEntity(roomId = roomId, senderId = "guard", senderName = "Vole Guard", isUser = false, body = "Blocked: Kill switch is active."))
                                            return@launch
                                        }
                                        dao.setApprovalStatus(item.id, ApprovalStatus.APPROVED)
                                        val step = runCatching { Json.decodeFromString<PlannedStep>(item.payloadJson) }.getOrNull()
                                        val out = when (item.layer) {
                                            "intent" -> if (step != null) app.intentTools.execute(step.tool, step.args) else ToolExecResult(false, "Malformed intent payload")
                                            "termux" -> app.termux.exec(step?.args?.get("command").orEmpty(), approved = true)
                                            "accessibility" -> when (step?.tool?.lowercase()) {
                                                "type" -> VoleAccessibilityService.activeInstance?.typeIntoFocused(step.args["text"].orEmpty()) ?: ToolExecResult(false, "Accessibility service not enabled")
                                                else -> VoleAccessibilityService.activeInstance?.tapByLabel(step?.args?.get("label").orEmpty()) ?: ToolExecResult(false, "Accessibility service not enabled")
                                            }
                                            else -> ToolExecResult(false, "Unknown layer: ${item.layer}")
                                        }
                                        dao.insertMessage(MessageEntity(roomId = roomId, senderId = "guard", senderName = "Tool Output", isUser = false, body = out.output))
                                    }
                                },
                                onDeny = { item ->
                                    scope.launch { dao.setApprovalStatus(item.id, ApprovalStatus.DENIED) }
                                }
                            )
                        } else {
                            when (selectedTab) {
                                0 -> RosterScreen(bots, orUsed, gemUsed, onOpenBot = { activeBot = it }, onNewBot = { editingBot = null; showStudio = true }, onEditBot = { editingBot = it; showStudio = true })
                                1 -> ControlCenterScreen(
                                    termuxConnected = termuxOnline,
                                    accessibilityActive = VoleAccessibilityService.activeInstance != null,
                                    killSwitchActive = killed,
                                    onToggleKillSwitch = {
                                        val next = !killed
                                        killed = next
                                        KillSwitchService.isKilled.set(next)
                                        if (next) scope.launch { app.termux.killAll() }
                                    },
                                    onPingTermux = { scope.launch { termuxOnline = app.termux.health().ok } },
                                    onOpenAccessibilitySettings = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                                )
                                else -> QuotaSettingsScreen(
                                    openRouterUsed = orUsed,
                                    geminiUsed = gemUsed,
                                    initialGeminiKey = app.vault.geminiApiKey,
                                    initialOpenRouterKey = app.vault.openRouterApiKey,
                                    initialTermuxToken = app.vault.termuxSecret,
                                    themeMode = themeMode,
                                    onThemeChange = { next -> themeMode = next; app.vault.themeMode = next.name }
                                ) { g, o, t ->
                                    app.vault.geminiApiKey = g
                                    app.vault.openRouterApiKey = o
                                    app.vault.termuxSecret = t
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
