package com.aarush.vole.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.engine.ModelOption
import com.aarush.vole.engine.QuotaGovernor
import com.aarush.vole.ui.theme.IbmPlexMonoFontFamily
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens

enum class ModelFilter(val label: String) {
    ALL("All"),
    READY("Ready (Key Set)"),
    FREE("Free")
}

data class ProviderBadgeState(
    val hasKey: Boolean,
    val verifiedLatencyMs: Long? = null,
    val statusCode: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerField(
    selectedProvider: ProviderKind,
    selectedModelId: String,
    configuredProviders: Set<ProviderKind>,
    providerStatuses: Map<ProviderKind, ProviderBadgeState> = emptyMap(),
    includeTermuxCli: Boolean = false,
    onSelect: (ProviderKind, String) -> Unit,
    onOpenVault: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val c = VoleThemeTokens.colors
    var showSheet by remember { mutableStateOf(false) }
    val crispShape = RoundedCornerShape(VoleTokens.RadiusControl)
    val selectedOpt = remember(selectedProvider, selectedModelId) {
        QuotaGovernor.modelsFor(selectedProvider).find { it.id == selectedModelId }
    }
    val badge = providerStatuses[selectedProvider] ?: ProviderBadgeState(hasKey = selectedProvider in configuredProviders)

    Surface(
        shape = crispShape,
        color = c.surface,
        border = BorderStroke(1.dp, c.hairline),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable { showSheet = true }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = QuotaGovernor.labelFor(selectedProvider),
                        style = MaterialTheme.typography.labelMedium,
                        color = c.accentAccessible,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Text(
                        text = badgeLabel(selectedProvider, badge),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = IbmPlexMonoFontFamily,
                        color = if (badge.hasKey) c.muted else c.danger,
                        maxLines = 1
                    )
                }
                Text(
                    text = selectedOpt?.label ?: selectedModelId,
                    style = MaterialTheme.typography.titleSmall,
                    color = c.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = selectedModelId,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = IbmPlexMonoFontFamily,
                    color = c.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowDown,
                contentDescription = "Choose provider and model",
                tint = c.muted
            )
        }
    }

    if (showSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSheet = false },
            containerColor = c.surface,
            contentColor = c.ink
        ) {
            UniversalModelPickerContent(
                selectedProvider = selectedProvider,
                selectedModelId = selectedModelId,
                configuredProviders = configuredProviders,
                providerStatuses = providerStatuses,
                includeTermuxCli = includeTermuxCli,
                onSelect = { p, m ->
                    showSheet = false
                    onSelect(p, m)
                },
                onOpenVault = onOpenVault?.let { open ->
                    {
                        showSheet = false
                        open()
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerChip(
    selectedProvider: ProviderKind,
    selectedModelId: String,
    subtitleSuffix: String? = null,
    configuredProviders: Set<ProviderKind>,
    providerStatuses: Map<ProviderKind, ProviderBadgeState> = emptyMap(),
    includeTermuxCli: Boolean = false,
    onSelect: (ProviderKind, String) -> Unit,
    onOpenVault: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val c = VoleThemeTokens.colors
    var showSheet by remember { mutableStateOf(false) }
    val label = if (subtitleSuffix.isNullOrBlank()) selectedModelId else "$selectedModelId · $subtitleSuffix"

    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clickable { showSheet = true }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = IbmPlexMonoFontFamily,
            color = c.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Icon(
            imageVector = Icons.Outlined.KeyboardArrowDown,
            contentDescription = "Switch model",
            tint = c.muted,
            modifier = Modifier.size(16.dp)
        )
    }

    if (showSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSheet = false },
            containerColor = c.surface,
            contentColor = c.ink
        ) {
            UniversalModelPickerContent(
                selectedProvider = selectedProvider,
                selectedModelId = selectedModelId,
                configuredProviders = configuredProviders,
                providerStatuses = providerStatuses,
                includeTermuxCli = includeTermuxCli,
                onSelect = { p, m ->
                    showSheet = false
                    onSelect(p, m)
                },
                onOpenVault = onOpenVault?.let { open ->
                    {
                        showSheet = false
                        open()
                    }
                }
            )
        }
    }
}

@Composable
fun UniversalModelPickerContent(
    selectedProvider: ProviderKind,
    selectedModelId: String,
    configuredProviders: Set<ProviderKind>,
    providerStatuses: Map<ProviderKind, ProviderBadgeState> = emptyMap(),
    includeTermuxCli: Boolean = false,
    initialFilter: ModelFilter = ModelFilter.ALL,
    onSelect: (ProviderKind, String) -> Unit,
    onOpenVault: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val c = VoleThemeTokens.colors
    val crispShape = RoundedCornerShape(VoleTokens.RadiusControl)
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(initialFilter) }
    var showCustom by remember { mutableStateOf(false) }
    var customModelId by remember { mutableStateOf(selectedModelId) }
    var customProvider by remember { mutableStateOf(selectedProvider) }

    val providers = remember(includeTermuxCli) {
        ProviderKind.entries.filter { includeTermuxCli || it != ProviderKind.TERMUX_CLI }
    }

    val grouped = remember(providers, query, filter, configuredProviders) {
        val q = query.trim().lowercase()
        providers.mapNotNull { provider ->
            val hasKey = provider == ProviderKind.TERMUX_CLI || provider in configuredProviders
            if (filter == ModelFilter.READY && !hasKey) return@mapNotNull null
            val providerName = QuotaGovernor.labelFor(provider)
            val models = QuotaGovernor.modelsFor(provider).filter { opt ->
                val matchesFree = filter != ModelFilter.FREE || isFreeModel(provider, opt)
                val matchesQuery = q.isEmpty() ||
                    providerName.lowercase().contains(q) ||
                    opt.label.lowercase().contains(q) ||
                    opt.id.lowercase().contains(q) ||
                    opt.note.lowercase().contains(q)
                matchesFree && matchesQuery
            }
            if (models.isEmpty()) null else provider to models
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(c.surface)
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Choose Provider & Model",
            style = MaterialTheme.typography.titleLarge,
            color = c.ink
        )

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search provider, model, or ID…", color = c.muted) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, tint = c.muted) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = crispShape
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ModelFilter.entries.forEach { f ->
                val picked = filter == f
                FilterChip(
                    selected = picked,
                    onClick = { filter = f },
                    label = {
                        Text(
                            text = f.label,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1
                        )
                    },
                    shape = crispShape,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = c.ink,
                        selectedLabelColor = c.paper,
                        containerColor = c.surfaceSubtle,
                        labelColor = c.ink
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = picked,
                        borderColor = c.hairline,
                        selectedBorderColor = c.ink
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (grouped.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = "No matching models. Try clearing search or filters, or use a custom model ID below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.muted,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                }
            }
            grouped.forEach { (provider, models) ->
                val badge = providerStatuses[provider]
                    ?: ProviderBadgeState(hasKey = provider == ProviderKind.TERMUX_CLI || provider in configuredProviders)
                item(key = "hdr_${provider.name}") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = QuotaGovernor.labelFor(provider),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = c.ink
                            )
                            Text(
                                text = badgeLabel(provider, badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = IbmPlexMonoFontFamily,
                                color = when {
                                    badge.verifiedLatencyMs != null -> c.accentAccessible
                                    badge.statusCode != null -> c.danger
                                    badge.hasKey -> c.muted
                                    else -> c.danger
                                }
                            )
                        }
                        if (!badge.hasKey && provider != ProviderKind.TERMUX_CLI && onOpenVault != null) {
                            TextButton(
                                onClick = onOpenVault,
                                modifier = Modifier.heightIn(min = 48.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Text("Add key", style = MaterialTheme.typography.labelMedium, color = c.accentAccessible)
                            }
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = c.hairline)
                }
                items(models, key = { "${provider.name}:${it.id}" }) { opt ->
                    val active = provider == selectedProvider && opt.id == selectedModelId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { onSelect(provider, opt.id) }
                            .padding(horizontal = 4.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = opt.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = c.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = opt.id,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = IbmPlexMonoFontFamily,
                                color = c.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = opt.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = c.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (active) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "Selected model",
                                tint = c.accentAccessible,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = c.hairline)
        TextButton(
            onClick = { showCustom = !showCustom },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
            Text(
                text = if (showCustom) "Hide custom model ID" else "Use custom model ID…",
                color = c.ink,
                style = MaterialTheme.typography.labelLarge
            )
        }
        if (showCustom) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    providers.take(4).forEach { p ->
                        val picked = customProvider == p
                        OutlinedButton(
                            onClick = { customProvider = p },
                            shape = crispShape,
                            border = BorderStroke(1.dp, if (picked) c.ink else c.hairline),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text(
                                QuotaGovernor.labelFor(p),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (picked) c.ink else c.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = customModelId,
                        onValueChange = { customModelId = it },
                        label = { Text("Custom model ID") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = crispShape
                    )
                    Button(
                        onClick = {
                            val clean = customModelId.trim()
                            if (clean.isNotEmpty()) onSelect(customProvider, clean)
                        },
                        enabled = customModelId.isNotBlank(),
                        modifier = Modifier.height(52.dp),
                        shape = crispShape,
                        colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.paper)
                    ) {
                        Text("Use")
                    }
                }
            }
        }
    }
}

private fun badgeLabel(provider: ProviderKind, badge: ProviderBadgeState): String = when {
    provider == ProviderKind.TERMUX_CLI -> "Local Bridge"
    badge.verifiedLatencyMs != null -> "Verified · ${badge.verifiedLatencyMs}ms"
    badge.statusCode != null -> badge.statusCode
    badge.hasKey -> "Key Set"
    else -> "Missing Key"
}

private fun isFreeModel(provider: ProviderKind, opt: ModelOption): Boolean =
    provider != ProviderKind.TERMUX_CLI && (
        provider == ProviderKind.GEMINI_FREE ||
            provider == ProviderKind.GROQ_FREE ||
            provider == ProviderKind.MISTRAL_FREE ||
            provider == ProviderKind.CHUTES_FREE ||
            provider == ProviderKind.COHERE_FREE ||
            provider == ProviderKind.CLOUDFLARE_FREE ||
            opt.id == "openrouter/free" ||
            opt.id.endsWith(":free")
        )
