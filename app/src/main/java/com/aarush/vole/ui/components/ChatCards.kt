package com.aarush.vole.ui.components

import androidx.compose.foundation.BorderStroke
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
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens

@Composable
fun AnswerCard(
    question: String,
    options: List<String>,
    enabled: Boolean = true,
    onSelect: (String) -> Unit
) {
    val c = VoleThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(VoleTokens.RadiusCard),
        color = c.surface,
        border = BorderStroke(1.dp, c.hairline),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Decision needed", style = MaterialTheme.typography.labelSmall, color = c.muted, fontWeight = FontWeight.SemiBold)
            Text(question, style = MaterialTheme.typography.bodyLarge, color = c.ink, fontWeight = FontWeight.Medium)
            options.take(4).forEach { opt ->
                OutlinedButton(
                    enabled = enabled,
                    onClick = { onSelect(opt) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                    shape = RoundedCornerShape(VoleTokens.RadiusControl),
                    border = BorderStroke(1.dp, c.hairline)
                ) {
                    Text(opt, color = if (enabled) c.ink else c.muted, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
fun ArtifactCard(
    title: String,
    subtitle: String,
    content: String,
    onOpen: (() -> Unit)? = null
) {
    val c = VoleThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(VoleTokens.RadiusCard),
        color = c.surface,
        border = BorderStroke(1.dp, c.hairline),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = FontFamily.Monospace,
                        color = c.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (onOpen != null) {
                    TextButton(onClick = onOpen) {
                        Text("Open", color = c.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (content.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(VoleTokens.RadiusControl),
                    color = c.surfaceSubtle,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = content,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = c.ink,
                        maxLines = 12,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }
    }
}
