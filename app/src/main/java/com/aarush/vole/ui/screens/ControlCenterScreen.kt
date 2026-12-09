package com.aarush.vole.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens

@Composable
fun ControlCenterScreen(
    termuxConnected: Boolean,
    accessibilityActive: Boolean,
    killSwitchActive: Boolean,
    onToggleKillSwitch: () -> Unit,
    onPingTermux: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VoleThemeTokens.colors.paper)
            .padding(horizontal = VoleTokens.PageMargin)
    ) {
        Spacer(Modifier.height(20.dp))
        Text("Phone Control", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = VoleThemeTokens.colors.ink)
        Spacer(Modifier.height(4.dp))
        Text("Three local layers · zero root required", style = MaterialTheme.typography.bodyMedium, color = VoleThemeTokens.colors.muted)
        Spacer(Modifier.height(28.dp))

        ControlRow(
            title = "Android Intents",
            status = "Ready",
            detail = "Apps, WhatsApp/SMS/Email drafts, alarms, calendar, scoped files."
        )
        HorizontalDivider(thickness = 1.dp, color = VoleThemeTokens.colors.hairline)

        ControlRow(
            title = "Termux Bridge",
            status = if (termuxConnected) "Paired · 127.0.0.1" else "Offline",
            detail = "Jailed Linux shell, /v1/batch runner, and Termux:API sensors.",
            actionLabel = "Ping",
            onAction = onPingTermux
        )
        HorizontalDivider(thickness = 1.dp, color = VoleThemeTokens.colors.hairline)

        ControlRow(
            title = "Accessibility UI",
            status = if (accessibilityActive) "Armed" else "Off",
            detail = "Token-pruned screen snapshot (≤60 nodes) with sensitive-label guard.",
            actionLabel = "Configure",
            onAction = onOpenAccessibilitySettings
        )

        Spacer(Modifier.weight(1f))
        Button(
            onClick = onToggleKillSwitch,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (killSwitchActive) VoleThemeTokens.colors.ink else VoleThemeTokens.colors.accent,
                contentColor = VoleThemeTokens.colors.surface
            )
        ) {
            Text(
                text = if (killSwitchActive) "Resume all bots" else "Stop all bots",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Aborts UI actions immediately and sends POST /v1/kill to Termux.",
            style = MaterialTheme.typography.bodySmall,
            color = VoleThemeTokens.colors.muted
        )
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun ControlRow(
    title: String,
    status: String,
    detail: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = VoleTokens.RowPaddingV), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = VoleThemeTokens.colors.ink)
            Text(status, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, color = VoleThemeTokens.colors.muted)
        }
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = VoleThemeTokens.colors.muted)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = onAction,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, VoleThemeTokens.colors.hairline)
            ) {
                Text(actionLabel, color = VoleThemeTokens.colors.ink)
            }
        }
    }
}
