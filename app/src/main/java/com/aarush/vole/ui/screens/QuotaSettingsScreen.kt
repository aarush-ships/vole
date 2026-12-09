package com.aarush.vole.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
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

    val activeCount = listOf(gem, orKey, groq, mistral, chutes, cohere, cfToken).count { it.isNotBlank() }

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
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (selected) VoleThemeTokens.colors.ink else VoleThemeTokens.colors.hairline)
                ) {
                    Text(m.name.lowercase().replaceFirstChar { it.uppercase() }, color = if (selected) VoleThemeTokens.colors.ink else VoleThemeTokens.colors.muted)
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = VoleThemeTokens.colors.hairline)
        Text("Encrypted Keystore (AES-256-GCM)", style = MaterialTheme.typography.labelMedium, color = VoleThemeTokens.colors.muted)

        SecretField("Gemini API Key", gem) { gem = it; statusMsg = null }
        SecretField("OpenRouter API Key", orKey) { orKey = it; statusMsg = null }
        SecretField("Groq API Key", groq) { groq = it; statusMsg = null }
        SecretField("Mistral API Key", mistral) { mistral = it; statusMsg = null }
        SecretField("Chutes.ai API Key", chutes) { chutes = it; statusMsg = null }
        SecretField("Cohere API Key", cohere) { cohere = it; statusMsg = null }
        SecretField("Cloudflare API Token", cfToken) { cfToken = it; statusMsg = null }
        OutlinedTextField(
            value = cfAccount,
            onValueChange = { cfAccount = it; statusMsg = null },
            label = { Text("Cloudflare Account ID") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(12.dp)
        )
        SecretField("Termux HMAC Secret", bridgeTok) { bridgeTok = it; statusMsg = null }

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
                statusMsg = "Saved to encrypted vault."
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = VoleThemeTokens.colors.ink, contentColor = VoleThemeTokens.colors.paper)
        ) {
            Text("Save to vault", fontWeight = FontWeight.SemiBold)
        }

        HorizontalDivider(thickness = 1.dp, color = VoleThemeTokens.colors.hairline)
        Text("Bulk import from .env", style = MaterialTheme.typography.labelMedium, color = VoleThemeTokens.colors.muted)
        OutlinedTextField(
            value = envBlob,
            onValueChange = { envBlob = it; statusMsg = null },
            label = { Text("Paste KEY=VALUE lines") },
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )
        OutlinedButton(
            onClick = {
                val imported = vault.importEnvText(envBlob)
                if (imported > 0) {
                    gem = vault.geminiApiKey; orKey = vault.openRouterApiKey; groq = vault.groqApiKey
                    mistral = vault.mistralApiKey; chutes = vault.chutesApiKey; cohere = vault.cohereApiKey
                    cfToken = vault.cloudflareApiToken; cfAccount = vault.cloudflareAccountId; bridgeTok = vault.termuxSecret
                    envBlob = ""
                    statusMsg = "Imported $imported key(s) into encrypted vault."
                } else {
                    statusMsg = "No matching KEY=VALUE entries found."
                }
            },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, VoleThemeTokens.colors.hairline)
        ) {
            Text("Import .env keys", color = VoleThemeTokens.colors.ink)
        }
        statusMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = VoleThemeTokens.colors.muted) }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SecretField(label: String, value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp)
    )
}
