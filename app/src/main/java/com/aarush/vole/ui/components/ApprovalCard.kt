package com.aarush.vole.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
    val c = VoleThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(VoleTokens.RadiusCard),
        color = c.surface,
        border = BorderStroke(1.dp, c.hairline),
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
    ) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().height(3.dp).background(c.accent))
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Approval required",
                        style = MaterialTheme.typography.labelMedium,
                        color = c.accent,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        "${approval.layer} · ${approval.toolName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.muted,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(VoleTokens.RadiusControl),
                    color = c.surfaceSubtle,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = approval.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.ink,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(14.dp)
                    )
                }
                Text(approval.riskReason, style = MaterialTheme.typography.bodySmall, color = c.muted)
                Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        onClick = onDeny,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(VoleTokens.RadiusControl),
                        border = BorderStroke(1.dp, c.hairline)
                    ) {
                        Text("Deny", color = c.ink, fontWeight = FontWeight.Medium)
                    }
                    Button(
                        onClick = onAllow,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(VoleTokens.RadiusControl),
                        colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.paper)
                    ) {
                        Text("Allow once", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
