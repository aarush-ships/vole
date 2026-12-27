package com.aarush.vole.ui.screens

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aarush.vole.VoleApp
import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.data.security.EnvImportParser
import com.aarush.vole.data.security.KeyDiffStatus
import com.aarush.vole.data.security.ParsedEnvBatch
import com.aarush.vole.data.security.ParsedKeySlot
import com.aarush.vole.data.security.VaultStore
import com.aarush.vole.engine.KeyCheckResult
import com.aarush.vole.engine.ProviderKeyValidator
import com.aarush.vole.ui.theme.IbmPlexMonoFontFamily
import com.aarush.vole.ui.theme.ThemeMode
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun QuotaSettingsScreen(
    openRouterUsed: Int,
    geminiUsed: Int,
    vault: VaultStore,
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    onThemeChange: (ThemeMode) -> Unit = {},
    onKeysChanged: () -> Unit = {}
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val app = context.applicationContext as? VoleApp
    val validator = remember(app) { app?.keyValidator ?: ProviderKeyValidator() }
    val scope = rememberCoroutineScope()

    // Prevent screenshots / Recents thumbnails from capturing revealed API keys.
    DisposableEffect(activity) {
        val window = activity?.window
        val hadSecure = (window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE != 0
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            if (!hadSecure) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    var gem by remember { mutableStateOf(vault.geminiApiKey) }
    var orKey by remember { mutableStateOf(vault.openRouterApiKey) }
    var groq by remember { mutableStateOf(vault.groqApiKey) }
    var mistral by remember { mutableStateOf(vault.mistralApiKey) }
    var chutes by remember { mutableStateOf(vault.chutesApiKey) }
    var cohere by remember { mutableStateOf(vault.cohereApiKey) }
    var cfToken by remember { mutableStateOf(vault.cloudflareApiToken) }
    var cfAccount by remember { mutableStateOf(vault.cloudflareAccountId) }
    var bridgeTok by remember { mutableStateOf(vault.termuxSecret) }
    var bridgePort by remember { mutableStateOf(vault.termuxPort.toString()) }
    var envBlob by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var previewBatch by remember { mutableStateOf<ParsedEnvBatch?>(null) }

    val badgeMap = remember {
        mutableStateMapOf<ProviderKind, String>().apply {
            ProviderKind.entries.filter { it != ProviderKind.TERMUX_CLI }.forEach { p ->
                val meta = vault.getVerificationMeta(p)
                if (meta != null) {
                    put(p, if (meta.status == "OK" && meta.latencyMs != null) "OK · ${meta.latencyMs}ms" else meta.status)
                }
            }
        }
    }
    var testingSet by remember { mutableStateOf<Set<ProviderKind>>(emptySet()) }

    fun syncFromVault() {
        gem = vault.geminiApiKey
        orKey = vault.openRouterApiKey
        groq = vault.groqApiKey
        mistral = vault.mistralApiKey
        chutes = vault.chutesApiKey
        cohere = vault.cohereApiKey
        cfToken = vault.cloudflareApiToken
        cfAccount = vault.cloudflareAccountId
        bridgeTok = vault.termuxSecret
        bridgePort = vault.termuxPort.toString()
        onKeysChanged()
    }

    fun draftSlotValues(): Map<String, String> = mapOf(
        VaultStore.SLOT_GEMINI to gem.trim(),
        VaultStore.SLOT_OPENROUTER to orKey.trim(),
        VaultStore.SLOT_GROQ to groq.trim(),
        VaultStore.SLOT_MISTRAL to mistral.trim(),
        VaultStore.SLOT_CHUTES to chutes.trim(),
        VaultStore.SLOT_COHERE to cohere.trim(),
        VaultStore.SLOT_CF_TOKEN to cfToken.trim(),
        VaultStore.SLOT_CF_ACCOUNT to cfAccount.trim(),
        VaultStore.SLOT_TERMUX to bridgeTok.trim(),
        VaultStore.SLOT_TERMUX_PORT to bridgePort.trim()
    )

    fun keyDraftFor(provider: ProviderKind): String = when (provider) {
        ProviderKind.GEMINI_FREE -> gem.trim()
        ProviderKind.OPENROUTER_FREE -> orKey.trim()
        ProviderKind.GROQ_FREE -> groq.trim()
        ProviderKind.MISTRAL_FREE -> mistral.trim()
        ProviderKind.CHUTES_FREE -> chutes.trim()
        ProviderKind.COHERE_FREE -> cohere.trim()
        ProviderKind.CLOUDFLARE_FREE -> cfToken.trim()
        ProviderKind.TERMUX_CLI -> bridgeTok.trim()
    }

    fun openPreview(rawText: String) {
        val batch = EnvImportParser.parse(rawText, draftSlotValues())
        if (batch.items.isEmpty()) {
            statusIsError = true
            statusMsg = "No recognizable API keys or KEY=VALUE / KEY: value entries found."
        } else {
            statusMsg = null
            previewBatch = batch
        }
    }

    fun runVerify(provider: ProviderKind) {
        val key = keyDraftFor(provider)
        if (key.isBlank() || provider in testingSet) return
        testingSet = testingSet + provider
        scope.launch {
            val res = validator.verify(provider, key)
            val (label, statusKey, ms) = when (res) {
                is KeyCheckResult.Valid -> Triple("OK · ${res.latencyMs}ms", "OK", res.latencyMs)
                is KeyCheckResult.InvalidKey -> Triple("${res.httpCode} Invalid", "${res.httpCode} Invalid", res.latencyMs)
                is KeyCheckResult.RateLimited -> Triple("429 Limited", "429", res.latencyMs)
                is KeyCheckResult.UnexpectedStatus -> Triple("HTTP ${res.httpCode}", "HTTP ${res.httpCode}", null)
                is KeyCheckResult.NetworkError -> Triple("Net err", "Net err", null)
            }
            badgeMap[provider] = label
            vault.saveVerificationMeta(provider, statusKey, ms)
            onKeysChanged()
            testingSet = testingSet - provider
        }
    }

    val envFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val readResult = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val bytes = stream.readNBytes(EnvImportParser.MAX_ENV_FILE_BYTES + 1)
                        EnvImportParser.decodeTextBytes(bytes).getOrThrow()
                    } ?: error("Could not open selected file.")
                }
            }
            readResult.onSuccess { text ->
                openPreview(text)
            }.onFailure { err ->
                statusIsError = true
                statusMsg = "Could not read file: ${err.message ?: "unknown error"}"
            }
        }
    }

    QuotaSettingsContent(
        openRouterUsed = openRouterUsed,
        geminiUsed = geminiUsed,
        themeMode = themeMode,
        onThemeChange = onThemeChange,
        gem = gem, onGemChange = { gem = it; statusMsg = null },
        orKey = orKey, onOrKeyChange = { orKey = it; statusMsg = null },
        groq = groq, onGroqChange = { groq = it; statusMsg = null },
        mistral = mistral, onMistralChange = { mistral = it; statusMsg = null },
        chutes = chutes, onChutesChange = { chutes = it; statusMsg = null },
        cohere = cohere, onCohereChange = { cohere = it; statusMsg = null },
        cfToken = cfToken, onCfTokenChange = { cfToken = it; statusMsg = null },
        cfAccount = cfAccount, onCfAccountChange = { cfAccount = it; statusMsg = null },
        bridgeTok = bridgeTok, onBridgeTokChange = { bridgeTok = it; statusMsg = null },
        bridgePort = bridgePort, onBridgePortChange = { bridgePort = it.filter { ch -> ch.isDigit() }.take(5); statusMsg = null },
        envBlob = envBlob, onEnvBlobChange = { envBlob = it; statusMsg = null; statusIsError = false },
        statusMsg = statusMsg,
        statusIsError = statusIsError,
        verifyBadges = badgeMap,
        testingProviders = testingSet,
        onPickEnvFile = { envFilePicker.launch(arrayOf("*/*")) },
        onPreviewPastedEnv = { openPreview(envBlob) },
        onVerifyProvider = { runVerify(it) },
        onVerifyAllSaved = {
            ProviderKind.entries
                .filter { it != ProviderKind.TERMUX_CLI && keyDraftFor(it).isNotBlank() }
                .forEach { runVerify(it) }
        },
        onSaveVault = {
            gem = gem.trim(); orKey = orKey.trim(); groq = groq.trim()
            mistral = mistral.trim(); chutes = chutes.trim(); cohere = cohere.trim()
            cfToken = cfToken.trim(); cfAccount = cfAccount.trim(); bridgeTok = bridgeTok.trim()
            val parsedPort = (bridgePort.toIntOrNull() ?: VaultStore.DEFAULT_TERMUX_PORT).coerceIn(1024, 65535)
            bridgePort = parsedPort.toString()

            vault.geminiApiKey = gem
            vault.openRouterApiKey = orKey
            vault.groqApiKey = groq
            vault.mistralApiKey = mistral
            vault.chutesApiKey = chutes
            vault.cohereApiKey = cohere
            vault.cloudflareApiToken = cfToken
            vault.cloudflareAccountId = cfAccount
            vault.termuxSecret = bridgeTok
            vault.termuxPort = parsedPort
            onKeysChanged()

            val savedCount = listOf(gem, orKey, groq, mistral, chutes, cohere).count { it.isNotBlank() } +
                if (cfToken.isNotBlank() && cfAccount.isNotBlank()) 1 else 0
            statusIsError = false
            statusMsg = "Saved $savedCount cloud provider(s) & Termux port $parsedPort to encrypted vault."
        },
        previewBatch = previewBatch,
        onDismissPreview = { previewBatch = null },
        onApplyPreview = { selected ->
            val labels = vault.applyParsedSlots(selected)
            syncFromVault()
            envBlob = ""
            previewBatch = null
            statusIsError = false
            statusMsg = "Applied ${labels.size} key(s): ${labels.joinToString(", ")}"
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuotaSettingsContent(
    openRouterUsed: Int,
    geminiUsed: Int,
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    onThemeChange: (ThemeMode) -> Unit = {},
    gem: String, onGemChange: (String) -> Unit,
    orKey: String, onOrKeyChange: (String) -> Unit,
    groq: String, onGroqChange: (String) -> Unit,
    mistral: String, onMistralChange: (String) -> Unit,
    chutes: String, onChutesChange: (String) -> Unit,
    cohere: String, onCohereChange: (String) -> Unit,
    cfToken: String, onCfTokenChange: (String) -> Unit,
    cfAccount: String, onCfAccountChange: (String) -> Unit,
    bridgeTok: String, onBridgeTokChange: (String) -> Unit,
    bridgePort: String, onBridgePortChange: (String) -> Unit,
    envBlob: String, onEnvBlobChange: (String) -> Unit,
    statusMsg: String? = null,
    statusIsError: Boolean = false,
    verifyBadges: Map<ProviderKind, String> = emptyMap(),
    testingProviders: Set<ProviderKind> = emptySet(),
    onPickEnvFile: () -> Unit = {},
    onPreviewPastedEnv: () -> Unit = {},
    onVerifyProvider: (ProviderKind) -> Unit = {},
    onVerifyAllSaved: () -> Unit = {},
    onSaveVault: () -> Unit = {},
    previewBatch: ParsedEnvBatch? = null,
    onDismissPreview: () -> Unit = {},
    onApplyPreview: (List<ParsedKeySlot>) -> Unit = {}
) {
    val c = VoleThemeTokens.colors
    val cfReady = cfToken.isNotBlank() && cfAccount.isNotBlank()
    val activeCount = listOf(gem, orKey, groq, mistral, chutes, cohere).count { it.isNotBlank() } + if (cfReady) 1 else 0
    val crispShape = RoundedCornerShape(VoleTokens.RadiusControl)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.paper)
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = VoleTokens.PageMargin),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(Modifier.height(6.dp))
        Text("Quota & Vault", style = MaterialTheme.typography.headlineSmall, color = c.ink)

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("OpenRouter", style = MaterialTheme.typography.labelMedium, color = c.muted)
                Text("$openRouterUsed / 50", style = MaterialTheme.typography.headlineMedium, fontFamily = IbmPlexMonoFontFamily, color = c.ink)
                LinearProgressIndicator(
                    progress = { (openRouterUsed / 50f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = if (openRouterUsed >= 45) c.accentAccessible else c.ink,
                    trackColor = c.hairline
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Gemini Free", style = MaterialTheme.typography.labelMedium, color = c.muted)
                Text("$geminiUsed / 250", style = MaterialTheme.typography.headlineMedium, fontFamily = IbmPlexMonoFontFamily, color = c.ink)
                LinearProgressIndicator(
                    progress = { (geminiUsed / 250f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = if (geminiUsed >= 225) c.accentAccessible else c.ink,
                    trackColor = c.hairline
                )
            }
        }
        Text("$activeCount of 7 cloud providers configured for auto-failover", style = MaterialTheme.typography.bodySmall, color = c.muted)

        HorizontalDivider(thickness = 1.dp, color = c.hairline)
        Text("Appearance", style = MaterialTheme.typography.labelMedium, color = c.muted)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { m ->
                val selected = themeMode == m
                OutlinedButton(
                    onClick = { onThemeChange(m) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = crispShape,
                    border = BorderStroke(1.dp, if (selected) c.ink else c.hairline)
                ) {
                    Text(m.name.lowercase().replaceFirstChar { it.uppercase() }, color = if (selected) c.ink else c.muted)
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = c.hairline)
        Text("Universal .env / .txt Importer", style = MaterialTheme.typography.labelMedium, color = c.muted)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, c.hairline, crispShape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Pick any .env, .env.local, or .txt file (UTF-8 / UTF-16) or paste lines below. You'll preview masked diffs before anything overwrites your vault.",
                style = MaterialTheme.typography.bodySmall,
                color = c.muted
            )
            OutlinedButton(
                onClick = onPickEnvFile,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = crispShape,
                border = BorderStroke(1.dp, c.ink)
            ) {
                Text("Upload .env / .txt file", fontWeight = FontWeight.Medium, color = c.ink)
            }
            OutlinedTextField(
                value = envBlob,
                onValueChange = onEnvBlobChange,
                label = { Text("Paste KEY=value, KEY: value, or raw keys") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
                shape = crispShape
            )
            Button(
                onClick = onPreviewPastedEnv,
                enabled = envBlob.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = crispShape,
                colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.paper)
            ) {
                Text("Preview & sort keys", fontWeight = FontWeight.SemiBold)
            }
            statusMsg?.let {
                HorizontalDivider(thickness = 1.dp, color = c.hairline)
                Text(it, style = MaterialTheme.typography.bodySmall, color = if (statusIsError) c.danger else c.ink)
            }
        }

        HorizontalDivider(thickness = 1.dp, color = c.hairline)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Encrypted Keystore (FLAG_SECURE)", style = MaterialTheme.typography.labelMedium, color = c.muted)
            TextButton(
                onClick = onVerifyAllSaved,
                enabled = activeCount > 0 && testingProviders.isEmpty(),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Test all saved", color = c.accentAccessible, fontWeight = FontWeight.SemiBold)
            }
        }

        SecretFieldWithVerify("Gemini API Key", gem, crispShape, verifyBadges[ProviderKind.GEMINI_FREE], ProviderKind.GEMINI_FREE in testingProviders, onGemChange) { onVerifyProvider(ProviderKind.GEMINI_FREE) }
        SecretFieldWithVerify("OpenRouter API Key", orKey, crispShape, verifyBadges[ProviderKind.OPENROUTER_FREE], ProviderKind.OPENROUTER_FREE in testingProviders, onOrKeyChange) { onVerifyProvider(ProviderKind.OPENROUTER_FREE) }
        SecretFieldWithVerify("Groq API Key (Chat + Whisper)", groq, crispShape, verifyBadges[ProviderKind.GROQ_FREE], ProviderKind.GROQ_FREE in testingProviders, onGroqChange) { onVerifyProvider(ProviderKind.GROQ_FREE) }
        SecretFieldWithVerify("Mistral API Key", mistral, crispShape, verifyBadges[ProviderKind.MISTRAL_FREE], ProviderKind.MISTRAL_FREE in testingProviders, onMistralChange) { onVerifyProvider(ProviderKind.MISTRAL_FREE) }
        SecretFieldWithVerify("Chutes.ai API Key", chutes, crispShape, verifyBadges[ProviderKind.CHUTES_FREE], ProviderKind.CHUTES_FREE in testingProviders, onChutesChange) { onVerifyProvider(ProviderKind.CHUTES_FREE) }
        SecretFieldWithVerify("Cohere API Key", cohere, crispShape, verifyBadges[ProviderKind.COHERE_FREE], ProviderKind.COHERE_FREE in testingProviders, onCohereChange) { onVerifyProvider(ProviderKind.COHERE_FREE) }
        SecretFieldWithVerify("Cloudflare API Token", cfToken, crispShape, verifyBadges[ProviderKind.CLOUDFLARE_FREE], ProviderKind.CLOUDFLARE_FREE in testingProviders, onCfTokenChange) { onVerifyProvider(ProviderKind.CLOUDFLARE_FREE) }

        OutlinedTextField(
            value = cfAccount,
            onValueChange = onCfAccountChange,
            label = { Text("Cloudflare Account ID") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = crispShape
        )
        SecretField("Termux HMAC Secret", bridgeTok, crispShape, onBridgeTokChange)
        OutlinedTextField(
            value = bridgePort,
            onValueChange = onBridgePortChange,
            label = { Text("Termux Bridge Port (1024–65535)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = crispShape
        )

        Button(
            onClick = onSaveVault,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = crispShape,
            colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.paper)
        ) {
            Text("Save to vault", fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(16.dp))
    }

    if (previewBatch != null) {
        ModalBottomSheet(
            onDismissRequest = onDismissPreview,
            containerColor = c.surface,
            contentColor = c.ink
        ) {
            EnvImportPreviewSheetContent(
                batch = previewBatch,
                onCancel = onDismissPreview,
                onApply = onApplyPreview
            )
        }
    }
}

@Composable
fun EnvImportPreviewSheetContent(
    batch: ParsedEnvBatch,
    onCancel: () -> Unit,
    onApply: (List<ParsedKeySlot>) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = VoleThemeTokens.colors
    val crispShape = RoundedCornerShape(VoleTokens.RadiusControl)
    var overwriteAll by remember(batch) { mutableStateOf(false) }
    val checkedMap = remember(batch) {
        mutableStateMapOf<String, Boolean>().apply {
            batch.items.forEach { item ->
                put(item.slot, item.diffStatus == KeyDiffStatus.NEW)
            }
        }
    }

    val selectedItems = batch.items.filter { checkedMap[it.slot] == true }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(c.surface)
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Preview Import", style = MaterialTheme.typography.titleLarge, color = c.ink)
        Text(
            "Detected ${batch.items.size} key(s)${if (batch.unrecognizedCount > 0) " · ${batch.unrecognizedCount} unrecognized skipped" else ""}. Raw secrets stay masked.",
            style = MaterialTheme.typography.bodySmall,
            color = c.muted
        )

        if (batch.items.any { it.diffStatus == KeyDiffStatus.OVERWRITE }) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Overwrite existing", style = MaterialTheme.typography.bodyMedium, color = c.ink)
                Switch(
                    checked = overwriteAll,
                    onCheckedChange = { enable ->
                        overwriteAll = enable
                        batch.items.filter { it.diffStatus == KeyDiffStatus.OVERWRITE }.forEach {
                            checkedMap[it.slot] = enable
                        }
                    }
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(batch.items, key = { it.slot }) { item ->
                val checked = checkedMap[item.slot] == true
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .border(1.dp, c.hairline, crispShape)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { checkedMap[item.slot] = it }
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(item.label, style = MaterialTheme.typography.titleSmall, color = c.ink, maxLines = 1)
                        Text(
                            item.maskedPreview,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = IbmPlexMonoFontFamily,
                            color = c.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = item.diffStatus.name,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = IbmPlexMonoFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        color = when (item.diffStatus) {
                            KeyDiffStatus.NEW -> c.accentAccessible
                            KeyDiffStatus.OVERWRITE -> c.danger
                            KeyDiffStatus.UNCHANGED -> c.muted
                        }
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = crispShape,
                border = BorderStroke(1.dp, c.hairline)
            ) {
                Text("Cancel", color = c.muted)
            }
            Button(
                onClick = { onApply(selectedItems) },
                enabled = selectedItems.isNotEmpty(),
                modifier = Modifier.weight(1f).height(48.dp),
                shape = crispShape,
                colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.paper)
            ) {
                Text("Apply ${selectedItems.size} key(s)", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SecretFieldWithVerify(
    label: String,
    value: String,
    shape: RoundedCornerShape,
    badge: String?,
    testing: Boolean,
    onValueChange: (String) -> Unit,
    onVerify: () -> Unit
) {
    val c = VoleThemeTokens.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SecretField(label = label, value = value, shape = shape, onValueChange = onValueChange)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = when {
                    testing -> "Checking /models…"
                    !badge.isNullOrBlank() -> badge
                    value.isNotBlank() -> "Saved (not verified)"
                    else -> "Empty"
                },
                style = MaterialTheme.typography.labelSmall,
                fontFamily = IbmPlexMonoFontFamily,
                color = when {
                    badge?.startsWith("OK") == true -> c.accentAccessible
                    badge != null -> c.danger
                    else -> c.muted
                }
            )
            TextButton(
                onClick = onVerify,
                enabled = value.isNotBlank() && !testing,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 10.dp)
            ) {
                Text("Test", color = if (value.isNotBlank() && !testing) c.ink else c.muted)
            }
        }
    }
}

@Composable
private fun SecretField(
    label: String,
    value: String,
    shape: RoundedCornerShape,
    onValueChange: (String) -> Unit
) {
    var revealed by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            autoCorrectEnabled = false
        ),
        trailingIcon = {
            IconButton(onClick = { revealed = !revealed }, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = if (revealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = if (revealed) "Hide key" else "Show key"
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = shape
    )
}
