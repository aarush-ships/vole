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
import com.aarush.vole.ui.theme.VoleThemeTokens

/**
 * MausBot-style interactive Answer Card: lets the user tap a choice directly
 * in chat without typing, keeping follow-up turns concise and quota-friendly.
 */
@Composable
fun AnswerCard(
    question: String,
    options: List<String>,
    onSelect: (String) -> Unit
) {
    val c = VoleThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.hairline),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Decision needed", style = MaterialTheme.typography.labelSmall, color = c.muted, fontWeight = FontWeight.SemiBold)
            Text(question, style = MaterialTheme.typography.bodyLarge, color = c.ink, fontWeight = FontWeight.Medium)
            options.take(4).forEach { opt ->
                OutlinedButton(
                    onClick = { onSelect(opt) },
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, c.hairline)
                ) {
                    Text(opt, color = c.ink, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/**
 * Compact workspace artifact card for files created or updated by a bot.
 */
@Composable
fun ArtifactCard(
    fileName: String,
    summary: String,
    onOpen: () -> Unit
) {
    val c = VoleThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.hairline),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.padding(16.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(fileName, style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace, color = c.ink)
                Text(summary, style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
            TextButton(onClick = onOpen) {
                Text("Open", color = c.accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
