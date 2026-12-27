package com.aarush.vole.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aarush.vole.data.db.ApprovalEntity
import com.aarush.vole.data.db.BotEntity
import com.aarush.vole.data.db.MessageEntity
import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.data.db.RoomEntity
import com.aarush.vole.engine.HeavyRequestPlanner
import com.aarush.vole.ui.components.AnswerCard
import com.aarush.vole.ui.components.ApprovalCard
import com.aarush.vole.ui.components.ModelPickerChip
import com.aarush.vole.ui.components.ProviderBadgeState
import com.aarush.vole.ui.theme.IbmPlexMonoFontFamily
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    bot: BotEntity,
    messages: List<MessageEntity>,
    approvals: List<ApprovalEntity>,
    thinking: Boolean = false,
    turboEnabled: Boolean = false,
    turboAvailable: Boolean = true,
    onToggleTurbo: (Boolean) -> Unit = {},
    onStopExecution: () -> Unit = {},
    hasGroqKey: Boolean = false,
    isRecording: Boolean = false,
    isTranscribing: Boolean = false,
    voiceError: String? = null,
    onDismissVoiceError: () -> Unit = {},
    onToggleWhisperMic: ((String) -> Unit) -> Unit = {},
    onCancelRecording: () -> Unit = {},
    headerTitle: String = bot.name,
    headerSubtitle: String = "${bot.modelId} · 1-heavy-request",
    configuredProviders: Set<ProviderKind> = emptySet(),
    providerStatuses: Map<ProviderKind, ProviderBadgeState> = emptyMap(),
    onChangeModel: ((ProviderKind, String) -> Unit)? = null,
    onOpenVault: (() -> Unit)? = null,
    memberHandles: List<String> = emptyList(),
    activeRoomId: String = "",
    historyRooms: List<RoomEntity> = emptyList(),
    onSelectRoom: (RoomEntity) -> Unit = {},
    onNewChat: () -> Unit = {},
    onEdit: (() -> Unit)? = null,
    initialDraft: String? = null,
    onDraftConsumed: () -> Unit = {},
    onBack: () -> Unit,
    onSend: (String) -> Unit,
    onApprove: (ApprovalEntity) -> Unit,
    onDeny: (ApprovalEntity) -> Unit
) {
    val c = VoleThemeTokens.colors
    val draftsByRoom = remember { mutableStateMapOf<String, String>() }
    val draft = draftsByRoom[activeRoomId].orEmpty()
    fun updateDraft(next: String) {
        draftsByRoom[activeRoomId] = next
    }
    fun appendSpoken(spoken: String) {
        val clean = spoken.trim()
        if (clean.isEmpty()) return
        val current = draftsByRoom[activeRoomId].orEmpty()
        draftsByRoom[activeRoomId] = if (current.isBlank()) clean else "${current.trimEnd()} $clean"
    }

    var localVoiceError by remember { mutableStateOf<String?>(null) }
    var showTurboDialog by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    val activeVoiceError = voiceError ?: localVoiceError

    val listState = rememberLazyListState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    val crispShape = RoundedCornerShape(VoleTokens.RadiusControl)

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
            appendSpoken(spoken)
        }
    }

    BackHandler(enabled = drawerState.isOpen) {
        drawerScope.launch { drawerState.close() }
    }

    LaunchedEffect(initialDraft, activeRoomId) {
        if (initialDraft != null) {
            updateDraft(initialDraft)
            onDraftConsumed()
        }
    }

    val totalRows = messages.size + approvals.size + if (thinking) 1 else 0
    LaunchedEffect(activeRoomId) {
        if (totalRows > 0) listState.scrollToItem(totalRows - 1)
    }
    LaunchedEffect(totalRows) {
        if (totalRows > 0) listState.animateScrollToItem(totalRows - 1)
    }

    if (showTurboDialog) {
        AlertDialog(
            onDismissRequest = { showTurboDialog = false },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.muted,
            title = {
                Text("Pre-Approve Turbo Mode?", fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "Turbo Mode grants a time-boxed autonomous session (up to 6 observe-act passes, revocable anytime via STOP or the Kill Switch). Read-only UI snapshots, intents, jailed Termux commands, and ordinary UI actions run without per-step cards.\n\nSend, Pay, Delete, Uninstall, UPI/banking apps, screenshots, clipboard/notifications, and hard-blocked binaries/paths still require your explicit confirmation."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showTurboDialog = false
                        onToggleTurbo(true)
                    },
                    shape = crispShape,
                    colors = ButtonDefaults.buttonColors(containerColor = c.accentAccessible, contentColor = c.paper)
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

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = c.paper,
                modifier = Modifier.width(300.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Chat History", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = c.ink)
                        TextButton(onClick = {
                            drawerScope.launch { drawerState.close() }
                            onBack()
                        }) {
                            Text("Roster", color = c.muted)
                        }
                    }

                    Button(
                        onClick = {
                            drawerScope.launch { drawerState.close() }
                            onNewChat()
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = crispShape,
                        colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.paper)
                    ) {
                        Text("+ New chat", fontWeight = FontWeight.SemiBold)
                    }

                    HorizontalDivider(thickness = 1.dp, color = c.hairline)

                    if (historyRooms.isEmpty()) {
                        Text(
                            "No saved chats yet. Start typing or tap + New chat.",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.muted
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(historyRooms, key = { it.id }) { room ->
                                val isCurrent = room.id == activeRoomId
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .border(1.dp, if (isCurrent) c.ink else c.hairline, crispShape)
                                        .clickable {
                                            drawerScope.launch { drawerState.close() }
                                            onSelectRoom(room)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = if (room.isGroup) "# ${room.title}" else room.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                        color = c.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (room.lastPreview.isNotBlank()) {
                                        Text(
                                            text = room.lastPreview,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = c.muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(c.paper)
                .imePadding()
        ) {
            // Clean 3-control bar: Left (Back), Center (Title + compact mode dot), Right (Turbo + overflow).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = c.ink)
                }
                Column(
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            headerTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = c.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (turboEnabled) c.accent else c.muted.copy(alpha = 0.45f))
                        )
                    }
                    if (onChangeModel != null) {
                        ModelPickerChip(
                            selectedProvider = bot.provider,
                            selectedModelId = bot.modelId,
                            subtitleSuffix = null,
                            configuredProviders = configuredProviders,
                            providerStatuses = providerStatuses,
                            includeTermuxCli = bot.provider == ProviderKind.TERMUX_CLI,
                            onSelect = onChangeModel,
                            onOpenVault = onOpenVault
                        )
                    } else {
                        Text(
                            headerSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (turboAvailable) {
                    IconButton(
                        modifier = Modifier.size(48.dp),
                        onClick = {
                            if (turboEnabled) onToggleTurbo(false) else showTurboDialog = true
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Bolt,
                            contentDescription = if (turboEnabled) "Disable Turbo Mode" else "Enable Turbo Mode",
                            tint = if (turboEnabled) c.accentAccessible else c.muted
                        )
                    }
                }
                Box {
                    IconButton(
                        modifier = Modifier.size(48.dp),
                        onClick = { showOverflowMenu = true }
                    ) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "More options", tint = c.ink)
                    }
                    DropdownMenu(
                        expanded = showOverflowMenu,
                        onDismissRequest = { showOverflowMenu = false },
                        containerColor = c.surface
                    ) {
                        DropdownMenuItem(
                            text = { Text("New chat", color = c.ink) },
                            onClick = {
                                showOverflowMenu = false
                                onNewChat()
                            }
                        )
                        if (onEdit != null) {
                            DropdownMenuItem(
                                text = { Text("Edit bot", color = c.ink) },
                                onClick = {
                                    showOverflowMenu = false
                                    onEdit()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Chat history", color = c.ink) },
                            onClick = {
                                showOverflowMenu = false
                                drawerScope.launch { drawerState.open() }
                            }
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = c.hairline)

            if (turboEnabled) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.surfaceSubtle)
                        .padding(start = VoleTokens.PageMargin, end = 12.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Bolt,
                            contentDescription = null,
                            tint = c.accentAccessible,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Turbo · 6-pass session (Send/Pay/UPI gated)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = c.accentAccessible,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(
                        onClick = { if (thinking) onStopExecution() else onToggleTurbo(false) },
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = if (thinking) "Stop" else "Disable",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (thinking) c.danger else c.muted
                        )
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = c.hairline)
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = VoleTokens.PageMargin),
                contentPadding = PaddingValues(vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(
                    items = messages,
                    key = { it.id },
                    contentType = {
                        when {
                            it.isUser -> "user"
                            it.senderName == "Tool Output" -> "tool_output"
                            else -> "bot"
                        }
                    }
                ) { msg ->
                    if (msg.isUser) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Surface(
                                color = c.surfaceSubtle,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.widthIn(max = 280.dp)
                            ) {
                                Text(
                                    text = msg.body,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = c.ink,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                                )
                            }
                        }
                    } else if (msg.senderName == "Tool Output") {
                        ToolTimelineChip(rawBody = msg.body)
                    } else {
                        val choices = remember(msg.id, msg.planJson) {
                            msg.planJson?.let { HeavyRequestPlanner.parsePlan(it).choices }.orEmpty()
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = msg.senderName,
                                style = MaterialTheme.typography.labelMedium,
                                color = c.muted
                            )
                            Text(
                                text = msg.body,
                                style = MaterialTheme.typography.bodyLarge,
                                color = c.ink
                            )
                            if (choices.isNotEmpty() && msg.id == messages.lastOrNull()?.id) {
                                AnswerCard(
                                    question = "Choose a quick reply",
                                    options = choices,
                                    enabled = !thinking,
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
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = if (turboEnabled) c.accentAccessible else c.muted)
                            Text(
                                if (turboEnabled) "$headerTitle is running Turbo sequence…" else "$headerTitle is thinking…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = c.muted
                            )
                        }
                    }
                }
            }

            if (activeVoiceError != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = VoleTokens.PageMargin, vertical = 4.dp)
                        .border(1.dp, c.danger, crispShape)
                        .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = activeVoiceError,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.danger,
                        modifier = Modifier.weight(1f).padding(end = 6.dp)
                    )
                    IconButton(
                        onClick = {
                            localVoiceError = null
                            onDismissVoiceError()
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "Dismiss", tint = c.danger, modifier = Modifier.size(16.dp))
                    }
                }
            }

            if (memberHandles.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = VoleTokens.PageMargin, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    (memberHandles + "all").forEach { handle ->
                        OutlinedButton(
                            onClick = {
                                val token = "@$handle "
                                if (!draft.contains(token, ignoreCase = true)) {
                                    updateDraft(if (draft.isBlank()) token else "${draft.trimEnd()} $token")
                                }
                            },
                            shape = crispShape,
                            border = BorderStroke(1.dp, c.hairline),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("@$handle", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = c.ink)
                        }
                    }
                }
            }

            Surface(
                color = c.surface,
                border = BorderStroke(1.dp, if (isRecording) c.danger else if (turboEnabled) c.accent else c.hairline),
                shape = RoundedCornerShape(VoleTokens.RadiusCard),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = VoleTokens.PageMargin, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextField(
                        value = draft,
                        onValueChange = { updateDraft(it) },
                        placeholder = {
                            Text(
                                when {
                                    isRecording -> "Listening (Groq Whisper)… tap stop"
                                    isTranscribing -> "Transcribing audio…"
                                    turboEnabled -> "Run Turbo task with $headerTitle…"
                                    else -> "Message $headerTitle…"
                                },
                                color = if (isRecording) c.danger else c.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.weight(1f),
                        maxLines = 4,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = c.surface,
                            unfocusedContainerColor = c.surface,
                            focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            focusedTextColor = c.ink,
                            unfocusedTextColor = c.ink
                        )
                    )
                    if (isRecording) {
                        IconButton(onClick = onCancelRecording) {
                            Icon(Icons.Outlined.Close, contentDescription = "Cancel recording", tint = c.muted)
                        }
                    }
                    if (isTranscribing) {
                        Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = c.accent)
                        }
                    } else {
                        IconButton(
                            enabled = !thinking,
                            onClick = {
                                localVoiceError = null
                                onDismissVoiceError()
                                if (hasGroqKey) {
                                    onToggleWhisperMic { spoken -> appendSpoken(spoken) }
                                } else {
                                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to $headerTitle")
                                    }
                                    runCatching { voiceLauncher.launch(intent) }.onFailure {
                                        localVoiceError = "No system speech recognizer found. Add a Groq key in Vault for Whisper."
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (isRecording) Icons.Outlined.Stop else Icons.Outlined.Mic,
                                contentDescription = if (isRecording) "Stop recording" else if (hasGroqKey) "Whisper voice input" else "System voice input",
                                tint = if (isRecording) c.danger else c.muted
                            )
                        }
                    }
                    IconButton(
                        enabled = !thinking && !isRecording && !isTranscribing && draft.isNotBlank(),
                        onClick = {
                            val text = draft.trim()
                            if (text.isNotEmpty()) {
                                updateDraft("")
                                onSend(text)
                            }
                        }
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.Send,
                            contentDescription = "Send",
                            tint = if (!thinking && !isRecording && !isTranscribing && draft.isNotBlank()) c.ink else c.hairline
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolTimelineChip(rawBody: String) {
    val c = VoleThemeTokens.colors
    var expanded by remember(rawBody) { mutableStateOf(false) }
    val lines = remember(rawBody) { rawBody.lines() }
    val header = lines.firstOrNull().orEmpty().ifBlank { "Tool Output" }
    val details = remember(lines) { lines.drop(1).joinToString("\n").trim() }
    val isErr = header.contains(" · err") || header.contains("(failed)", ignoreCase = true)
    val crispShape = RoundedCornerShape(VoleTokens.RadiusControl)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, if (isErr) c.danger else c.hairline, crispShape)
            .clickable { expanded = !expanded }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (isErr) c.danger else c.accentAccessible)
                )
                Text(
                    text = header,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = IbmPlexMonoFontFamily,
                    color = if (isErr) c.danger else c.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = if (expanded) "Collapse output" else "Expand output",
                tint = c.muted,
                modifier = Modifier.size(18.dp)
            )
        }
        if (expanded && details.isNotBlank()) {
            HorizontalDivider(thickness = 1.dp, color = c.hairline)
            Text(
                text = details,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = IbmPlexMonoFontFamily,
                color = c.muted,
                maxLines = 24,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
