package com.aarush.vole.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aarush.vole.data.db.BotEntity
import com.aarush.vole.data.db.RoutineEntity
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlCenterScreen(
    termuxConnected: Boolean,
    termuxPinging: Boolean = false,
    termuxStatusDetail: String? = null,
    accessibilityActive: Boolean,
    dozeWhitelisted: Boolean = false,
    fgsActive: Boolean = false,
    turboModeEnabled: Boolean = false,
    killSwitchActive: Boolean,
    routines: List<RoutineEntity> = emptyList(),
    bots: List<BotEntity> = emptyList(),
    onToggleTurboMode: (Boolean) -> Unit = {},
    onToggleRoutine: (RoutineEntity, Boolean) -> Unit = { _, _ -> },
    onAddRoutine: (RoutineEntity) -> Unit = {},
    onDeleteRoutine: (RoutineEntity) -> Unit = {},
    onToggleKillSwitch: () -> Unit,
    onPingTermux: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenBatterySettings: () -> Unit = {}
) {
    val c = VoleThemeTokens.colors
    val crispShape = RoundedCornerShape(VoleTokens.RadiusControl)
    val botMap = remember(bots) { bots.associateBy { it.id } }

    var showTurboDialog by remember { mutableStateOf(false) }
    var showAddRoutine by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newPrompt by remember { mutableStateOf("") }
    var newHours by remember { mutableStateOf("24") }
    var selectedBotId by remember { mutableStateOf("") }
    var routineError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(bots) {
        if (bots.isNotEmpty() && (selectedBotId.isBlank() || bots.none { it.id == selectedBotId })) {
            selectedBotId = bots.first().id
        }
    }

    if (showTurboDialog) {
        AlertDialog(
            onDismissRequest = { showTurboDialog = false },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.muted,
            title = { Text("Pre-Approve Global Turbo Mode?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Grants a time-boxed Turbo session (up to 6 observe-act passes, revocable anytime via STOP or the Kill Switch) across non-Read-Only agents. Read-only UI snapshots, intents, jailed Termux commands, and ordinary UI actions run without per-step cards.\n\nSend, Pay, Delete, Uninstall, UPI/banking apps, screenshots, clipboard/notifications, background routines, and hard-blocked binaries/paths still require approval or stay blocked."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showTurboDialog = false
                        onToggleTurboMode(true)
                    },
                    shape = crispShape,
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.paper)
                ) {
                    Text("Pre-Approve & Enable", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showTurboDialog = false }) {
                    Text("Cancel", color = c.muted)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.paper)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = VoleTokens.PageMargin)
        ) {
            Spacer(Modifier.height(20.dp))
            Text("Phone Control", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = c.ink)
            Spacer(Modifier.height(4.dp))
            Text("Three local layers · zero root required", style = MaterialTheme.typography.bodyMedium, color = c.muted)
            Spacer(Modifier.height(20.dp))

            // OxygenOS 16 Health Card: single compact status row with 1-tap deep links.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, c.hairline, crispShape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "OxygenOS 16 Health",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.muted
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HealthDotLabel("A11y", accessibilityActive)
                    HealthDotLabel("Doze", dozeWhitelisted)
                    HealthDotLabel("FGS", fgsActive)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenAccessibilitySettings,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = crispShape,
                        border = BorderStroke(1.dp, c.hairline),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text("Accessibility", style = MaterialTheme.typography.labelMedium, color = c.ink, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onOpenBatterySettings,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = crispShape,
                        border = BorderStroke(1.dp, c.hairline),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text("Battery", style = MaterialTheme.typography.labelMedium, color = c.ink, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            ControlRow(
                title = "Android Intents",
                status = "Ready",
                detail = "Apps, DND & Settings panels, WhatsApp/SMS/Email drafts, alarms, calendar, scoped files."
            )
            HorizontalDivider(thickness = 1.dp, color = c.hairline)

            ControlRow(
                title = "Termux Bridge",
                status = when {
                    termuxPinging -> "Checking…"
                    termuxConnected -> "Paired · 127.0.0.1"
                    else -> "Offline"
                },
                detail = termuxStatusDetail ?: "Jailed Linux shell, /v1/batch runner, and Termux:API sensors.",
                actionLabel = if (termuxPinging) "Pinging…" else "Ping",
                actionEnabled = !termuxPinging,
                onAction = onPingTermux
            )
            HorizontalDivider(thickness = 1.dp, color = c.hairline)

            ControlRow(
                title = "Accessibility UI",
                status = if (accessibilityActive) "Armed" else "Off",
                detail = "Multi-window pruned UI tree (≤120 nodes), IME-aware tap, 3-tier text injection, and stall guard.",
                actionLabel = "Configure",
                onAction = onOpenAccessibilitySettings
            )
            HorizontalDivider(thickness = 1.dp, color = c.hairline)

            ControlRow(
                title = "Turbo Mode",
                status = if (turboModeEnabled) "Armed · Time-Boxed" else "Off",
                detail = "Time-boxed session (up to 6 passes): snapshots, intents, jailed Termux, and ordinary UI actions run directly. Send/Pay/Delete/UPI stay gated.",
                actionLabel = if (turboModeEnabled) "Disable" else "Pre-Approve",
                onAction = {
                    if (turboModeEnabled) onToggleTurboMode(false) else showTurboDialog = true
                }
            )

            HorizontalDivider(thickness = 1.dp, color = c.hairline)
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Proactive Routines", style = MaterialTheme.typography.labelMedium, color = c.muted)
                TextButton(onClick = { showAddRoutine = !showAddRoutine; routineError = null }) {
                    Text(if (showAddRoutine) "Close" else "+ Add routine", color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            }

            if (showAddRoutine) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, c.hairline, crispShape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it; routineError = null },
                        label = { Text("Routine title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = crispShape
                    )
                    OutlinedTextField(
                        value = newPrompt,
                        onValueChange = { newPrompt = it; routineError = null },
                        label = { Text("Prompt to run") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                        shape = crispShape
                    )
                    OutlinedTextField(
                        value = newHours,
                        onValueChange = { newHours = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Interval (1–168 hours)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = crispShape
                    )
                    if (bots.isNotEmpty()) {
                        Text("Assign agent", style = MaterialTheme.typography.labelSmall, color = c.muted)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            bots.forEach { b ->
                                val picked = selectedBotId == b.id
                                OutlinedButton(
                                    onClick = { selectedBotId = b.id },
                                    shape = crispShape,
                                    border = BorderStroke(1.dp, if (picked) c.ink else c.hairline)
                                ) {
                                    Text(b.name, color = if (picked) c.ink else c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    routineError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = c.danger)
                    }
                    Button(
                        onClick = {
                            if (newTitle.isBlank() || newPrompt.isBlank()) {
                                routineError = "Enter both a routine title and a prompt."
                                return@Button
                            }
                            val targetBotId = selectedBotId.ifBlank { bots.firstOrNull()?.id ?: "bot_shell" }
                            onAddRoutine(
                                RoutineEntity(
                                    id = "rt_${UUID.randomUUID().toString().take(8)}",
                                    botId = targetBotId,
                                    title = newTitle.trim(),
                                    prompt = newPrompt.trim(),
                                    intervalHours = (newHours.toLongOrNull() ?: 24L).coerceIn(1L, 168L),
                                    enabled = true
                                )
                            )
                            newTitle = ""
                            newPrompt = ""
                            newHours = "24"
                            routineError = null
                            showAddRoutine = false
                        },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = crispShape,
                        colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.paper)
                    ) {
                        Text("Save routine", fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            if (routines.isEmpty()) {
                Text(
                    "No proactive routines yet. Tap + Add routine to schedule background checks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.muted,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                routines.forEach { rt ->
                    val assignedName = botMap[rt.botId]?.name ?: rt.botId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                rt.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = c.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "Every ${rt.intervalHours}h · $assignedName · ${rt.prompt}",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.muted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(checked = rt.enabled, onCheckedChange = { onToggleRoutine(rt, it) })
                        IconButton(onClick = { onDeleteRoutine(rt) }) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete routine", tint = c.muted)
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = c.hairline)
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        // Pinned Emergency Kill Switch — always 1-tap reachable regardless of scroll position.
        Surface(
            color = c.surface,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(width = 1.dp, color = c.hairline)
                    .padding(horizontal = VoleTokens.PageMargin, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = onToggleKillSwitch,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = crispShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (killSwitchActive) c.ink else c.danger,
                        contentColor = c.paper // #11100F on #F25C54 (>=5.5:1) in dark, #FAF8F5 on #B3261E (>=6.3:1) in light
                    )
                ) {
                    Text(
                        text = if (killSwitchActive) "Resume all bots" else "Stop all bots",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = "Aborts UI actions immediately and sends POST /v1/kill to Termux.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.muted
                )
            }
        }
    }
}

@Composable
private fun HealthDotLabel(label: String, ok: Boolean) {
    val c = VoleThemeTokens.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(if (ok) c.accentAccessible else c.hairline, shape = RoundedCornerShape(4.dp))
        )
        Text(
            text = "$label: ${if (ok) "OK" else "Off"}",
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            color = if (ok) c.ink else c.muted
        )
    }
}

@Composable
private fun ControlRow(
    title: String,
    status: String,
    detail: String,
    actionLabel: String? = null,
    actionEnabled: Boolean = true,
    onAction: (() -> Unit)? = null
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = VoleThemeTokens.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
            Text(status, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, color = VoleThemeTokens.colors.muted, maxLines = 1)
        }
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = VoleThemeTokens.colors.muted)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = onAction,
                enabled = actionEnabled,
                shape = RoundedCornerShape(VoleTokens.RadiusControl),
                border = BorderStroke(1.dp, VoleThemeTokens.colors.hairline)
            ) {
                Text(actionLabel, color = VoleThemeTokens.colors.ink)
            }
        }
    }
}
