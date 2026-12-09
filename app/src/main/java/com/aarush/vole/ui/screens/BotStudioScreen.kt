package com.aarush.vole.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aarush.vole.data.db.BotEntity
import com.aarush.vole.data.db.PermissionMode
import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens
import java.util.UUID

/**
 * Full MausBot-style Bot Customizer: create/edit persona, provider, model,
 * permission mode, and per-bot Layer 1/2/3 capabilities, or import JSON.
 */
@Composable
fun BotStudioScreen(
    existing: BotEntity? = null,
    onBack: () -> Unit,
    onSave: (BotEntity) -> Unit,
    /** Returns an error message to show, or null when the import worked. */
    onImportJson: (String) -> String?
) {
    val c = VoleThemeTokens.colors
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var handle by remember { mutableStateOf(existing?.handle ?: "") }
    var roleTag by remember { mutableStateOf(existing?.roleTag ?: "") }
    var systemPrompt by remember { mutableStateOf(existing?.systemPrompt ?: "") }
    var provider by remember { mutableStateOf(existing?.provider ?: ProviderKind.GEMINI_FREE) }
    var modelId by remember { mutableStateOf(existing?.modelId ?: "gemini-2.5-flash") }
    var permMode by remember { mutableStateOf(existing?.permissionMode ?: PermissionMode.AUTO_SAFE) }
    var allowIntents by remember { mutableStateOf(existing?.allowIntents ?: true) }
    var allowTermux by remember { mutableStateOf(existing?.allowTermux ?: true) }
    var allowAccessibility by remember { mutableStateOf(existing?.allowAccessibility ?: false) }
    var importBlob by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    // Termux CLI engines aren't wired up yet, so only offer engines that can actually answer.
    val providerChoices = ProviderKind.entries.filter { it != ProviderKind.TERMUX_CLI || provider == ProviderKind.TERMUX_CLI }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.paper)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VoleTokens.PageMargin, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(if (existing == null) "New agent" else "Edit ${existing.name}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = c.ink)
            TextButton(onClick = onBack) { Text("Close", color = c.muted) }
        }

        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Agent name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
        OutlinedTextField(value = handle, onValueChange = { handle = it }, label = { Text("Handle (@mention)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
        OutlinedTextField(value = roleTag, onValueChange = { roleTag = it }, label = { Text("Role summary") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
        OutlinedTextField(value = systemPrompt, onValueChange = { systemPrompt = it }, label = { Text("Personality & instructions") }, minLines = 3, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))

        HorizontalDivider(thickness = 1.dp, color = c.hairline)
        Text("Engine & model", style = MaterialTheme.typography.labelMedium, color = c.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            providerChoices.forEach { kind ->
                val selected = provider == kind
                OutlinedButton(
                    onClick = {
                        provider = kind
                        modelId = when (kind) {
                            ProviderKind.GEMINI_FREE -> "gemini-2.5-flash"
                            ProviderKind.OPENROUTER_FREE -> "deepseek/deepseek-r1:free"
                            ProviderKind.TERMUX_CLI -> "crush"
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (selected) c.ink else c.hairline)
                ) {
                    Text(kind.name.substringBefore("_"), color = if (selected) c.ink else c.muted, fontFamily = FontFamily.Monospace)
                }
            }
        }
        OutlinedTextField(value = modelId, onValueChange = { modelId = it }, label = { Text("Model ID") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))

        HorizontalDivider(thickness = 1.dp, color = c.hairline)
        Text("Permissions & 3-layer access", style = MaterialTheme.typography.labelMedium, color = c.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            PermissionMode.entries.forEach { m ->
                val selected = permMode == m
                OutlinedButton(
                    onClick = { permMode = m },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (selected) c.ink else c.hairline)
                ) {
                    Text(m.name.replace("_", " "), color = if (selected) c.ink else c.muted)
                }
            }
        }

        ToggleRow("Layer 1 · Android Intents", allowIntents) { allowIntents = it }
        ToggleRow("Layer 2 · Termux Shell & API", allowTermux) { allowTermux = it }
        ToggleRow("Layer 3 · Accessibility UI", allowAccessibility) { allowAccessibility = it }

        Button(
            onClick = {
                val safeName = name.trim().ifBlank { "Custom Bot" }
                // Handles are used as @mentions: keep them to lowercase letters, digits, _ and -.
                val cleanHandle = handle.trim().removePrefix("@").lowercase().filter { it.isLetterOrDigit() || it == '_' || it == '-' }
                val safeHandle = cleanHandle.ifBlank { safeName.lowercase().filter { it.isLetterOrDigit() } }.take(32)
                onSave(
                    BotEntity(
                        id = existing?.id ?: "bot_${UUID.randomUUID().toString().take(8)}",
                        name = safeName,
                        handle = safeHandle.ifBlank { "agent" },
                        roleTag = roleTag.trim().ifBlank { "Custom Agent" },
                        systemPrompt = systemPrompt.trim().ifBlank { "Helpful pocket assistant." },
                        provider = provider,
                        modelId = modelId.trim().ifBlank { "gemini-2.5-flash" },
                        permissionMode = permMode,
                        allowIntents = allowIntents,
                        allowTermux = allowTermux,
                        allowAccessibility = allowAccessibility
                    )
                )
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.paper)
        ) {
            Text("Save agent", fontWeight = FontWeight.SemiBold)
        }

        HorizontalDivider(thickness = 1.dp, color = c.hairline)
        Text("Import from MausBot / Grok Bot JSON", style = MaterialTheme.typography.labelMedium, color = c.muted)
        OutlinedTextField(value = importBlob, onValueChange = { importBlob = it; importError = null }, label = { Text("Paste grok-bot-export JSON") }, minLines = 2, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
        OutlinedButton(
            onClick = { if (importBlob.isNotBlank()) importError = onImportJson(importBlob) },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, c.hairline)
        ) {
            Text("Import bot", color = c.ink)
        }
        importError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val c = VoleThemeTokens.colors
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = c.ink)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
