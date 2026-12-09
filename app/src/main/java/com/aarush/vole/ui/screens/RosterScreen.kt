package com.aarush.vole.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aarush.vole.data.db.BotEntity
import com.aarush.vole.data.db.RoomEntity
import com.aarush.vole.ui.components.QuotaSummaryText
import com.aarush.vole.ui.components.VoleBrandIcon
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens

@Composable
fun RosterScreen(
    bots: List<BotEntity>,
    groups: List<RoomEntity> = emptyList(),
    openRouterUsed: Int,
    geminiUsed: Int,
    onOpenBot: (BotEntity) -> Unit,
    onOpenGroup: (RoomEntity) -> Unit = {},
    onNewBot: () -> Unit = {},
    onNewGroup: () -> Unit = {},
    onEditBot: (BotEntity) -> Unit = {},
    onEditGroup: (RoomEntity) -> Unit = {}
) {
    val c = VoleThemeTokens.colors
    val botMap = remember(bots) { bots.associateBy { it.id } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.paper)
            .padding(horizontal = VoleTokens.PageMargin)
    ) {
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                VoleBrandIcon(size = 34.dp)
                Text(
                    "Vole",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = c.ink,
                    maxLines = 1,
                    softWrap = false
                )
            }
            QuotaSummaryText(openRouterUsed = openRouterUsed, geminiUsed = geminiUsed)
        }

        Spacer(Modifier.height(20.dp))
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item(key = "groups_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Groups", style = MaterialTheme.typography.labelMedium, color = c.muted)
                    TextButton(onClick = onNewGroup) {
                        Text("+ New group", color = c.accent, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }

            if (groups.isEmpty()) {
                item(key = "groups_empty") {
                    Text(
                        "No group chats yet. Tap + New group to combine multiple agents.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.muted,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                }
            } else {
                itemsIndexed(groups, key = { _, g -> g.id }, contentType = { _, _ -> "group_row" }) { idx, group ->
                    val memberHandles = group.memberBotIdsCsv
                        .split(",")
                        .mapNotNull { botMap[it.trim()]?.handle }
                        .joinToString(" ") { "@$it" }
                        .ifBlank { "No members" }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenGroup(group) }
                            .padding(vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .border(1.dp, c.ink, RoundedCornerShape(VoleTokens.RadiusControl)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "#",
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = c.ink
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                group.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = c.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                memberHandles,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = c.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(onClick = { onEditGroup(group) }) {
                            Text("Edit", color = c.muted, maxLines = 1, softWrap = false)
                        }
                    }
                    if (idx < groups.lastIndex) {
                        HorizontalDivider(thickness = 1.dp, color = c.hairline)
                    }
                }
            }

            item(key = "agents_divider") {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(thickness = 1.dp, color = c.hairline)
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Agents", style = MaterialTheme.typography.labelMedium, color = c.muted)
                    TextButton(onClick = onNewBot) {
                        Text("+ New agent", color = c.accent, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }

            if (bots.isEmpty()) {
                item(key = "bots_empty") {
                    Text(
                        "No agents configured yet. Tap + New agent to create or import one.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.muted,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            } else {
                itemsIndexed(bots, key = { _, b -> b.id }, contentType = { _, _ -> "bot_row" }) { idx, bot ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenBot(bot) }
                            .padding(vertical = VoleTokens.RowPaddingV),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(c.surfaceSubtle),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = bot.name.take(1).uppercase(),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = c.ink
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    bot.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = c.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Text("@${bot.handle}", style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, softWrap = false)
                            }
                            Text(
                                text = "${bot.roleTag} · ${bot.modelId}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = c.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(onClick = { onEditBot(bot) }) {
                            Text("Edit", color = c.muted, maxLines = 1, softWrap = false)
                        }
                    }
                    if (idx < bots.lastIndex) {
                        HorizontalDivider(thickness = 1.dp, color = c.hairline)
                    }
                }
            }
            item(key = "bottom_pad") { Spacer(Modifier.height(20.dp)) }
        }
    }
}
