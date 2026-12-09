package com.aarush.vole.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aarush.vole.data.db.BotEntity
import com.aarush.vole.ui.components.QuotaSummaryText
import com.aarush.vole.ui.components.VoleBrandIcon
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens

@Composable
fun RosterScreen(
    bots: List<BotEntity>,
    openRouterUsed: Int,
    geminiUsed: Int,
    onOpenBot: (BotEntity) -> Unit,
    onNewBot: () -> Unit = {},
    onEditBot: (BotEntity) -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VoleThemeTokens.colors.paper)
            .padding(horizontal = VoleTokens.PageMargin)
    ) {
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                VoleBrandIcon(size = 34.dp)
                Text("Vole", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = VoleThemeTokens.colors.ink)
            }
            QuotaSummaryText(openRouterUsed = openRouterUsed, geminiUsed = geminiUsed)
        }

        Spacer(Modifier.height(28.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Agents", style = MaterialTheme.typography.labelMedium, color = VoleThemeTokens.colors.muted)
            TextButton(onClick = onNewBot) {
                Text("+ New agent", color = VoleThemeTokens.colors.accent, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(8.dp))

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            itemsIndexed(bots, key = { _, b -> b.id }, contentType = { _, _ -> "bot_row" }) { idx, bot ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenBot(bot) }
                        .padding(vertical = VoleTokens.RowPaddingV),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(VoleThemeTokens.colors.surfaceSubtle),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = bot.name.take(1).uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = VoleThemeTokens.colors.ink
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(bot.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = VoleThemeTokens.colors.ink)
                            Text("@${bot.handle}", style = MaterialTheme.typography.bodySmall, color = VoleThemeTokens.colors.muted)
                        }
                        Text(
                            text = "${bot.roleTag} · ${bot.modelId}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = VoleThemeTokens.colors.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (idx < bots.lastIndex) {
                    HorizontalDivider(thickness = 1.dp, color = VoleThemeTokens.colors.hairline)
                }
            }
        }
    }
}
