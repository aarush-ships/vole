package com.aarush.vole.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aarush.vole.data.db.BotEntity
import com.aarush.vole.data.db.PermissionMode
import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.engine.QuotaGovernor
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens
import java.util.UUID

private data class AgentPreset(
    val name: String,
    val handle: String,
    val roleTag: String,
    val systemPrompt: String,
    val provider: ProviderKind,
    val modelId: String,
    val permMode: PermissionMode,
    val allowIntents: Boolean,
    val allowTermux: Boolean,
    val allowAccessibility: Boolean
)

private val BUILTIN_PRESETS = listOf(
    AgentPreset(
        name = "DevGuard",
        handle = "devguard",
        roleTag = "Termux & Repo Auditor",
        systemPrompt = "Audit code, git repos, and Termux environment in one batched read-only /v1/batch call. Never request secrets or leave ~/.vole/workspace.",
        provider = ProviderKind.GEMINI_FREE,
        modelId = QuotaGovernor.defaultModelFor(ProviderKind.GEMINI_FREE),
        permMode = PermissionMode.AUTO_SAFE,
        allowIntents = true,
        allowTermux = true,
        allowAccessibility = false
    ),
    AgentPreset(
        name = "Phone Pilot",
        handle = "pilot2",
        roleTag = "Android UI & Intents",
        systemPrompt = "Fast Android phone operator. Prefer Layer 1 Intents (alarms, apps, drafts) before touching Accessibility UI automation.",
        provider = ProviderKind.GEMINI_FREE,
        modelId = QuotaGovernor.defaultModelFor(ProviderKind.GEMINI_FREE),
        permMode = PermissionMode.ASK_ALWAYS,
        allowIntents = true,
        allowTermux = false,
        allowAccessibility = true
    ),
    AgentPreset(
        name = "Deep Scout",
        handle = "deepscout",
        roleTag = "OpenRouter Analyst",
        systemPrompt = "High-signal researcher on OpenRouter free router. Answer thoroughly with trade-offs in one heavy request.",
        provider = ProviderKind.OPENROUTER_FREE,
        modelId = QuotaGovernor.defaultModelFor(ProviderKind.OPENROUTER_FREE),
        permMode = PermissionMode.READ_ONLY,
        allowIntents = true,
        allowTermux = true,
        allowAccessibility = false
    ),
    AgentPreset(
        name = "Study Buddy",
        handle = "tutor",
        roleTag = "Exam & Concept Tutor",
        systemPrompt = "Friendly, clear tutor. Explain concepts intuitively first, then give crisp exam-ready formulas and 3 practice questions.",
        provider = ProviderKind.GROQ_FREE,
        modelId = QuotaGovernor.defaultModelFor(ProviderKind.GROQ_FREE),
        permMode = PermissionMode.READ_ONLY,
        allowIntents = false,
        allowTermux = false,
        allowAccessibility = false
    )
)

private val RESERVED_HANDLES = setOf("all", "everyone")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BotStudioScreen(
    existing: BotEntity? = null,
    existingHandles: Set<String> = emptySet(),
    onBack: () -> Unit,
    onSave: (BotEntity) -> Unit,
    onImportJson: (String) -> String?
) {
    val c = VoleThemeTokens.colors
    val crispShape = RoundedCornerShape(VoleTokens.RadiusControl)
    var name by remember(existing?.id) { mutableStateOf(existing?.name ?: "") }
    var handle by remember(existing?.id) { mutableStateOf(existing?.handle ?: "") }
    var roleTag by remember(existing?.id) { mutableStateOf(existing?.roleTag ?: "") }
    var systemPrompt by remember(existing?.id) { mutableStateOf(existing?.systemPrompt ?: "") }
    var provider by remember(existing?.id) { mutableStateOf(existing?.provider ?: ProviderKind.GEMINI_FREE) }
    var modelId by remember(existing?.id) { mutableStateOf(existing?.modelId ?: QuotaGovernor.defaultModelFor(ProviderKind.GEMINI_FREE)) }
    var showCustomModel by remember(existing?.id) {
        mutableStateOf(
            existing != null && QuotaGovernor.modelsFor(existing.provider).none { it.id == existing.modelId }
        )
    }
    var permMode by remember(existing?.id) { mutableStateOf(existing?.permissionMode ?: PermissionMode.AUTO_SAFE) }
    var allowIntents by remember(existing?.id) { mutableStateOf(existing?.allowIntents ?: true) }
    var allowTermux by remember(existing?.id) { mutableStateOf(existing?.allowTermux ?: true) }
    var allowAccessibility by remember(existing?.id) { mutableStateOf(existing?.allowAccessibility ?: false) }
    var handleError by remember(existing?.id) { mutableStateOf<String?>(null) }
    var importBlob by remember(existing?.id) { mutableStateOf("") }
    var importError by remember(existing?.id) { mutableStateOf<String?>(null) }

    val providerChoices = remember(existing?.id) {
        ProviderKind.entries.filter { it != ProviderKind.TERMUX_CLI || existing?.provider == ProviderKind.TERMUX_CLI }
    }
    val modelChoices = remember(provider) { QuotaGovernor.modelsFor(provider) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.paper)
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = VoleTokens.PageMargin, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (existing == null) "New agent" else "Edit ${existing.name}",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = c.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            TextButton(onClick = onBack) { Text("Close", color = c.muted) }
        }

        if (existing == null) {
            Text("Auto-load preset (1-tap)", style = MaterialTheme.typography.labelMedium, color = c.muted)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                BUILTIN_PRESETS.forEach { preset ->
                    OutlinedButton(
                        onClick = {
                            name = preset.name
                            handle = preset.handle
                            roleTag = preset.roleTag
                            systemPrompt = preset.systemPrompt
                            provider = preset.provider
                            modelId = preset.modelId
                            permMode = preset.permMode
                            allowIntents = preset.allowIntents
                            allowTermux = preset.allowTermux
                            allowAccessibility = preset.allowAccessibility
                            showCustomModel = false
                            handleError = null
                        },
                        shape = crispShape,
                        border = BorderStroke(1.dp, c.hairline)
                    ) {
                        Text(preset.name, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = c.hairline)
        }

        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Agent name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = crispShape)
        OutlinedTextField(
            value = handle,
            onValueChange = { handle = it; handleError = null },
            label = { Text("Handle (@mention)") },
            isError = handleError != null,
            supportingText = handleError?.let { err -> { Text(err, color = c.danger) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = crispShape
        )
        OutlinedTextField(value = roleTag, onValueChange = { roleTag = it }, label = { Text("Role summary") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = crispShape)
        OutlinedTextField(value = systemPrompt, onValueChange = { systemPrompt = it }, label = { Text("Personality & instructions") }, minLines = 3, modifier = Modifier.fillMaxWidth(), shape = crispShape)

        HorizontalDivider(thickness = 1.dp, color = c.hairline)
        Text("Provider", style = MaterialTheme.typography.labelMedium, color = c.muted)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            providerChoices.forEach { kind ->
                val selected = provider == kind
                OutlinedButton(
                    onClick = {
                        provider = kind
                        modelId = QuotaGovernor.defaultModelFor(kind)
                        showCustomModel = false
                    },
                    shape = crispShape,
                    border = BorderStroke(1.dp, if (selected) c.ink else c.hairline)
                ) {
                    Text(
                        QuotaGovernor.labelFor(kind),
                        color = if (selected) c.ink else c.muted,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Text("Select verified model (no typing errors)", style = MaterialTheme.typography.labelMedium, color = c.muted)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            modelChoices.forEach { opt ->
                val selected = modelId == opt.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, if (selected) c.ink else c.hairline, crispShape)
                        .clickable {
                            modelId = opt.id
                            showCustomModel = false
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(opt.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(opt.id, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(opt.note, style = MaterialTheme.typography.bodySmall, color = c.muted)
                    }
                    RadioButton(
                        selected = selected,
                        onClick = {
                            modelId = opt.id
                            showCustomModel = false
                        }
                    )
                }
            }
        }

        TextButton(onClick = { showCustomModel = !showCustomModel }) {
            Text(
                if (showCustomModel) "Hide custom model ID" else "Advanced: enter custom model ID",
                color = c.muted
            )
        }
        if (showCustomModel) {
            OutlinedTextField(
                value = modelId,
                onValueChange = { modelId = it },
                label = { Text("Custom model ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = crispShape
            )
        }

        HorizontalDivider(thickness = 1.dp, color = c.hairline)
        Text("Permissions & 3-layer access", style = MaterialTheme.typography.labelMedium, color = c.muted)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            PermissionMode.entries.forEach { m ->
                val selected = permMode == m
                val isTurbo = m == PermissionMode.TURBO
                OutlinedButton(
                    onClick = { permMode = m },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    shape = crispShape,
                    border = BorderStroke(1.dp, if (selected) (if (isTurbo) c.accent else c.ink) else c.hairline)
                ) {
                    Text(
                        when (m) {
                            PermissionMode.ASK_ALWAYS -> "Ask Always"
                            PermissionMode.AUTO_SAFE -> "Auto Safe"
                            PermissionMode.TURBO -> "Turbo"
                            PermissionMode.READ_ONLY -> "Read Only"
                        },
                        color = if (selected) (if (isTurbo) c.accent else c.ink) else c.muted,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (permMode == PermissionMode.TURBO) {
            Text(
                "Turbo pre-approves enabled Intents, jailed Termux commands, and Accessibility UI sequences (up to 6 passes) without per-step cards. Kill switch and hard-blocks stay enforced.",
                style = MaterialTheme.typography.bodySmall,
                color = c.accent
            )
        }
        ToggleRow("Layer 1 · Android Intents", allowIntents) { allowIntents = it }
        ToggleRow("Layer 2 · Termux Bridge", allowTermux) { allowTermux = it }
        ToggleRow("Layer 3 · Accessibility UI", allowAccessibility) { allowAccessibility = it }

        Button(
            onClick = {
                val safeName = name.trim().ifBlank { "Custom Agent" }
                val rawHandle = handle.trim().ifBlank { safeName }
                val safeHandle = rawHandle
                    .lowercase()
                    .replace(Regex("[^a-z0-9_]"), "")
                    .take(20)
                    .ifBlank { "agent" }
                if (safeHandle in RESERVED_HANDLES) {
                    handleError = "@$safeHandle is reserved for group broadcasts."
                    return@Button
                }
                val ownHandle = existing?.handle?.lowercase()
                if (safeHandle in existingHandles && safeHandle != ownHandle) {
                    handleError = "@$safeHandle is already used by another agent."
                    return@Button
                }
                onSave(
                    BotEntity(
                        id = existing?.id ?: "bot_${UUID.randomUUID().toString().take(8)}",
                        name = safeName,
                        handle = safeHandle,
                        roleTag = roleTag.trim().ifBlank { "Custom Agent" },
                        systemPrompt = systemPrompt.trim().ifBlank { "Helpful pocket agent." },
                        provider = provider,
                        modelId = modelId.trim().ifBlank { QuotaGovernor.defaultModelFor(provider) },
                        permissionMode = permMode,
                        allowIntents = allowIntents,
                        allowTermux = allowTermux,
                        allowAccessibility = allowAccessibility,
                        memorySummary = existing?.memorySummary ?: ""
                    )
                )
            },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = crispShape,
            colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.paper)
        ) {
            Text(if (existing == null) "Create agent" else "Save changes", fontWeight = FontWeight.SemiBold)
        }

        if (existing == null) {
            HorizontalDivider(thickness = 1.dp, color = c.hairline)
            Text("Import MausBot / Grok Bot JSON", style = MaterialTheme.typography.labelMedium, color = c.muted)
            OutlinedTextField(
                value = importBlob,
                onValueChange = { importBlob = it; importError = null },
                label = { Text("Paste bot JSON") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
                shape = crispShape
            )
            importError?.let { Text(it, color = c.danger, style = MaterialTheme.typography.bodySmall) }
            OutlinedButton(
                onClick = { importError = onImportJson(importBlob) },
                enabled = importBlob.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = crispShape,
                border = BorderStroke(1.dp, c.hairline)
            ) {
                Text("Import least-privilege agent", color = c.ink)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = VoleThemeTokens.colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 12.dp)
        )
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
