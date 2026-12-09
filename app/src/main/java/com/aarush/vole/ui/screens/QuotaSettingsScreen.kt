package com.aarush.vole.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.aarush.vole.data.security.SmartImportResult
import com.aarush.vole.data.security.VaultStore
import com.aarush.vole.ui.theme.ThemeMode
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens

@Composable
fun QuotaSettingsScreen(
    openRouterUsed: Int,
    geminiUsed: Int,
    vault: VaultStore,
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    onThemeChange: (ThemeMode) -> Unit = {}
) {
    val context = LocalContext.current
    var gem by remember { mutableStateOf(vault.geminiApiKey) }
    var orKey by remember { mutableStateOf(vault.openRouterApiKey) }
    var groq by remember { mutableStateOf(vault.groqApiKey) }
    var mistral by remember { mutableStateOf(vault.mistralApiKey) }
    var chutes by remember { mutableStateOf(vault.chutesApiKey) }
    var cohere by remember { mutableStateOf(vault.cohereApiKey) }
    var cfToken by remember { mutableStateOf(vault.cloudflareApiToken) }
    var cfAccount by remember { mutableStateOf(vault.cloudflareAccountId) }
    var bridgeTok by remember { mutableStateOf(vault.termuxSecret) }
    var envBlob by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf<String?>(null) }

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
    }

    fun applySmartImport(rawText: String) {
        val result: SmartImportResult = vault.smartImportEnv(rawText)
        if (result.sortedLabels.isNotEmpty()) {
            syncFromVault()
            envBlob = ""
            val skipped = if (result.unrecognizedLines > 0) " (${result.unrecognizedLines} unrecognized line(s) skipped)" else ""
            statusMsg = "Sorted & saved ${result.sortedLabels.size} key(s): ${result.sortedLabels.joinToString(", ")}$skipped"
        } else {
            statusMsg = "No recognizable API keys or KEY=VALUE entries found."
        }
    }

    val envFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
        }.onSuccess { text ->
            if (text.isBlank()) {
                statusMsg = "Selected file is empty."
            } else {
                applySmartImport(text)
            }
        }.onFailure { err ->
            statusMsg = "Could not read file: ${err.message ?: "unknown error"}"
        }
    }

    val activeCount = listOf(gem, orKey, groq, mistral, chutes, cohere, cfToken).count { it.isNotBlank() }
    val crispShape = RoundedCornerShape(6.dp)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VoleThemeTokens.colors.paper)
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = VoleTokens.PageMargin),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(Modifier.height(6.dp))
        Text("Quota & Vault", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = VoleThemeTokens.colors.ink)

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("OpenRouter", style = MaterialTheme.typography.labelMedium, color = VoleThemeTokens.colors.muted)
                Text("$openRouterUsed / 50", style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = VoleThemeTokens.colors.ink)
                LinearProgressIndicator(
                    progress = { (openRouterUsed / 50f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = if (openRouterUsed >= 45) VoleThemeTokens.colors.accent else VoleThemeTokens.colors.ink,
                    trackColor = VoleThemeTokens.colors.hairline
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Gemini Free", style = MaterialTheme.typography.labelMedium, color = VoleThemeTokens.colors.muted)
                Text("$geminiUsed / 250", style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = VoleThemeTokens.colors.ink)
                LinearProgressIndicator(
                    progress = { (geminiUsed / 250f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = VoleThemeTokens.colors.ink,
                    trackColor = VoleThemeTokens.colors.hairline
                )
            }
        }
        Text("$activeCount of 7 cloud providers configured for auto-failover", style = MaterialTheme.typography.bodySmall, color = VoleThemeTokens.colors.muted)

        HorizontalDivider(thickness = 1.dp, color = VoleThemeTokens.colors.hairline)
        Text("Appearance", style = MaterialTheme.typography.labelMedium, color = VoleThemeTokens.colors.muted)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { m ->
                val selected = themeMode == m
                OutlinedButton(
                    onClick = { onThemeChange(m) },
                    modifier = Modifier.weight(1f),
                    shape = crispShape,
                    border = BorderStroke(1.dp, if (selected) VoleThemeTokens.colors.ink else VoleThemeTokens.colors.hairline)
                ) {
                    Text(m.name.lowercase().replaceFirstChar { it.uppercase() }, color = if (selected) VoleThemeTokens.colors.ink else VoleThemeTokens.colors.muted)
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = VoleThemeTokens.colors.hairline)
        Text("Smart .env & Key Auto-Router", style = MaterialTheme.typography.labelMedium, color = VoleThemeTokens.colors.muted)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, VoleThemeTokens.colors.hairline, crispShape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Upload a .env file or paste raw keys / KEY=VALUE lines. Vole automatically detects prefixes (AQ.A, AIza, sk-or-, gsk_, mstrl_, cpk_, 64-hex Termux) and sorts each key into its slot.",
                style = MaterialTheme.typography.bodySmall,
                color = VoleThemeTokens.colors.muted
            )
            OutlinedButton(
                onClick = { envFilePicker.launch(arrayOf("*/*")) },
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = crispShape,
                border = BorderStroke(1.dp, VoleThemeTokens.colors.ink)
            ) {
                Text("Upload .env file", fontWeight = FontWeight.Medium, color = VoleThemeTokens.colors.ink)
            }
            OutlinedTextField(
                value = envBlob,
                onValueChange = { envBlob = it; statusMsg = null },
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
                colors = ButtonDefaults.buttonColors(containerColor = VoleThemeTokens.colors.ink, contentColor = VoleThemeTokens.colors.paper)
            ) {
                Text("Auto-sort & save", fontWeight = FontWeight.SemiBold)
            }
            statusMsg?.let {
                HorizontalDivider(thickness = 1.dp, color = VoleThemeTokens.colors.hairline)
                Text(it, style = MaterialTheme.typography.bodySmall, color = VoleThemeTokens.colors.ink)
            }
        }

        HorizontalDivider(thickness = 1.dp, color = VoleThemeTokens.colors.hairline)
        Text("Encrypted Keystore (AES-256-GCM)", style = MaterialTheme.typography.labelMedium, color = VoleThemeTokens.colors.muted)

        SecretField("Gemini API Key", gem, crispShape) { gem = it; statusMsg = null }
        SecretField("OpenRouter API Key", orKey, crispShape) { orKey = it; statusMsg = null }
        SecretField("Groq API Key", groq, crispShape) { groq = it; statusMsg = null }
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

        Button(
            onClick = {
                gem = gem.trim(); orKey = orKey.trim(); groq = groq.trim()
                mistral = mistral.trim(); chutes = chutes.trim(); cohere = cohere.trim()
                cfToken = cfToken.trim(); cfAccount = cfAccount.trim(); bridgeTok = bridgeTok.trim()
                vault.geminiApiKey = gem
                vault.openRouterApiKey = orKey
                vault.groqApiKey = groq
                vault.mistralApiKey = mistral
                vault.chutesApiKey = chutes
                vault.cohereApiKey = cohere
                vault.cloudflareApiToken = cfToken
                vault.cloudflareAccountId = cfAccount
                vault.termuxSecret = bridgeTok
                statusMsg = "Saved $activeCount cloud provider(s) to encrypted vault."
            },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = crispShape,
            colors = ButtonDefaults.buttonColors(containerColor = VoleThemeTokens.colors.ink, contentColor = VoleThemeTokens.colors.paper)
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
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = shape
    )
}
