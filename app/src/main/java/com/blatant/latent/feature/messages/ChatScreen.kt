package com.blatant.latent.feature.messages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.ui.Routes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One conversation: bubbles for the messages, a composer at the bottom, and a
 * light 3s poll so a reply lands without a manual refresh. Opening it (and a
 * new incoming message) calls `conversation_seen` to clear the unread badge.
 */
@Composable
fun ChatScreen(conversationId: String, nav: NavHostController) {
    val snap by MessagesRepository.state.collectAsStateWithLifecycle()
    val signedIn = rememberSignedIn()
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val myId = MessagesRepository.currentUserId()

    val conv = snap.conversations.firstOrNull { it.id == conversationId }
    var groupInfo by remember(conversationId) { mutableStateOf<GroupInfo?>(null) }
    val isGroup = conv?.isGroup == true

    var messages by remember(conversationId) { mutableStateOf<List<ChatMessage>?>(null) }
    var failed by remember(conversationId) { mutableStateOf(false) }
    var attempt by remember(conversationId) { mutableIntStateOf(0) }
    var draft by rememberSaveable(conversationId) { mutableStateOf("") }
    var sending by remember(conversationId) { mutableStateOf(false) }
    var note by remember(conversationId) { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    // Group metadata is a separate call; DMs return null and never need it.
    LaunchedEffect(conversationId, isGroup) {
        if (isGroup) {
            MessagesRepository.groupInfo(conversationId).onSuccess { info ->
                if (info != null) groupInfo = info
            }
        }
    }

    LaunchedEffect(conversationId, signedIn, attempt) {
        if (signedIn != true) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            MessagesRepository.refresh()
            var firstLoad = true
            var lastSeenIncoming: String? = null
            while (true) {
                val result = MessagesRepository.messages(conversationId)
                result.onSuccess { list ->
                    messages = list
                    failed = false
                    val newestIncoming = list.lastOrNull {
                        it.senderId.isNotBlank() && it.senderId != myId
                    }?.id
                    if (firstLoad || (newestIncoming != null && newestIncoming != lastSeenIncoming)) {
                        MessagesRepository.markSeen(
                            conversationId,
                            seenMessageId = list.lastOrNull()?.id ?: newestIncoming,
                        )
                        lastSeenIncoming = newestIncoming
                    }
                    firstLoad = false
                }.onFailure {
                    if (messages == null) failed = true
                }
                delay(3_000)
            }
        }
    }

    // Keep the newest bubble in view as messages arrive.
    LaunchedEffect(messages?.size) {
        val count = messages?.size ?: 0
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    val title = conv?.title?.takeIf { it.isNotBlank() }
        ?: groupInfo?.title?.takeIf { it.isNotBlank() }
        ?: "Chat"
    val memberCount = conv?.memberCount ?: groupInfo?.memberCount
    val subtitle = when {
        isGroup -> when {
            memberCount == 1 -> "1 member"
            memberCount != null -> "$memberCount members"
            else -> "Group chat"
        }
        !conv?.handle.isNullOrBlank() -> "@${conv.handle}"
        else -> ""
    }

    fun send() {
        val text = draft.trim()
        if (text.isEmpty() || sending) return
        sending = true
        note = null
        scope.launch {
            MessagesRepository.send(conversationId, text)
                .onSuccess { created ->
                    draft = ""
                    if (created != null) {
                        val current = messages.orEmpty()
                        if (current.none { it.id == created.id }) {
                            messages = (current + created)
                                .sortedBy { chatSortKey(it.createdAt) }
                        }
                    }
                    MessagesRepository.messages(conversationId).onSuccess { messages = it }
                }
                .onFailure { e -> note = friendlyMessageError(e) }
            sending = false
        }
    }

    Box(Modifier.fillMaxSize().background(LatentColors.Ink).imePadding()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // Header: back circle, title, live subtitle ("N members" or @handle).
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(LatentColors.Control)
                        .border(1.dp, LatentColors.Border, CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "Back") {
                            if (nav.previousBackStackEntry != null) nav.popBackStack()
                            else nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        "Back",
                        Modifier.size(20.dp),
                        tint = LatentColors.Paper,
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = LatentTypography.serif.copy(fontSize = 24.sp, lineHeight = 28.sp),
                        color = LatentColors.Paper,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotBlank()) {
                        Text(
                            subtitle,
                            style = LatentTypography.sans.copy(fontSize = 12.sp, lineHeight = 16.sp),
                            color = LatentColors.Text3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (!Supabase.enabled || signedIn == false) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    MessagesQuiet(
                        if (Supabase.enabled) "Sign in to see your messages and reply."
                        else "This build has no backend key, so there are no messages to show.",
                        action = if (Supabase.enabled) "Sign in" else null,
                    ) { AuthPrompt.show() }
                }
                return@Column
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                val list = messages
                when {
                    list == null -> {
                        if (failed) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp)) {
                                Text(
                                    "Couldn't load messages.",
                                    style = LatentTypography.sans,
                                    color = LatentColors.Text2,
                                )
                                Spacer(Modifier.height(12.dp))
                                MessagesPill("Retry", primary = false, enabled = true) {
                                    failed = false
                                    attempt++
                                }
                            }
                        } else {
                            Text(
                                "Loading…",
                                Modifier.padding(24.dp),
                                style = LatentTypography.mono,
                                color = LatentColors.Text3,
                            )
                        }
                    }
                    list.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                "No messages yet. Say hi.",
                                style = LatentTypography.sans,
                                color = LatentColors.Text2,
                            )
                        }
                    }
                    else -> {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            state = listState,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(list, key = { it.id }) { msg ->
                                MessageBubble(
                                    msg = msg,
                                    mine = msg.senderId.isNotBlank() && msg.senderId == myId,
                                    isGroup = isGroup,
                                )
                            }
                        }
                    }
                }
            }

            note?.let { message ->
                Text(
                    message,
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    style = LatentTypography.sans.copy(fontSize = 12.sp),
                    color = LatentColors.Recording,
                )
            }

            // Composer: pill field + butter send circle, sits above the keyboard.
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it; note = null },
                    placeholder = { Text("Message...", color = LatentColors.Text2) },
                    modifier = Modifier.weight(1f),
                    maxLines = 5,
                    shape = RoundedCornerShape(22.dp),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Send,
                    ),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = LatentColors.Accent,
                        unfocusedBorderColor = LatentColors.Border,
                        focusedContainerColor = LatentColors.Control,
                        unfocusedContainerColor = LatentColors.Control,
                        cursorColor = LatentColors.Accent,
                        focusedTextColor = LatentColors.Paper,
                        unfocusedTextColor = LatentColors.Paper,
                    ),
                )
                Spacer(Modifier.width(8.dp))
                val canSend = draft.trim().isNotEmpty() && !sending
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(if (canSend) LatentColors.Accent else LatentColors.Control)
                        .border(
                            1.dp,
                            if (canSend) LatentColors.Accent else LatentColors.Border,
                            CircleShape,
                        )
                        .clickable(
                            enabled = canSend,
                            role = Role.Button,
                            onClickLabel = "Send",
                            onClick = { send() },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (sending) {
                        CircularProgressIndicator(
                            Modifier.size(18.dp),
                            color = LatentColors.Text2,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            Icons.AutoMirrored.Rounded.Send,
                            "Send",
                            Modifier.size(19.dp),
                            tint = if (canSend) LatentColors.OnAccent else LatentColors.Text3,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(msg: ChatMessage, mine: Boolean, isGroup: Boolean) {
    val shape = if (mine) {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
    }
    val bg = if (mine) LatentColors.Accent else LatentColors.Surface
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        if (isGroup && !mine) {
            Text(
                msg.senderName?.takeIf { it.isNotBlank() }
                    ?: msg.senderUsername?.takeIf { it.isNotBlank() }
                    ?: "Member",
                Modifier.padding(start = 6.dp, bottom = 3.dp),
                style = LatentTypography.mono.copy(fontSize = 10.sp),
                color = LatentColors.Text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .widthIn(max = 300.dp)
                .clip(shape)
                .background(bg)
                .then(
                    if (!mine) Modifier.border(1.dp, LatentColors.Border, shape) else Modifier
                )
                .padding(horizontal = 14.dp, vertical = 9.dp),
        ) {
            Text(
                messageText(msg),
                style = LatentTypography.sans.copy(fontSize = 15.sp),
                color = if (mine) LatentColors.OnAccent else LatentColors.Paper,
                fontStyle = if (msg.removed) FontStyle.Italic else FontStyle.Normal,
            )
        }
        if (msg.reactions.isNotEmpty()) {
            Row(
                Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                msg.reactions.forEach { reaction ->
                    Text(
                        if (reaction.count > 1) "${reaction.emoji} ${reaction.count}" else reaction.emoji,
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(LatentColors.Control)
                            .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        style = LatentTypography.sans.copy(fontSize = 12.sp),
                        color = LatentColors.Paper,
                    )
                }
            }
        }
        val stamp = chatTime(msg.createdAt)
        if (stamp.isNotBlank()) {
            Text(
                if (msg.editedAt != null && !msg.removed) "$stamp · edited" else stamp,
                Modifier.padding(top = 3.dp, start = 4.dp, end = 4.dp),
                style = LatentTypography.mono.copy(fontSize = 9.sp),
                color = LatentColors.Text3,
                maxLines = 1,
            )
        }
    }
}

private fun chatSortKey(iso: String?): Long {
    if (iso.isNullOrBlank()) return Long.MAX_VALUE
    return runCatching {
        java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli()
    }.getOrDefault(Long.MAX_VALUE)
}
