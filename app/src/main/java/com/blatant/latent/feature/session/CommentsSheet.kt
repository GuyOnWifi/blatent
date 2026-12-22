package com.blatant.latent.feature.session

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.ui.MentionText
import com.blatant.latent.data.FeedComment
import com.blatant.latent.data.FeedItemState
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.local.ProfileRow
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.feature.home.Avatar
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The eight quick reactions above the composer, in the iPhone's order. */
private val QUICK_REACTIONS = listOf("❤️", "🙌", "🔥", "👏", "🥹", "😍", "😮", "😂")

/** Native always uses the display name; only an empty hidden embed falls back. */
fun commentAuthorName(c: FeedComment): String =
    c.authorDisplayName.takeIf { it.isNotBlank() }
        ?: c.authorHandle.takeIf { it.isNotBlank() }
        ?: "Someone"

/** "now", "9h", "3d", "Mar 4" — the compact stamp next to a commenter's name. */
fun commentRelativeTime(epochSec: Long): String {
    if (epochSec <= 0) return ""
    val now = System.currentTimeMillis()
    val diff = (now - epochSec * 1000L).coerceAtLeast(0L)
    val minute = 60_000L
    val hour = 60 * minute
    val day = 24 * hour
    return when {
        diff < minute -> "now"
        diff < hour -> "${diff / minute}m"
        diff < day -> "${diff / hour}h"
        diff < 7 * day -> "${diff / day}d"
        diff < 14 * day -> "1w"
        else -> DateTimeFormatter.ofPattern("MMM d", Locale.US)
            .format(Instant.ofEpochSecond(epochSec).atZone(ZoneId.systemDefault()))
    }
}

/**
 * One rendered comment row: [depth] 0 is a top-level comment, 1 is a reply.
 * Replies to replies are flattened under the same top-level parent, oldest first.
 */
data class CommentRow(val comment: FeedComment, val depth: Int)

/**
 * Orders a flat comment list into the native thread: top-level comments oldest
 * first, each immediately followed by its replies oldest first. Any reply to a
 * reply is placed under the root ancestor at depth 1. A reply whose parent isn't
 * in [comments] (or a malformed cycle) degrades to a top-level row instead of
 * disappearing.
 */
fun commentThreadRows(comments: List<FeedComment>): List<CommentRow> {
    if (comments.isEmpty()) return emptyList()
    val byId = comments.associateBy { it.id }
    val inputIndex = comments.withIndex().associate { (i, c) -> c.id to i }

    fun rootIdOf(comment: FeedComment): String {
        var current = comment
        val seen = mutableSetOf<String>()
        while (true) {
            val parentId = current.parentCommentId?.takeIf { it.isNotBlank() }
            if (parentId == null) return current.id
            if (!seen.add(current.id)) return comment.id
            val parent = byId[parentId] ?: return current.id
            current = parent
        }
    }

    val rootById = comments.associate { it.id to rootIdOf(it) }
    val oldestFirst = compareBy<FeedComment>(
        { it.createdAtSec },
        { inputIndex[it.id] ?: Int.MAX_VALUE },
    )
    val topLevel = comments
        .filter { rootById[it.id] == it.id }
        .sortedWith(oldestFirst)
    val repliesByRoot = comments
        .filter { rootById[it.id] != it.id }
        .groupBy { rootById.getValue(it.id) }

    return buildList {
        topLevel.forEach { root ->
            add(CommentRow(root, depth = 0))
            repliesByRoot[root.id]
                .orEmpty()
                .sortedWith(oldestFirst)
                .forEach { reply -> add(CommentRow(reply, depth = 1)) }
        }
    }
}

/** True when the commenter is the post owner, matched by id first then handle. */
fun isPostAuthor(c: FeedComment, ownerId: String?, ownerHandle: String?): Boolean {
    if (!ownerId.isNullOrBlank() && c.authorId.isNotBlank()) return c.authorId == ownerId
    return !ownerHandle.isNullOrBlank() &&
        c.authorHandle.isNotBlank() &&
        c.authorHandle.equals(ownerHandle, ignoreCase = true)
}

/**
 * True only when the signed-in backend user wrote this comment. Used to gate the
 * owner menu; the backend RLS policy still decides whether a write is allowed.
 */
fun isOwnComment(c: FeedComment, signedInUserId: String?): Boolean =
    !signedInUserId.isNullOrBlank() &&
        c.authorId.isNotBlank() &&
        c.authorId == signedInUserId

/** The actual signed-in Supabase user id, or null while loading or signed out. */
@Composable
fun rememberSignedInUserId(): String? {
    val id by remember { Supabase.userId }.collectAsStateWithLifecycle(initialValue = null)
    return id
}

/**
 * The Comments bottom sheet native shows over the feed (and the post page).
 * A reusable overlay: the feed passes the session's author for the composer
 * placeholder, the detail screen reuses the same rows and composer inline.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommentsSheet(
    sessionId: String,
    recipientName: String?,
    onDismiss: () -> Unit,
    onProfile: ((String) -> Unit)? = null,
    ownerId: String? = null,
    ownerHandle: String? = null,
) {
    val repo = SocialRepository.shared
    val comments by remember(sessionId) { repo.comments(sessionId) }
        .collectAsStateWithLifecycle(initialValue = null)
    // Callers that already have the post (detail screen) pass the owner. The feed
    // sheet doesn't, so resolve it from the same session lookup for the badge.
    val lookupOwner = ownerId.isNullOrBlank() && ownerHandle.isNullOrBlank()
    val ownerState by remember(sessionId, lookupOwner) {
        if (lookupOwner) repo.feedItem(sessionId) else flowOf(FeedItemState())
    }.collectAsStateWithLifecycle(initialValue = FeedItemState())
    val resolvedOwnerId = ownerId?.takeIf { it.isNotBlank() } ?: ownerState.item?.author?.id
    val resolvedOwnerHandle = ownerHandle?.takeIf { it.isNotBlank() } ?: ownerState.item?.author?.handle
    val signedIn = rememberSignedIn() == true
    val signedInUserId = rememberSignedInUserId()
    val scope = rememberCoroutineScope()
    var replyTo by remember(sessionId) { mutableStateOf<FeedComment?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Ink,
        contentColor = LatentColors.Paper,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Text(
                "Comments",
                style = LatentTypography.sansSemibold.copy(fontSize = 17.sp),
                color = LatentColors.Paper,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 2.dp, bottom = 12.dp),
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(LatentColors.Border))

            val loaded = comments?.items
            val rows = remember(loaded) { commentThreadRows(loaded.orEmpty()) }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                when {
                    comments == null -> item(key = "comments-loading") {
                        Text(
                            "Loading comments…",
                            style = LatentTypography.sans.copy(fontSize = 14.sp),
                            color = LatentColors.Text2,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        )
                    }
                    comments?.failed == true && loaded.isNullOrEmpty() -> item(key = "comments-failed") {
                        Text(
                            "Couldn't load comments.",
                            style = LatentTypography.sans.copy(fontSize = 14.sp),
                            color = LatentColors.Text2,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        )
                    }
                    comments?.loaded == true && loaded?.isEmpty() == true -> item(key = "no-comments") {
                        Text(
                            if (signedIn) "No comments yet. Say something kind."
                            else "Comments appear here once you sign in.",
                            style = LatentTypography.sans.copy(fontSize = 14.sp),
                            color = LatentColors.Text2,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        )
                    }
                }
                items(rows, key = { it.comment.id }) { row ->
                    val c = row.comment
                    CommentListItem(
                        c = c,
                        depth = row.depth,
                        isAuthor = isPostAuthor(c, resolvedOwnerId, resolvedOwnerHandle),
                        onToggleLike = {
                            when {
                                !Supabase.enabled -> Unit
                                !signedIn -> AuthPrompt.show()
                                else -> scope.launch { repo.toggleCommentKudos(c.id) }
                            }
                        },
                        onReply = { replyTo = c },
                        onProfile = onProfile,
                        signedInUserId = signedInUserId,
                    )
                }
            }

            CommentComposer(
                recipientName = recipientName,
                replyTo = replyTo,
                onCancelReply = { replyTo = null },
                enabled = signedIn,
                canPost = Supabase.enabled,
                onSignIn = { AuthPrompt.show() },
                onSend = { body, parentId -> repo.addComment(sessionId, body, parentId) },
            )
        }
    }
}

/** One comment: avatar, display name + short stamp, body/GIF, Reply link, heart count. */
@Composable
fun CommentListItem(
    c: FeedComment,
    onToggleLike: () -> Unit,
    onReply: () -> Unit,
    onProfile: ((String) -> Unit)? = null,
    depth: Int = 0,
    isAuthor: Boolean = false,
    signedInUserId: String? = null,
    modifier: Modifier = Modifier,
) {
    val repo = SocialRepository.shared
    val scope = rememberCoroutineScope()
    val mine by repo.myCommentKudos.collectAsState()
    val given by remember(c.id) { derivedStateOf { c.id in mine } }
    val serverGiven = remember(c.id, c.likeCount, c.likedByMe) { c.likedByMe }
    val count = (c.likeCount + (if (given) 1 else 0) - (if (serverGiven) 1 else 0)).coerceAtLeast(0)
    val name = commentAuthorName(c)
    val stamp = remember(c.createdAtSec) { commentRelativeTime(c.createdAtSec) }
    val reply = depth > 0
    val isMine = isOwnComment(c, signedInUserId)
    val openProfile: (() -> Unit)? = if (onProfile != null && c.authorHandle.isNotBlank()) {
        { onProfile(c.authorHandle) }
    } else {
        null
    }

    var menuOpen by remember(c.id) { mutableStateOf(false) }
    var editing by remember(c.id) { mutableStateOf(false) }
    var draft by remember(c.id) { mutableStateOf(c.body) }
    var saving by remember(c.id) { mutableStateOf(false) }
    var editError by remember(c.id) { mutableStateOf<String?>(null) }
    var confirmDelete by remember(c.id) { mutableStateOf(false) }
    var deleting by remember(c.id) { mutableStateOf(false) }
    var deleteError by remember(c.id) { mutableStateOf<String?>(null) }

    val saveEdit: () -> Unit = {
        val text = draft.trim()
        if (text.isNotEmpty() && !saving) {
            saving = true
            editError = null
            scope.launch {
                if (repo.updateComment(c.id, text)) {
                    draft = text
                    editing = false
                    saving = false
                } else {
                    saving = false
                    editError = "Couldn't save. Try again."
                }
            }
        }
    }
    val performDelete: () -> Unit = {
        if (!deleting) {
            deleting = true
            deleteError = null
            scope.launch {
                if (repo.deleteComment(c.id)) {
                    deleting = false
                    confirmDelete = false
                } else {
                    deleting = false
                    deleteError = "Couldn't delete. Try again."
                }
            }
        }
    }

    Row(
        modifier.fillMaxWidth().padding(
            start = if (reply) 66.dp else 16.dp,
            end = 16.dp,
            top = 10.dp,
            bottom = 10.dp,
        ),
    ) {
        Avatar(
            c.authorAvatarUrl,
            name,
            if (reply) 36.dp else 44.dp,
            Modifier.then(
                if (openProfile != null) {
                    Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = openProfile)
                } else Modifier
            ),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name,
                    style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .then(
                            if (openProfile != null) {
                                Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = openProfile)
                            } else Modifier
                        ),
                )
                if (stamp.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stamp,
                        style = LatentTypography.sans.copy(fontSize = 12.sp),
                        color = LatentColors.Text3,
                        maxLines = 1,
                    )
                }
                if (isAuthor) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "· Author",
                        style = LatentTypography.sans.copy(fontSize = 12.sp),
                        color = LatentColors.Text3,
                        maxLines = 1,
                    )
                }
            }
            if (editing) {
                Spacer(Modifier.height(4.dp))
                BasicTextField(
                    value = draft,
                    onValueChange = {
                        draft = it
                        editError = null
                    },
                    enabled = !saving,
                    textStyle = LatentTypography.sans.copy(fontSize = 15.sp, color = LatentColors.Paper),
                    cursorBrush = SolidColor(LatentColors.Accent),
                    maxLines = 5,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(LatentColors.Control)
                        .border(1.dp, LatentColors.Border, RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { saveEdit() },
                        enabled = !saving && draft.isNotBlank(),
                    ) {
                        Text(
                            if (saving) "Saving…" else "Save",
                            style = LatentTypography.sansSemibold.copy(fontSize = 12.sp),
                            color = if (!saving && draft.isNotBlank()) LatentColors.Accent else LatentColors.Text3,
                        )
                    }
                    TextButton(
                        onClick = {
                            if (!saving) {
                                editing = false
                                editError = null
                                draft = c.body
                            }
                        },
                        enabled = !saving,
                    ) {
                        Text(
                            "Cancel",
                            style = LatentTypography.sans.copy(fontSize = 12.sp),
                            color = if (saving) LatentColors.Text3 else LatentColors.Text2,
                        )
                    }
                }
                editError?.let { message ->
                    Text(
                        message,
                        style = LatentTypography.sans.copy(fontSize = 12.sp),
                        color = LatentColors.Recording,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
            } else if (c.body.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                MentionText(
                    text = c.body,
                    style = LatentTypography.sans.copy(fontSize = 15.sp, lineHeight = 20.sp),
                    color = LatentColors.Paper,
                    onProfile = onProfile,
                )
            }
            c.gifUrl?.let { url ->
                Spacer(Modifier.height(6.dp))
                AsyncImage(
                    model = url,
                    contentDescription = "GIF",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .widthIn(max = 220.dp)
                        .heightIn(min = 80.dp, max = 220.dp)
                        .clip(RoundedCornerShape(12.dp)),
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Reply",
                    style = LatentTypography.sans.copy(fontSize = 12.sp),
                    color = LatentColors.Text2,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button, onClick = onReply)
                        .padding(vertical = 2.dp, horizontal = 2.dp),
                )
                if (isMine && !editing) {
                    Spacer(Modifier.weight(1f))
                    Box {
                        Icon(
                            Icons.Rounded.MoreHoriz,
                            contentDescription = "Comment options",
                            tint = LatentColors.Text2,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { menuOpen = true }
                                .padding(4.dp),
                        )
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                            containerColor = LatentColors.Control,
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "Edit",
                                        style = LatentTypography.sans,
                                        color = LatentColors.Paper,
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    draft = c.body
                                    editError = null
                                    editing = true
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "Delete",
                                        style = LatentTypography.sans,
                                        color = LatentColors.Recording,
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    deleteError = null
                                    confirmDelete = true
                                },
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.width(40.dp),
        ) {
            CommentHeart(given, onToggleLike)
            if (count > 0) {
                Text(
                    "$count",
                    style = LatentTypography.sans.copy(fontSize = 12.sp),
                    color = LatentColors.Text2,
                )
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = {
                if (!deleting) {
                    confirmDelete = false
                    deleteError = null
                }
            },
            containerColor = LatentColors.Surface,
            title = {
                Text(
                    "Delete comment?",
                    style = LatentTypography.serif.copy(fontSize = 22.sp, lineHeight = 28.sp),
                    color = LatentColors.Paper,
                )
            },
            text = {
                Column {
                    Text(
                        deleteError ?: "This can't be undone.",
                        style = LatentTypography.sans,
                        color = if (deleteError != null) LatentColors.Recording else LatentColors.Text2,
                    )
                    if (deleting) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Deleting…",
                            style = LatentTypography.sans.copy(fontSize = 12.sp),
                            color = LatentColors.Text2,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { performDelete() },
                    enabled = !deleting,
                ) {
                    Text(
                        if (deleting) "Deleting…" else "Delete",
                        color = if (deleting) LatentColors.Text3 else LatentColors.Recording,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        if (!deleting) {
                            confirmDelete = false
                            deleteError = null
                        }
                    },
                    enabled = !deleting,
                ) {
                    Text(
                        "Cancel",
                        color = if (deleting) LatentColors.Text3 else LatentColors.Text2,
                    )
                }
            },
        )
    }
}

@Composable
private fun CommentHeart(given: Boolean, onToggle: () -> Unit) {
    val scale = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier
            .size(36.dp)
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                onToggle()
                scope.launch {
                    scale.animateTo(1.35f, tween(90))
                    scale.animateTo(
                        1f,
                        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (given) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = if (given) "Remove like" else "Like comment",
            tint = if (given) LatentColors.Accent else LatentColors.Paper,
            modifier = Modifier.size(19.dp).scale(scale.value),
        )
    }
}

@Composable
private fun rememberMe(): ProfileRow? {
    val flow = remember {
        AppDatabase.instance.profileDao().observeAll().map { rows -> rows.firstOrNull { it.id == "me" } }
    }
    val me by flow.collectAsStateWithLifecycle(initialValue = null)
    return me
}

/**
 * The composer native uses: your avatar, a pill ("Add a comment for nick…")
 * with GIF inside it, the eight quick reactions above, and a reply chip when
 * you tapped Reply on a comment.
 */
@Composable
fun CommentComposer(
    recipientName: String?,
    replyTo: FeedComment?,
    onCancelReply: () -> Unit,
    enabled: Boolean,
    canPost: Boolean,
    onSignIn: () -> Unit,
    onSend: suspend (body: String, parentId: String?) -> Boolean,
) {
    var text by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showGif by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val me = rememberMe()
    val myName = me?.displayName?.takeIf { it.isNotBlank() } ?: "You"
    val placeholder = when {
        !canPost -> "Comments are unavailable in this build"
        !enabled -> "Sign in to comment"
        !recipientName.isNullOrBlank() -> "Add a comment for ${recipientName.trim()}…"
        else -> "Add a comment…"
    }
    val send = {
        if (text.isNotBlank() && !sending && canPost) {
            val body = text
            val parentId = replyTo?.id
            sending = true
            scope.launch {
                if (onSend(body, parentId)) {
                    text = ""
                    error = null
                    onCancelReply()
                } else {
                    error = "Couldn't send. Try again."
                }
                sending = false
            }
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(LatentColors.Ink)
            .padding(top = 4.dp),
    ) {
        replyTo?.let { target ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Replying to ${commentAuthorName(target)}",
                    style = LatentTypography.sans.copy(fontSize = 12.sp),
                    color = LatentColors.Text2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "Cancel",
                    style = LatentTypography.sansSemibold.copy(fontSize = 12.sp),
                    color = LatentColors.Accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onCancelReply)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QUICK_REACTIONS.forEach { emoji ->
                Text(
                    emoji,
                    style = LatentTypography.sans.copy(fontSize = 22.sp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            when {
                                !enabled -> onSignIn()
                                canPost -> {
                                    text += emoji
                                    error = null
                                }
                            }
                        }
                        .padding(5.dp),
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(me?.avatarUrl, myName, 32.dp)
            Spacer(Modifier.width(10.dp))
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(LatentColors.Control)
                    .clickable(enabled = !enabled, onClick = onSignIn)
                    .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    if (text.isEmpty()) {
                        Text(
                            placeholder,
                            style = LatentTypography.sans.copy(fontSize = 15.sp),
                            color = LatentColors.Text2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = { text = it; error = null },
                        enabled = enabled && canPost,
                        textStyle = LatentTypography.sans.copy(fontSize = 15.sp, color = LatentColors.Paper),
                        cursorBrush = SolidColor(LatentColors.Accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Outlined.Image,
                    contentDescription = "Add photo",
                    tint = LatentColors.Text2,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(LatentColors.Surface)
                        .border(1.dp, LatentColors.Border, RoundedCornerShape(10.dp))
                        .clickable {
                            if (!enabled) onSignIn() else showGif = true
                        }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "GIF",
                        style = LatentTypography.sansSemibold.copy(fontSize = 11.sp),
                        color = LatentColors.Paper,
                    )
                }
            }
            if (enabled && canPost && text.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                val ready = !sending
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(if (ready) LatentColors.Accent else LatentColors.Control)
                        .clickable(enabled = ready) { send() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Send",
                        tint = if (ready) LatentColors.OnAccent else LatentColors.Text3,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        if (!canPost) {
            Text(
                "This build can't post comments.",
                style = LatentTypography.sans.copy(fontSize = 12.sp),
                color = LatentColors.Text3,
                modifier = Modifier.padding(start = 58.dp, bottom = 4.dp),
            )
        } else {
            error?.let {
                Text(
                    it,
                    style = LatentTypography.sans.copy(fontSize = 12.sp),
                    color = LatentColors.Text2,
                    modifier = Modifier.padding(start = 58.dp, bottom = 4.dp),
                )
            }
        }
    }

    if (showGif) {
        AlertDialog(
            onDismissRequest = { showGif = false },
            containerColor = LatentColors.Surface,
            title = {
                Text(
                    "GIFs",
                    style = LatentTypography.serif.copy(fontSize = 22.sp, lineHeight = 28.sp),
                    color = LatentColors.Paper,
                )
            },
            text = {
                Text(
                    "GIF search isn't connected in this build yet. GIFs already posted in a thread still show inline.",
                    style = LatentTypography.sans,
                    color = LatentColors.Text2,
                )
            },
            confirmButton = {
                TextButton(onClick = { showGif = false }) {
                    Text("Close", color = LatentColors.Accent)
                }
            },
        )
    }
}
