package com.blatant.latent.feature.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.ui.BackChevron
import com.blatant.latent.core.ui.BackChevronEdgeInset
import com.blatant.latent.core.ui.AccentPeriodText
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.feature.friends.FriendsRepository
import com.blatant.latent.feature.friends.Person
import com.blatant.latent.feature.home.Avatar
import com.blatant.latent.ui.Copy
import com.blatant.latent.ui.Routes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/**
 * Activity: kudos (one row per session), comments, mentions, nudges, streaks
 * and friend accepts, under Today / Yesterday / This week / older, with a
 * Friend requests row on top. Mirrors the iPhone "Activity" page.
 */
@Composable
fun ActivityScreen(nav: NavHostController) {
    val snap by ActivityRepository.state.collectAsStateWithLifecycle()
    val friends by FriendsRepository.state.collectAsStateWithLifecycle()
    val signedIn = rememberSignedIn()
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    // Stops with the app or the screen off, and refreshes at once on return.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(signedIn, lifecycleOwner) {
        if (signedIn != true) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                launch { FriendsRepository.refresh() }
                ActivityRepository.refresh()
                delay(30_000)
            }
        }
    }
    // Opening the page reads it. Brief delay so the unread dot is visibly cleared
    // on this screen before the next Home visit.
    LaunchedEffect(signedIn, snap.loaded) {
        if (signedIn == true && snap.loaded && snap.unread > 0) {
            delay(600)
            ActivityRepository.markAllRead()
        }
    }

    fun back() {
        if (nav.previousBackStackEntry != null) nav.popBackStack()
        else nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
    }

    fun open(row: ActivityItem) {
        val handle = row.handle
        val sid = row.sessionId
        when (row.kind) {
            ActivityKind.Kudos, ActivityKind.CommentLike, ActivityKind.Comment,
            ActivityKind.Mention, ActivityKind.Nudge -> when {
                sid != null -> nav.navigate(Routes.session(sid))
                !handle.isNullOrBlank() -> nav.navigate(Routes.friend(handle))
            }
            ActivityKind.FriendRequest ->
                if (friends.incoming.isNotEmpty()) nav.navigate(Routes.FRIEND_REQUESTS)
                else if (!handle.isNullOrBlank()) nav.navigate(Routes.friend(handle))
            else -> if (!handle.isNullOrBlank()) nav.navigate(Routes.friend(handle))
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(LatentColors.Ink)
            .statusBarsPadding(),
    ) {
        ActivityHeader(onBack = ::back)

        val incoming = if (signedIn == true) friends.incoming else emptyList()
        when {
            !Supabase.enabled || signedIn == false -> Box(
                Modifier.fillMaxSize().padding(horizontal = 32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (signedIn == false && Supabase.enabled) "Sign in to see your activity."
                        else if (!Supabase.enabled) "This build has no backend key, so there's no activity."
                        else "Loading…",
                        style = LatentTypography.sans,
                        color = LatentColors.Text2,
                    )
                    if (signedIn == false && Supabase.enabled) {
                        Spacer(Modifier.height(16.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(LatentColors.Accent)
                                .clickable { AuthPrompt.show() }
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                        ) {
                            Text("Sign in", style = LatentTypography.sansSemibold, color = LatentColors.OnAccent)
                        }
                    }
                }
            }

            signedIn == null || (!snap.loaded && incoming.isEmpty()) -> ListNote(Copy.LOADING, mono = true)

            snap.failed && snap.items.isEmpty() && incoming.isEmpty() -> Box(
                Modifier.fillMaxSize().padding(horizontal = 32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(Copy.COULDNT_REACH, style = LatentTypography.sans, color = LatentColors.Text2)
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(LatentColors.Control)
                            .clickable { scope.launch { ActivityRepository.refresh() } }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        Text(Copy.TRY_AGAIN, style = LatentTypography.sansSemibold, color = LatentColors.Paper)
                    }
                }
            }

            snap.loaded && snap.items.isEmpty() && incoming.isEmpty() -> ListNote("No activity yet.", mono = false)

            else -> {
                // Pending requests are covered by the top row; their activity rows would repeat it.
                val pendingHandles = remember(incoming) { incoming.map { it.handle }.toSet() }
                val shown = remember(snap.items, pendingHandles) {
                    snap.items.filterNot { it.kind == ActivityKind.FriendRequest && it.handle in pendingHandles }
                }
                val sections = remember(shown) {
                    val zone = ZoneId.systemDefault()
                    ActivityLogic.sections(shown, LocalDate.now(zone), zone)
                }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 32.dp),
                ) {
                    if (incoming.isNotEmpty()) {
                        item(key = "friend-requests") {
                            FriendRequestsRow(
                                incoming = incoming,
                                onOpen = { nav.navigate(Routes.FRIEND_REQUESTS) },
                                onProfile = { h -> nav.navigate(Routes.friend(h)) },
                            )
                        }
                    }
                    activitySections(sections, snap.thumbnails, ::open) { h -> nav.navigate(Routes.friend(h)) }
                }
            }
        }
    }
}

private fun LazyListScope.activitySections(
    sections: List<Pair<String, List<ActivityItem>>>,
    thumbnails: Map<String, String>,
    onOpen: (ActivityItem) -> Unit,
    onProfile: (String) -> Unit,
) {
    sections.forEach { (label, rows) ->
        item(key = "section-$label") {
            Text(
                label,
                style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
                color = LatentColors.Paper,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp),
            )
        }
        rows.forEach { row ->
            item(key = row.id) {
                val thumb = row.thumbnailUrl ?: row.sessionId?.let { thumbnails[it] }
                ActivityRow(item = row, thumbnail = thumb, onOpen = { onOpen(row) }, onProfile = onProfile)
            }
        }
    }
}

/** Plain chevron (no disc), serif "Activity" and the mini record button period of the wordmark. */
@Composable
private fun ActivityHeader(onBack: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = BackChevronEdgeInset, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        BackChevron(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart))
        AccentPeriodText(
            "Activity",
            style = LatentTypography.serif.copy(fontSize = 30.sp, lineHeight = 36.sp),
            color = LatentColors.Paper,
        )
    }
}

/** "Friend requests": newest requester's avatar, how many, chevron. Opens the list. */
@Composable
private fun FriendRequestsRow(
    incoming: List<Person>,
    onOpen: () -> Unit,
    onProfile: (String) -> Unit,
) {
    val first = incoming.first()
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(
            first.avatarUrl,
            first.displayName.ifBlank { first.handle },
            52.dp,
            Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = "View profile") { onProfile(first.handle) },
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "Friend requests",
                style = LatentTypography.sansSemibold.copy(fontSize = 15.sp, lineHeight = 20.sp),
                color = LatentColors.Paper,
            )
            val who = first.displayName.ifBlank { first.handle }
            Text(
                if (incoming.size > 1) "$who + ${incoming.size - 1} others" else who,
                style = LatentTypography.sans.copy(fontSize = 14.sp, lineHeight = 19.sp),
                color = LatentColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(LatentColors.Accent),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            incoming.size.toString(),
            style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
            color = LatentColors.Paper,
        )
        Spacer(Modifier.width(4.dp))
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(22.dp), tint = LatentColors.Text3)
    }
}

@Composable
private fun ListNote(text: String, mono: Boolean) {
    Box(
        Modifier.fillMaxSize().padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = if (mono) LatentTypography.mono else LatentTypography.sans,
            color = LatentColors.Text3,
        )
    }
}

@Composable
private fun ActivityRow(
    item: ActivityItem,
    thumbnail: String?,
    onOpen: () -> Unit,
    onProfile: (String) -> Unit,
) {
    val relative = relativeTime(item.createdAt)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActorAvatars(item) { actor -> actor.handle?.takeIf { it.isNotBlank() }?.let(onProfile) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = activitySentence(item, relative),
                style = LatentTypography.sans.copy(fontSize = 15.sp, lineHeight = 21.sp),
                color = LatentColors.Paper,
            )
            if (item.kind == ActivityKind.FriendAccepted) {
                Spacer(Modifier.height(8.dp))
                NotifyingPill()
            }
        }
        if (item.sessionId != null && item.kind.showsSession()) {
            Spacer(Modifier.width(12.dp))
            SessionThumb(thumbnail)
        }
    }
}

/** One avatar, or two overlapping for a grouped row; a heart badge on kudos. */
@Composable
private fun ActorAvatars(item: ActivityItem, onActor: (ActivityActor) -> Unit) {
    val size = 52.dp
    val a = item.actors.getOrNull(0)
    val b = item.actors.getOrNull(1)
    Box(Modifier.size(size)) {
        if (b != null) {
            val small: Dp = 38.dp
            Avatar(
                b.avatarUrl, b.label, small,
                Modifier.align(Alignment.TopStart).clip(CircleShape).clickable(role = Role.Button) { onActor(b) },
            )
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(small + 4.dp)
                    .offset(x = 2.dp, y = 2.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Ink),
                contentAlignment = Alignment.Center,
            ) {
                Avatar(
                    a?.avatarUrl, a?.label ?: "Someone", small,
                    Modifier.clip(CircleShape).clickable(role = Role.Button, enabled = a != null) { a?.let(onActor) },
                )
            }
        } else {
            Avatar(
                a?.avatarUrl, a?.label ?: "Someone", size,
                Modifier.clip(CircleShape).clickable(role = Role.Button, enabled = a != null) { a?.let(onActor) },
            )
        }
        if (item.kind == ActivityKind.Kudos || item.kind == ActivityKind.CommentLike) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 3.dp, y = 3.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Ink)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Favorite,
                    contentDescription = null,
                    tint = LatentColors.OnAccent,
                    modifier = Modifier.size(11.dp),
                )
            }
        }
    }
}

@Composable
private fun SessionThumb(url: String?) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier
            .size(width = 44.dp, height = 56.dp)
            .clip(shape)
            .background(LatentColors.Control)
            .border(1.dp, LatentColors.Border, shape),
    ) {
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Butter outlined pill under "accepted your friend request." */
@Composable
private fun NotifyingPill() {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .border(1.dp, LatentColors.Accent, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.NotificationsNone, null, Modifier.size(14.dp), tint = LatentColors.Accent)
        Spacer(Modifier.width(5.dp))
        Text(
            "Notifying you when they record",
            style = LatentTypography.sansSemibold.copy(fontSize = 12.sp, lineHeight = 15.sp),
            color = LatentColors.Accent,
        )
    }
}

private fun activitySentence(item: ActivityItem, relative: String): AnnotatedString {
    val parts = ActivityLogic.nameParts(item.actors.map { it.label }, item.others)
    return buildAnnotatedString {
        parts.forEach { part ->
            when (part) {
                is ActivityLogic.NamePart.Name ->
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part.text) }
                is ActivityLogic.NamePart.Glue -> append(part.text)
            }
        }
        append(" ")
        val rest = when (item.kind) {
            ActivityKind.Kudos -> "gave your session kudos."
            ActivityKind.CommentLike -> "liked your comment."
            ActivityKind.Comment -> {
                val body = item.excerpt?.trim()?.take(140)
                if (body.isNullOrBlank()) "commented on your session."
                else "commented on your session: $body"
            }
            ActivityKind.Mention -> {
                val body = item.excerpt?.trim()?.take(140)
                if (body.isNullOrBlank()) "mentioned you in a comment."
                else "mentioned you in a comment: $body"
            }
            ActivityKind.FriendRequest -> "sent you a friend request."
            ActivityKind.FriendAccepted -> "accepted your friend request."
            ActivityKind.Nudge -> {
                val msg = item.excerpt?.trim()?.take(140)
                if (msg.isNullOrBlank()) "nudged you to lock in."
                else "nudged you: $msg"
            }
            ActivityKind.Streak -> "started a streak with you."
            // Filtered out before this point; kept for exhaustiveness.
            ActivityKind.Message -> "sent you a message."
            ActivityKind.Other -> item.fallbackText?.trim()?.take(160)?.ifBlank { null } ?: "interacted with you."
        }
        append(rest)
        if (relative.isNotBlank()) {
            append("  ")
            withStyle(SpanStyle(color = LatentColors.Text3)) { append(relative) }
        }
    }
}

private fun relativeTime(epochSec: Long): String {
    if (epochSec <= 0) return ""
    val seconds = (System.currentTimeMillis() / 1000 - epochSec).coerceAtLeast(0)
    return when {
        seconds < 60 -> "now"
        seconds < 3600 -> "${seconds / 60}m"
        seconds < 86_400 -> "${seconds / 3600}h"
        seconds < 7 * 86_400 -> "${seconds / 86_400}d"
        else -> "${seconds / (7 * 86_400)}w"
    }
}
