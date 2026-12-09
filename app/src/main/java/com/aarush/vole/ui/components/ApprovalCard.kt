package com.aarush.vole.ui.components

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
import com.aarush.vole.data.db.ApprovalEntity
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens

@Composable
fun ApprovalCard(
    approval: ApprovalEntity,
    onAllow: () -> Unit,
    onDeny: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = VoleThemeTokens.colors.surface,
        border = BorderStroke(1.dp, VoleThemeTokens.colors.hairline),
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
    ) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().height(3.dp).background(VoleThemeTokens.colors.accent))
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Approval required", style = MaterialTheme.typography.labelMedium, color = VoleThemeTokens.colors.accent, fontWeight = FontWeight.SemiBold)
                    Text("${approval.layer} · ${approval.toolName}", style = MaterialTheme.typography.labelSmall, color = VoleThemeTokens.colors.muted, fontFamily = FontFamily.Monospace)
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = VoleThemeTokens.colors.surfaceSubtle,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = approval.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = VoleThemeTokens.colors.ink,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(14.dp)
                    )
                }
                Text(approval.riskReason, style = MaterialTheme.typography.bodySmall, color = VoleThemeTokens.colors.muted)
                Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        onClick = onDeny,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, VoleThemeTokens.colors.hairline)
                    ) {
                        Text("Deny", color = VoleThemeTokens.colors.ink, fontWeight = FontWeight.Medium)
                    }
                    Button(
                        onClick = onAllow,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = VoleThemeTokens.colors.ink, contentColor = VoleThemeTokens.colors.paper)
                    ) {
                        Text("Allow once", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
