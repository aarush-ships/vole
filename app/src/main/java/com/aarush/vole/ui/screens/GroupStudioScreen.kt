package com.aarush.vole.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aarush.vole.data.db.BotEntity
import com.aarush.vole.data.db.RoomEntity
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GroupStudioScreen(
    existing: RoomEntity? = null,
    allBots: List<BotEntity>,
    onBack: () -> Unit,
    onSave: (RoomEntity) -> Unit
) {
    val c = VoleThemeTokens.colors
    val crispShape = RoundedCornerShape(VoleTokens.RadiusControl)
    val validBotIds = remember(allBots) { allBots.map { it.id }.toSet() }
    val initialIds = remember(existing?.id, validBotIds) {
        val parsed = existing?.memberBotIdsCsv
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() && it in validBotIds }
            ?.toSet()
            .orEmpty()
        if (parsed.isNotEmpty()) parsed else allBots.take(3).map { it.id }.toSet()
    }

    var title by remember(existing?.id) { mutableStateOf(existing?.title ?: "") }
    var selectedIds by remember(existing?.id, initialIds) { mutableStateOf(initialIds) }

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
                text = if (existing == null) "New group chat" else "Edit ${existing.title}",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = c.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            TextButton(onClick = onBack) { Text("Close", color = c.muted) }
        }

        if (existing == null && allBots.isNotEmpty()) {
            Text("Quick presets", style = MaterialTheme.typography.labelMedium, color = c.muted)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                listOf(
                    "Core Squad" to allBots.take(3).map { it.id }.toSet(),
                    "Dev & Research" to allBots.filter { it.handle == "burrow" || it.handle == "scout" }.map { it.id }.toSet(),
                    "Phone Ops" to allBots.filter { it.allowIntents || it.allowAccessibility }.map { it.id }.toSet()
                ).forEach { (presetName, presetIds) ->
                    OutlinedButton(
                        onClick = {
                            title = presetName
                            if (presetIds.isNotEmpty()) selectedIds = presetIds
                        },
                        shape = crispShape,
                        border = BorderStroke(1.dp, c.hairline)
                    ) {
                        Text(presetName, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text("Group name") },
            placeholder = { Text("e.g. Core Squad") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = crispShape
        )

        HorizontalDivider(thickness = 1.dp, color = c.hairline)
        Text(
            "Select agents (${selectedIds.size} selected)",
            style = MaterialTheme.typography.labelMedium,
            color = c.muted
        )
        Text(
            "Use @handle to address a specific agent or @all to let every member respond in sequence.",
            style = MaterialTheme.typography.bodySmall,
            color = c.muted
        )

        if (allBots.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, c.hairline, crispShape)
                    .padding(16.dp)
            ) {
                Text(
                    "No agents available yet. Create an agent first from Roster before building a group.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.muted
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                allBots.forEach { bot ->
                    val isSelected = bot.id in selectedIds
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, if (isSelected) c.ink else c.hairline, crispShape)
                            .toggleable(
                                value = isSelected,
                                role = Role.Checkbox,
                                onValueChange = { checked ->
                                    selectedIds = if (checked) selectedIds + bot.id else selectedIds - bot.id
                                }
                            )
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                "${bot.name}  @${bot.handle}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = c.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${bot.roleTag} · ${bot.modelId}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = c.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Checkbox(
                            checked = isSelected,
                            onCheckedChange = null
                        )
                    }
                }
            }
        }

        Button(
            onClick = {
                val orderedMembers = allBots.filter { it.id in selectedIds }.map { it.id }
                if (orderedMembers.isEmpty()) return@Button
                val finalTitle = title.trim().ifBlank { "Agent Group" }
                onSave(
                    RoomEntity(
                        id = existing?.id ?: "grp_${UUID.randomUUID().toString().take(8)}",
                        title = finalTitle,
                        isGroup = true,
                        memberBotIdsCsv = orderedMembers.joinToString(","),
                        lastPreview = existing?.lastPreview ?: "Group ready · use @handle or @all",
                        lastMessageAt = System.currentTimeMillis()
                    )
                )
            },
            enabled = selectedIds.isNotEmpty() && allBots.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = crispShape,
            colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.paper)
        ) {
            Text(if (existing == null) "Create group" else "Save group", fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(16.dp))
    }
}
