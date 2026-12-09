package com.aarush.vole.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.aarush.vole.ui.theme.VoleThemeTokens
import androidx.compose.foundation.BorderStroke
import com.aarush.vole.ui.theme.ThemeMode
import com.aarush.vole.ui.theme.VoleTokens

@Composable
fun QuotaSettingsScreen(
    openRouterUsed: Int,
    geminiUsed: Int,
    initialGeminiKey: String,
    initialOpenRouterKey: String,
    initialTermuxToken: String,
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    onThemeChange: (ThemeMode) -> Unit = {},
    onSave: (gemini: String, openRouter: String, termuxToken: String) -> Unit
) {
    var gem by remember { mutableStateOf(initialGeminiKey) }
    var orKey by remember { mutableStateOf(initialOpenRouterKey) }
    var bridgeTok by remember { mutableStateOf(initialTermuxToken) }
    var saved by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VoleThemeTokens.colors.paper)
            // Scrolls so the Save button stays reachable on small screens and with the keyboard open.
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

        OutlinedTextField(
            value = gem,
            onValueChange = { gem = it; saved = false },
            label = { Text("Gemini API Key") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(12.dp)
        )
        OutlinedTextField(
            value = orKey,
            onValueChange = { orKey = it; saved = false },
            label = { Text("OpenRouter API Key") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(12.dp)
        )
        OutlinedTextField(
            value = bridgeTok,
            onValueChange = { bridgeTok = it; saved = false },
            label = { Text("Termux HMAC Secret") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(12.dp)
        )

        Spacer(Modifier.height(6.dp))
        Button(
            onClick = {
                // Pasted keys often carry stray spaces or newlines, which break auth.
                gem = gem.trim(); orKey = orKey.trim(); bridgeTok = bridgeTok.trim()
                onSave(gem, orKey, bridgeTok)
                saved = true
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = VoleThemeTokens.colors.ink, contentColor = VoleThemeTokens.colors.paper)
        ) {
            Text("Save to vault", fontWeight = FontWeight.SemiBold)
        }
        if (saved) Text("Saved.", style = MaterialTheme.typography.bodySmall, color = VoleThemeTokens.colors.muted)
        Spacer(Modifier.height(16.dp))
    }
}
