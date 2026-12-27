package com.aarush.vole

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aarush.vole.data.db.*
import com.aarush.vole.data.security.KeyDiffStatus
import com.aarush.vole.data.security.ParsedEnvBatch
import com.aarush.vole.data.security.ParsedKeySlot
import com.aarush.vole.ui.components.ProviderBadgeState
import com.aarush.vole.ui.components.UniversalModelPickerContent
import com.aarush.vole.ui.screens.*
import com.aarush.vole.ui.theme.ThemeMode
import com.aarush.vole.ui.theme.VoleTheme
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class ScreenshotCaptureTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val demoBots = listOf(
        BotEntity(
            id = "bot_pilot",
            name = "Pilot",
            handle = "pilot",
            roleTag = "Phone UI & Intents",
            systemPrompt = "Fast Android operator. Prefer Layer 1 Intents before Accessibility UI automation.",
            provider = ProviderKind.GEMINI_FREE,
            modelId = "gemini-3.5-flash-lite",
            permissionMode = PermissionMode.TURBO,
            allowIntents = true,
            allowTermux = false,
            allowAccessibility = true
        ),
        BotEntity(
            id = "bot_burrow",
            name = "Burrow",
            handle = "burrow",
            roleTag = "Termux Dev & Shell",
            systemPrompt = "Batch read-only checks into one /v1/batch call whenever possible.",
            provider = ProviderKind.GROQ_FREE,
            modelId = "llama-3.3-70b-versatile",
            permissionMode = PermissionMode.AUTO_SAFE,
            allowIntents = true,
            allowTermux = true,
            allowAccessibility = false
        ),
        BotEntity(
            id = "bot_scout",
            name = "Scout",
            handle = "scout",
            roleTag = "Deep Analyst",
            systemPrompt = "Answer thoroughly in one heavy request.",
            provider = ProviderKind.OPENROUTER_FREE,
            modelId = "openrouter/free",
            permissionMode = PermissionMode.READ_ONLY,
            allowIntents = true,
            allowTermux = true,
            allowAccessibility = false
        )
    )

    private val demoConfigured = setOf(
        ProviderKind.GEMINI_FREE,
        ProviderKind.GROQ_FREE,
        ProviderKind.OPENROUTER_FREE
    )

    private val demoStatuses = mapOf(
        ProviderKind.GEMINI_FREE to ProviderBadgeState(hasKey = true, verifiedLatencyMs = 142L),
        ProviderKind.GROQ_FREE to ProviderBadgeState(hasKey = true, verifiedLatencyMs = 96L),
        ProviderKind.OPENROUTER_FREE to ProviderBadgeState(hasKey = true, verifiedLatencyMs = 188L)
    )

    private fun outputFile(name: String): File {
        val candidateA = File("../docs/screenshots/$name")
        val candidateB = File("docs/screenshots/$name")
        val target = if (File("../docs").exists()) candidateA else candidateB
        target.parentFile?.mkdirs()
        return target
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun capture(name: String, content: @Composable () -> Unit) {
        val record = System.getProperty("roborazzi.record") == "true"
        val outFile = outputFile(name)
        composeRule.setContent(content)
        composeRule.waitForIdle()
        if (record || !outFile.exists()) {
            composeRule.onRoot().captureRoboImage(
                filePath = outFile.path,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
            )
        }
    }

    @Test
    fun shot01Roster() {
        val groups = listOf(
            RoomEntity(
                id = "room_core_squad",
                title = "Core Squad",
                isGroup = true,
                memberBotIdsCsv = "bot_pilot,bot_burrow,bot_scout",
                lastPreview = "Use @pilot, @burrow, @scout or @all"
            )
        )
        capture("01-roster.png") {
            VoleTheme(mode = ThemeMode.LIGHT) {
                RosterScreen(
                    bots = demoBots,
                    groups = groups,
                    openRouterUsed = 14,
                    geminiUsed = 42,
                    onOpenBot = {}
                )
            }
        }
    }

    @Test
    fun shot02ChatApproval() {
        val msgs = listOf(
            MessageEntity(id = 1, roomId = "dm_pilot", senderId = "user", senderName = "You", isUser = true, body = "Message Mom on WhatsApp: On my way home"),
            MessageEntity(id = 2, roomId = "dm_pilot", senderId = "bot_pilot", senderName = "Pilot", isUser = false, body = "I found Mom's contact and drafted your message. Ready to tap Send once you confirm."),
            MessageEntity(id = 3, roomId = "dm_pilot", senderId = "guard", senderName = "Tool Output", isUser = false, body = "intent.lookup_contact · 48ms · ok\nARGS: query=Mom\nMom (+919876543210)"),
            MessageEntity(id = 4, roomId = "dm_pilot", senderId = "guard", senderName = "Tool Output", isUser = false, body = "accessibility.type · 112ms · ok\nTyped 14 chars via ACTION_SET_TEXT (verified)")
        )
        val approvals = listOf(
            ApprovalEntity(
                id = "apr_1",
                roomId = "dm_pilot",
                botId = "bot_pilot",
                layer = "accessibility",
                toolName = "tap",
                summary = "target=Send",
                payloadJson = "{}",
                riskReason = "Sensitive UI target matched 'send' — explicit approval required."
            )
        )
        capture("02-chat-approval.png") {
            VoleTheme(mode = ThemeMode.LIGHT) {
                ChatScreen(
                    bot = demoBots.first(),
                    messages = msgs,
                    approvals = approvals,
                    turboEnabled = true,
                    configuredProviders = demoConfigured,
                    providerStatuses = demoStatuses,
                    onChangeModel = { _, _ -> },
                    onBack = {},
                    onSend = {},
                    onApprove = {},
                    onDeny = {}
                )
            }
        }
    }

    @Test
    fun shot03PhoneControl() {
        val routines = listOf(
            RoutineEntity(
                id = "rt_1",
                botId = "bot_burrow",
                title = "Morning Termux Digest",
                prompt = "Check battery, disk space, and git status in ~/.vole/workspace.",
                intervalHours = 24L,
                enabled = true
            )
        )
        capture("03-phone-control.png") {
            VoleTheme(mode = ThemeMode.LIGHT) {
                ControlCenterScreen(
                    termuxConnected = true,
                    termuxStatusDetail = "Connected on 127.0.0.1:8765 · HMAC active",
                    accessibilityActive = true,
                    dozeWhitelisted = true,
                    fgsActive = true,
                    turboModeEnabled = false,
                    killSwitchActive = false,
                    routines = routines,
                    bots = demoBots,
                    onToggleKillSwitch = {},
                    onPingTermux = {},
                    onOpenAccessibilitySettings = {}
                )
            }
        }
    }

    @Test
    fun shot04VaultImport() {
        val previewBatch = ParsedEnvBatch(
            items = listOf(
                ParsedKeySlot("GEMINI", "Gemini", "dummy-gem-key-1234", "AIza••••1234", KeyDiffStatus.UNCHANGED),
                ParsedKeySlot("OPENROUTER", "OpenRouter", "dummy-or-key-9876", "sk-o••••9876", KeyDiffStatus.OVERWRITE),
                ParsedKeySlot("MISTRAL", "Mistral", "dummy-mistral-4321", "mstr••••4321", KeyDiffStatus.NEW)
            ),
            unrecognizedCount = 0
        )
        capture("04-vault-import.png") {
            VoleTheme(mode = ThemeMode.LIGHT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    QuotaSettingsContent(
                        openRouterUsed = 14,
                        geminiUsed = 42,
                        themeMode = ThemeMode.LIGHT,
                        gem = "demo_gemini_placeholder_value", onGemChange = {},
                        orKey = "demo_openrouter_placeholder_value", onOrKeyChange = {},
                        groq = "demo_groq_placeholder_value", onGroqChange = {},
                        mistral = "", onMistralChange = {},
                        chutes = "", onChutesChange = {},
                        cohere = "", onCohereChange = {},
                        cfToken = "", onCfTokenChange = {},
                        cfAccount = "", onCfAccountChange = {},
                        bridgeTok = "demo_termux_hmac_placeholder", onBridgeTokChange = {},
                        bridgePort = "8765", onBridgePortChange = {},
                        envBlob = "", onEnvBlobChange = {},
                        verifyBadges = mapOf(
                            ProviderKind.GEMINI_FREE to "OK · 142ms",
                            ProviderKind.OPENROUTER_FREE to "OK · 188ms",
                            ProviderKind.GROQ_FREE to "OK · 96ms"
                        )
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.42f)),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Surface(
                            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                            color = VoleThemeTokens.colors.surface
                        ) {
                            Box(modifier = Modifier.padding(top = 14.dp)) {
                                EnvImportPreviewSheetContent(
                                    batch = previewBatch,
                                    onCancel = {},
                                    onApply = {}
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun shot05ModelPickerDark() {
        capture("05-model-picker.png") {
            VoleTheme(mode = ThemeMode.DARK) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(VoleThemeTokens.colors.paper),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Surface(
                        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                        color = VoleThemeTokens.colors.surface
                    ) {
                        Box(modifier = Modifier.padding(top = 14.dp)) {
                            UniversalModelPickerContent(
                                selectedProvider = ProviderKind.GEMINI_FREE,
                                selectedModelId = "gemini-3.5-flash-lite",
                                configuredProviders = demoConfigured,
                                providerStatuses = demoStatuses,
                                onSelect = { _, _ -> },
                                onOpenVault = {}
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun shot06BotStudio() {
        capture("06-bot-studio.png") {
            VoleTheme(mode = ThemeMode.LIGHT) {
                BotStudioScreen(
                    existing = demoBots.first(),
                    configuredProviders = demoConfigured,
                    providerStatuses = demoStatuses,
                    onOpenVault = {},
                    onBack = {},
                    onSave = {},
                    onImportJson = { null }
                )
            }
        }
    }
}
