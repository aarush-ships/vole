package com.aarush.vole.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.aarush.vole.data.security.SmartImportResult
import com.aarush.vole.data.security.VaultStore
import com.aarush.vole.ui.theme.ThemeMode
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_ENV_FILE_BYTES = 64 * 1024

@Composable
fun QuotaSettingsScreen(
    openRouterUsed: Int,
    geminiUsed: Int,
    vault: VaultStore,
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    onThemeChange: (ThemeMode) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = VoleThemeTokens.colors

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
    }

    fun applySmartImport(rawText: String) {
        val result: SmartImportResult = vault.smartImportEnv(rawText)
        if (result.sortedLabels.isNotEmpty()) {
            syncFromVault()
            if (result.unrecognizedLines == 0) {
                envBlob = ""
            }
            val skipped = if (result.unrecognizedLines > 0) " (${result.unrecognizedLines} unrecognized line(s) skipped)" else ""
            statusIsError = false
            statusMsg = "Sorted & saved ${result.sortedLabels.size} key(s): ${result.sortedLabels.joinToString(", ")}$skipped"
        } else {
            statusIsError = true
            statusMsg = "No recognizable API keys or KEY=VALUE entries found."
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
                        val bytes = stream.readNBytes(MAX_ENV_FILE_BYTES + 1)
                        if (bytes.size > MAX_ENV_FILE_BYTES) {
                            error("Selected file exceeds 64 KB safety limit.")
                        }
                        if (bytes.any { it == 0.toByte() }) {
                            error("Binary file detected. Select a plain-text .env file.")
                        }
                        bytes.toString(Charsets.UTF_8)
                    }.orEmpty()
                }
            }
            readResult.onSuccess { text ->
                if (text.isBlank()) {
                    statusIsError = true
                    statusMsg = "Selected file is empty."
                } else {
                    applySmartImport(text)
                }
            }.onFailure { err ->
                statusIsError = true
                statusMsg = "Could not read file: ${err.message ?: "unknown error"}"
            }
        }
    }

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
        Text("Quota & Vault", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = c.ink)

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("OpenRouter", style = MaterialTheme.typography.labelMedium, color = c.muted)
                Text("$openRouterUsed / 50", style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = c.ink)
                LinearProgressIndicator(
                    progress = { (openRouterUsed / 50f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = if (openRouterUsed >= 45) c.accent else c.ink,
                    trackColor = c.hairline
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Gemini Free", style = MaterialTheme.typography.labelMedium, color = c.muted)
                Text("$geminiUsed / 250", style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = c.ink)
                LinearProgressIndicator(
                    progress = { (geminiUsed / 250f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = if (geminiUsed >= 225) c.accent else c.ink,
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
                    modifier = Modifier.weight(1f),
                    shape = crispShape,
                    border = BorderStroke(1.dp, if (selected) c.ink else c.hairline)
                ) {
                    Text(m.name.lowercase().replaceFirstChar { it.uppercase() }, color = if (selected) c.ink else c.muted)
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = c.hairline)
        Text("Smart .env & Key Auto-Router", style = MaterialTheme.typography.labelMedium, color = c.muted)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, c.hairline, crispShape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Upload a .env file or paste raw keys / KEY=VALUE lines. Vole automatically detects prefixes (AQ.A, AIza, sk-or-, gsk_, mstrl_, cpk_, 64-hex Termux) and sorts each key into its slot.",
                style = MaterialTheme.typography.bodySmall,
                color = c.muted
            )
            OutlinedButton(
                onClick = { envFilePicker.launch(arrayOf("*/*")) },
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = crispShape,
                border = BorderStroke(1.dp, c.ink)
            ) {
                Text("Upload .env file", fontWeight = FontWeight.Medium, color = c.ink)
            }
            OutlinedTextField(
                value = envBlob,
                onValueChange = { envBlob = it; statusMsg = null; statusIsError = false },
                label = { Text("Paste .env or raw API keys (one per line)") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
                shape = crispShape
            )
            Button(
                onClick = { applySmartImport(envBlob) },
                enabled = envBlob.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = crispShape,
                colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.paper)
            ) {
                Text("Auto-sort & save", fontWeight = FontWeight.SemiBold)
            }
            statusMsg?.let {
                HorizontalDivider(thickness = 1.dp, color = c.hairline)
                Text(it, style = MaterialTheme.typography.bodySmall, color = if (statusIsError) c.danger else c.ink)
            }
        }

        HorizontalDivider(thickness = 1.dp, color = c.hairline)
        Text("Encrypted Keystore (AES-256-GCM)", style = MaterialTheme.typography.labelMedium, color = c.muted)

        SecretField("Gemini API Key", gem, crispShape) { gem = it; statusMsg = null }
        SecretField("OpenRouter API Key", orKey, crispShape) { orKey = it; statusMsg = null }
        SecretField("Groq API Key (Chat + Whisper)", groq, crispShape) { groq = it; statusMsg = null }
        SecretField("Mistral API Key", mistral, crispShape) { mistral = it; statusMsg = null }
        SecretField("Chutes.ai API Key", chutes, crispShape) { chutes = it; statusMsg = null }
        SecretField("Cohere API Key", cohere, crispShape) { cohere = it; statusMsg = null }
        SecretField("Cloudflare API Token", cfToken, crispShape) { cfToken = it; statusMsg = null }
        OutlinedTextField(
            value = cfAccount,
            onValueChange = { cfAccount = it; statusMsg = null },
            label = { Text("Cloudflare Account ID") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = crispShape
        )
        SecretField("Termux HMAC Secret", bridgeTok, crispShape) { bridgeTok = it; statusMsg = null }
        OutlinedTextField(
            value = bridgePort,
            onValueChange = { bridgePort = it.filter { ch -> ch.isDigit() }.take(5); statusMsg = null },
            label = { Text("Termux Bridge Port (1024–65535)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = crispShape
        )

        statusMsg?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = if (statusIsError) c.danger else c.ink)
        }

        Button(
            onClick = {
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

                val savedCount = listOf(gem, orKey, groq, mistral, chutes, cohere).count { it.isNotBlank() } +
                    if (cfToken.isNotBlank() && cfAccount.isNotBlank()) 1 else 0
                statusIsError = false
                statusMsg = "Saved $savedCount cloud provider(s) & Termux port $parsedPort to encrypted vault."
            },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = crispShape,
            colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.paper)
        ) {
            Text("Save to vault", fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(16.dp))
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
            IconButton(onClick = { revealed = !revealed }) {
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
