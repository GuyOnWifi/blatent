package com.blatant.latent.feature.activity

import android.widget.Toast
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.feature.home.Avatar
import com.blatant.latent.ui.Copy
import com.blatant.latent.ui.Routes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Activity: kudos, comments, mentions, nudges, streaks and friend requests,
 * grouped Today / Yesterday / date. Mirrors the iPhone "Activity." page.
 */
@Composable
fun ActivityScreen(nav: NavHostController) {
    val snap by ActivityRepository.state.collectAsStateWithLifecycle()
    val signedIn = rememberSignedIn()
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    LaunchedEffect(signedIn) {
        while (signedIn == true) {
            ActivityRepository.refresh()
            delay(30_000)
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

    Column(
        Modifier
            .fillMaxSize()
            .background(LatentColors.Ink)
            .statusBarsPadding(),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Control)
                    .border(1.dp, LatentColors.Border, CircleShape)
                    .clickable(role = Role.Button, onClick = ::back)
                    .semantics { contentDescription = "Back" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = LatentColors.Paper,
                )
            }
            Text(
                "Activity.",
                style = LatentTypography.serif.copy(fontSize = 30.sp),
                color = LatentColors.Paper,
            )
        }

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

            signedIn == null || !snap.loaded -> ListNote(Copy.LOADING, mono = true)

            snap.failed && snap.items.isEmpty() -> Box(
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

            snap.items.isEmpty() -> ListNote("No activity yet.", mono = false)

            else -> {
                val sections = remember(snap.items) { groupByDay(snap.items) }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 32.dp),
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
                                ActivityRow(
                                    item = row,
                                    onOpen = {
                                        val handle = row.handle
                                        when {
                                            row.kind == ActivityKind.Comment ||
                                                row.kind == ActivityKind.Mention ||
                                                row.kind == ActivityKind.Kudos ||
                                                row.kind == ActivityKind.Nudge -> {
                                                val sid = row.sessionId
                                                if (sid != null) nav.navigate(Routes.session(sid))
                                                else if (!handle.isNullOrBlank()) nav.navigate(Routes.friend(handle))
                                            }
                                            row.kind == ActivityKind.FriendAccepted ||
                                                row.kind == ActivityKind.FriendRequest -> {
                                                if (!handle.isNullOrBlank()) nav.navigate(Routes.friend(handle))
                                                else nav.navigate(Routes.FRIENDS)
                                            }
                                            else -> if (!handle.isNullOrBlank()) nav.navigate(Routes.friend(handle))
                                        }
                                    },
                                    onMessage = {
                                        Toast.makeText(context, "Messages are coming soon.", Toast.LENGTH_SHORT).show()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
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
    onOpen: () -> Unit,
    onMessage: () -> Unit,
) {
    val actor = item.primaryActor
    val label = actor?.label ?: "Someone"
    val relative = relativeTime(item.createdAt)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp)) {
            Avatar(actor?.avatarUrl, label, 52.dp)
            if (item.kind == ActivityKind.Kudos) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(LatentColors.Accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = LatentColors.OnAccent,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
        Spacer(Modifier.width(14.dp))
        Text(
            text = activitySentence(item, relative),
            style = LatentTypography.sans.copy(fontSize = 15.sp, lineHeight = 21.sp),
            modifier = Modifier.weight(1f),
        )
        if (item.kind == ActivityKind.FriendAccepted) {
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(LatentColors.Control)
                    .clickable(role = Role.Button, onClick = onMessage)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    "Message",
                    style = LatentTypography.sansSemibold.copy(fontSize = 13.sp, lineHeight = 16.sp),
                    color = LatentColors.Paper,
                )
            }
        }
    }
}

private fun activitySentence(item: ActivityItem, relative: String): AnnotatedString {
    val names = namesPhrase(item.actors.map { it.label }, item.others)
    val safeNames = names.ifBlank { "Someone" }
    return buildAnnotatedString {
        withStyle(SpanStyle(color = LatentColors.Paper)) {
            append(safeNames)
            append(" ")
        }
        val rest = when (item.kind) {
            ActivityKind.Kudos -> "gave your session kudos."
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
            ActivityKind.Message -> {
                val msg = item.excerpt?.trim()?.take(140)
                if (msg.isNullOrBlank()) "sent you a message."
                else "sent you a message: $msg"
            }
            ActivityKind.Other -> item.fallbackText?.trim()?.take(160)?.ifBlank { null } ?: "interacted with you."
        }
        withStyle(SpanStyle(color = LatentColors.Paper)) { append(rest) }
        if (relative.isNotBlank()) {
            append("  ")
            withStyle(SpanStyle(color = LatentColors.Text3)) { append(relative) }
        }
    }
}

private fun namesPhrase(names: List<String>, others: Int): String {
    val clean = names.map { it.trim() }.filter { it.isNotBlank() }
    return when {
        others > 0 && clean.size >= 2 -> {
            val who = if (others == 1) "1 other" else "$others others"
            "${clean[0]}, ${clean[1]} and $who"
        }
        others > 0 && clean.size == 1 -> {
            val who = if (others == 1) "1 other" else "$others others"
            "${clean[0]} and $who"
        }
        clean.isEmpty() && others > 0 -> if (others == 1) "1 person" else "$others people"
        clean.size > 2 -> "${clean.dropLast(1).joinToString(", ")} and ${clean.last()}"
        else -> clean.joinToString(" and ")
    }
}

private fun groupByDay(items: List<ActivityItem>): List<Pair<String, List<ActivityItem>>> {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val yesterday = today.minusDays(1)
    val thisYear = today.year
    val grouped = LinkedHashMap<String, MutableList<ActivityItem>>()
    items.sortedByDescending { it.createdAt }.forEach { item ->
        val date = Instant.ofEpochSecond(item.createdAt).atZone(zone).toLocalDate()
        val label = when (date) {
            today -> "Today"
            yesterday -> "Yesterday"
            else -> {
                val pattern = if (date.year == thisYear) "MMM d" else "MMM d, yyyy"
                date.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
            }
        }
        grouped.getOrPut(label) { mutableListOf() } += item
    }
    return grouped.map { it.key to it.value }
}

private fun relativeTime(epochSec: Long): String {
    if (epochSec <= 0) return ""
    val seconds = (System.currentTimeMillis() / 1000 - epochSec).coerceAtLeast(0)
    return when {
        seconds < 60 -> "now"
        seconds < 3600 -> "${seconds / 60}m"
        seconds < 86_400 -> "${seconds / 3600}h"
        else -> "${seconds / 86_400}d"
    }
}
