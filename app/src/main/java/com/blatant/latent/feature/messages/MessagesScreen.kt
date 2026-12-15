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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.ui.Routes
import kotlinx.coroutines.delay

/**
 * Messages: every direct and group conversation on the shared backend, newest
 * first. Unread counts come straight from `list_conversations`; opening a row
 * marks it seen from the chat screen.
 */
@Composable
fun MessagesScreen(nav: NavHostController) {
    val snap by MessagesRepository.state.collectAsStateWithLifecycle()
    val signedIn = rememberSignedIn()
    var query by rememberSaveable { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(signedIn, attempt) {
        if (signedIn != true) return@LaunchedEffect
        while (true) {
            MessagesRepository.refresh()
            delay(10_000)
        }
    }

    val myId = MessagesRepository.currentUserId()
    val filtered = remember(snap.conversations, query, myId) {
        val q = query.trim().removePrefix("@").lowercase()
        if (q.isEmpty()) snap.conversations
        else snap.conversations.filter { conv ->
            conv.title.lowercase().contains(q) ||
                conv.handle?.lowercase()?.contains(q) == true ||
                conversationPreview(conv, myId).lowercase().contains(q)
        }
    }

    Box(Modifier.fillMaxSize().background(LatentColors.Ink).imePadding()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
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
                Spacer(Modifier.width(16.dp))
                Text(
                    buildAnnotatedString {
                        append("Messages")
                        withStyle(SpanStyle(color = LatentColors.Accent)) { append(".") }
                    },
                    style = LatentTypography.serif.copy(fontSize = 28.sp),
                    color = LatentColors.Paper,
                )
            }

            Column(Modifier.padding(horizontal = 20.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search messages", color = LatentColors.Text2) },
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, null, Modifier.size(20.dp), tint = LatentColors.Text3)
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    shape = RoundedCornerShape(50),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = LatentColors.Accent,
                        unfocusedBorderColor = LatentColors.Border,
                        focusedContainerColor = LatentColors.Control,
                        unfocusedContainerColor = LatentColors.Control,
                        cursorColor = LatentColors.Accent,
                        focusedTextColor = LatentColors.Paper,
                        unfocusedTextColor = LatentColors.Paper,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
            }

            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!Supabase.enabled || signedIn == false) {
                    item(key = "signed-out") {
                        MessagesQuiet(
                            if (Supabase.enabled) "Sign in to see your messages and chats."
                            else "This build has no backend key, so there are no messages to show.",
                            action = if (Supabase.enabled) "Sign in" else null,
                        ) { AuthPrompt.show() }
                    }
                    return@LazyColumn
                }
                if (!snap.loaded) {
                    item(key = "loading") {
                        if (snap.failed) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 16.dp)) {
                                Text(
                                    "Couldn't reach Latent. Your messages show up here once the connection is back.",
                                    style = LatentTypography.sans,
                                    color = LatentColors.Text2,
                                )
                                Spacer(Modifier.height(12.dp))
                                MessagesPill("Retry", primary = false, enabled = true) { attempt++ }
                            }
                        } else {
                            Text(
                                "Loading…",
                                Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
                                style = LatentTypography.mono,
                                color = LatentColors.Text3,
                            )
                        }
                    }
                    return@LazyColumn
                }
                if (filtered.isEmpty()) {
                    item(key = "empty") {
                        MessagesQuiet(
                            if (query.isNotBlank()) "No conversations match \"${query.trim()}\"."
                            else "No conversations yet. When you or a friend starts a chat, it shows up here.",
                        )
                    }
                    return@LazyColumn
                }
                items(filtered, key = { it.id }) { conv ->
                    ConversationRow(conv, myId) {
                        nav.navigate(Routes.chat(conv.id))
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationRow(conv: Conversation, myId: String?, onOpen: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(22.dp))
            .clickable(role = Role.Button, onClickLabel = "Open ${conv.title}", onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(LatentColors.Control),
            contentAlignment = Alignment.Center,
        ) {
            val avatar = conv.avatarUrl
            if (avatar != null && !conv.isGroup) {
                AsyncImage(avatar, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else if (conv.isGroup) {
                Text(
                    initialOf(conv.title),
                    style = LatentTypography.serif.copy(fontSize = 20.sp),
                    color = LatentColors.Accent,
                )
            } else {
                Icon(Icons.Rounded.Person, null, Modifier.size(22.dp), tint = LatentColors.Text3)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    conv.title,
                    Modifier.weight(1f),
                    style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    relativeShort(conv.lastMessageAt),
                    style = LatentTypography.mono.copy(fontSize = 10.sp),
                    color = LatentColors.Text3,
                    maxLines = 1,
                )
            }
            if (conv.isGroup) {
                val n = conv.memberCount
                val meta = when {
                    n != null && n == 1 -> "Group · 1 member"
                    n != null -> "Group · $n members"
                    else -> "Group chat"
                }
                Text(
                    meta,
                    Modifier.padding(top = 1.dp),
                    style = LatentTypography.mono.copy(fontSize = 10.sp, letterSpacing = 0.6.sp),
                    color = LatentColors.Text3,
                    maxLines = 1,
                )
            }
            Row(
                Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    conversationPreview(conv, myId),
                    Modifier.weight(1f),
                    style = if (conv.unreadCount > 0) LatentTypography.sansSemibold.copy(fontSize = 13.sp)
                    else LatentTypography.sans.copy(fontSize = 13.sp),
                    color = if (conv.unreadCount > 0) LatentColors.Paper else LatentColors.Text2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (conv.unreadCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(LatentColors.Accent)
                            .semantics {
                                contentDescription = if (conv.unreadCount == 1) "1 unread"
                                else "${conv.unreadCount} unread"
                            },
                    )
                }
            }
        }
    }
}

@Composable
internal fun MessagesPill(
    label: String,
    primary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Text(
        label,
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (primary) LatentColors.Accent else LatentColors.Control)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = if (enabled) label else null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
        color = if (primary) LatentColors.OnAccent else LatentColors.Paper,
        maxLines = 1,
    )
}

@Composable
internal fun MessagesQuiet(
    text: String,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 16.dp)) {
        Text(text, style = LatentTypography.sans, color = LatentColors.Text2)
        if (action != null) {
            Spacer(Modifier.height(14.dp))
            MessagesPill(action, primary = true, enabled = true, onClick = onAction)
        }
    }
}
