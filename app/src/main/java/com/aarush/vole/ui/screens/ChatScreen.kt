package com.aarush.vole.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aarush.vole.data.db.ApprovalEntity
import com.aarush.vole.data.db.BotEntity
import com.aarush.vole.data.db.MessageEntity
import androidx.compose.ui.text.font.FontFamily
import com.aarush.vole.engine.HeavyRequestPlanner
import com.aarush.vole.ui.components.AnswerCard
import com.aarush.vole.ui.components.ApprovalCard
import com.aarush.vole.ui.components.ArtifactCard
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens

@Composable
fun ChatScreen(
    bot: BotEntity,
    messages: List<MessageEntity>,
    approvals: List<ApprovalEntity>,
    thinking: Boolean = false,
    initialDraft: String? = null,
    onDraftConsumed: () -> Unit = {},
    onBack: () -> Unit,
    onSend: (String) -> Unit,
    onApprove: (ApprovalEntity) -> Unit,
    onDeny: (ApprovalEntity) -> Unit
) {
    var draft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    // Text shared from another app lands in the composer, ready to edit and send.
    LaunchedEffect(initialDraft) {
        if (initialDraft != null) {
            draft = initialDraft
            onDraftConsumed()
        }
    }

    // Keep the newest message, approval or "thinking" row in view.
    val totalRows = messages.size + approvals.size + if (thinking) 1 else 0
    LaunchedEffect(totalRows) {
        if (totalRows > 0) listState.animateScrollToItem(totalRows - 1)
    }

    Column(modifier = Modifier.fillMaxSize().background(VoleThemeTokens.colors.paper)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = VoleThemeTokens.colors.ink)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(bot.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = VoleThemeTokens.colors.ink)
                Text("${bot.modelId} · 1-heavy-request", style = MaterialTheme.typography.bodySmall, color = VoleThemeTokens.colors.muted)
            }
        }
        HorizontalDivider(thickness = 1.dp, color = VoleThemeTokens.colors.hairline)

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = VoleTokens.PageMargin),
            contentPadding = PaddingValues(vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            items(messages, key = { it.id }, contentType = { if (it.isUser) "user" else "bot" }) { msg ->
                if (msg.isUser) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = VoleThemeTokens.colors.surfaceSubtle,
                            modifier = Modifier.widthIn(max = 280.dp)
                        ) {
                            Text(
                                text = msg.body,
                                style = MaterialTheme.typography.bodyLarge,
                                color = VoleThemeTokens.colors.ink,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        }
                    }
                } else if (msg.senderName == "Tool Output") {
                    var expanded by remember(msg.id) { mutableStateOf(false) }
                    val lines = msg.body.lines()
                    val header = lines.firstOrNull().orEmpty().ifBlank { "Tool Output" }
                    val detail = lines.drop(1).joinToString("\n").trim()
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ArtifactCard(
                            fileName = header,
                            summary = if (expanded) "Tap to collapse output" else detail.lineSequence().firstOrNull().orEmpty().take(90).ifBlank { "Completed" },
                            onOpen = { expanded = !expanded }
                        )
                        if (expanded && detail.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = VoleThemeTokens.colors.surfaceSubtle,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                            ) {
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = VoleThemeTokens.colors.ink,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }
                    }
                } else {
                    // Bot prose rests directly on the warm paper canvas — zero box clutter.
                    val choices = remember(msg.id, msg.planJson) {
                        msg.planJson?.let { HeavyRequestPlanner.parsePlan(it).choices }.orEmpty()
                    }
                    val isLatestMsg = messages.lastOrNull()?.id == msg.id
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(msg.senderName, style = MaterialTheme.typography.labelSmall, color = VoleThemeTokens.colors.muted, fontWeight = FontWeight.SemiBold)
                        Text(msg.body, style = MaterialTheme.typography.bodyLarge, color = VoleThemeTokens.colors.ink)
                        if (isLatestMsg && choices.isNotEmpty() && !thinking) {
                            AnswerCard(
                                question = "Choose a quick reply",
                                options = choices,
                                onSelect = onSend
                            )
                        }
                    }
                }
            }
            items(approvals, key = { it.id }, contentType = { "approval" }) { item ->
                ApprovalCard(item, onAllow = { onApprove(item) }, onDeny = { onDeny(item) })
            }
            if (thinking) {
                item(key = "thinking", contentType = "thinking") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = VoleThemeTokens.colors.muted)
                        Text("${bot.name} is thinking…", style = MaterialTheme.typography.bodyMedium, color = VoleThemeTokens.colors.muted)
                    }
                }
            }
        }

        Surface(
            color = VoleThemeTokens.colors.surface,
            border = BorderStroke(1.dp, VoleThemeTokens.colors.hairline),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = VoleTokens.PageMargin, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Message ${bot.name}…", color = VoleThemeTokens.colors.muted) },
                    modifier = Modifier.weight(1f),
                    maxLines = 4,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = VoleThemeTokens.colors.surface,
                        unfocusedContainerColor = VoleThemeTokens.colors.surface,
                        focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        focusedTextColor = VoleThemeTokens.colors.ink,
                        unfocusedTextColor = VoleThemeTokens.colors.ink
                    )
                )
                IconButton(
                    enabled = !thinking,
                    onClick = {
                        val text = draft.trim()
                        if (text.isNotEmpty()) {
                            draft = ""
                            onSend(text)
                        }
                    }
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send", tint = VoleThemeTokens.colors.ink)
                }
            }
        }
    }
}
