package com.blatant.latent.feature.home

import android.text.format.DateUtils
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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTagPalette
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.formatClock
import com.blatant.latent.core.formatDuration
import com.blatant.latent.data.FeedItem
import com.blatant.latent.data.LiveNowUser
import com.blatant.latent.R
import androidx.compose.ui.res.stringResource
import com.blatant.latent.data.SocialRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * The pieces every social surface shares: avatars, the Live now card, the
 * session card. Home, session detail and the study group all draw from here,
 * so a friend looks the same wherever you meet them.
 */

// ------------------------------------------------------------------ avatar

/**
 * A round face. Falls back to a warm initial on a tag-colored disc when the
 * friend hasn't set a photo, so nobody is ever a gray blank.
 */
@Composable
fun Avatar(url: String?, name: String, size: Dp, modifier: Modifier = Modifier) {
    val initial = name.trim().removePrefix("@").firstOrNull()?.uppercaseChar()?.toString() ?: "·"
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(LatentTagPalette.forTag(name).copy(alpha = 0.35f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initial,
            style = LatentTypography.sansSemibold.copy(fontSize = (size.value * 0.42f).sp),
            color = LatentColors.Paper,
        )
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

// --------------------------------------------------------------- live now

/** Wall-clock seconds, ticking once a second while on screen. */
@Composable
fun rememberNowSec(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis() / 1000
        }
    }
    return now
}

/**
 * Red dot, "Live now", and a row of friends recording right this second. Each
 * clock keeps running on-device from the moment we fetched it, so it ticks
 * without hammering the server.
 */
@Composable
fun LiveNowCard(users: List<LiveNowUser>, emptyText: String, modifier: Modifier = Modifier) {
    val fetchedAt = remember(users) { System.currentTimeMillis() / 1000 }
    val now = rememberNowSec()
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(20.dp))
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(LatentColors.Recording))
            Spacer(Modifier.width(10.dp))
            Text("Live now", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
            Spacer(Modifier.weight(1f))
            if (users.isNotEmpty()) {
                Text(
                    if (users.size == 1) "1 friend locked in" else "${users.size} friends locked in",
                    style = LatentTypography.sans.copy(fontSize = 13.sp),
                    color = LatentColors.Text3,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        if (users.isEmpty()) {
            Text(
                emptyText,
                style = LatentTypography.sans.copy(fontSize = 14.sp),
                // Body copy, not a caption: Text3 only reaches ~3.4:1 on Surface.
                color = LatentColors.Text2,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                users.take(4).forEach { u ->
                    LiveFriend(u, elapsed = u.elapsedSec + (now - fetchedAt).coerceAtLeast(0))
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                studyingNow(users),
                style = LatentTypography.sans.copy(fontSize = 14.sp),
                color = LatentColors.Text2,
                modifier = Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/** "Eddie is studying now." / "Eddie and 1 other are studying now." / "Eddie and 3 others are studying now." */
@Composable
private fun studyingNow(users: List<LiveNowUser>): String {
    val first = users.first().displayName.substringBefore(' ').ifBlank { users.first().handle }
    return when (users.size) {
        1 -> stringResource(R.string.studying_one, first)
        2 -> stringResource(R.string.studying_one_other, first)
        else -> stringResource(R.string.studying_many_others, first, (users.size - 1).toString())
    }
}

@Composable
private fun LiveFriend(user: LiveNowUser, elapsed: Long) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            Avatar(
                user.avatarUrl,
                user.displayName.ifBlank { user.handle },
                size = 56.dp,
                modifier = Modifier
                    .border(2.dp, LatentColors.Recording, CircleShape)
                    .padding(4.dp),
            )
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = (-1).dp, y = (-1).dp)
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Surface)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Recording),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "@${user.handle}",
            style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
            color = LatentColors.Paper,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            liveClock(elapsed),
            style = LatentTypography.mono,
            color = LatentColors.Recording,
        )
    }
}

/** "56:19" under an hour, "1:32:13" past it — matches the iPhone. */
fun liveClock(sec: Long): String =
    if (sec < 3600) "%d:%02d".format(sec / 60, sec % 60) else formatClock(sec)

// ----------------------------------------------------------- session card

private val clockFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

/** "9:50 PM – 3:02 AM": when the stretch of work actually happened. */
fun timeRange(startSec: Long, durationSec: Long): String {
    val zone = ZoneId.systemDefault()
    val a = Instant.ofEpochSecond(startSec).atZone(zone).format(clockFmt)
    val b = Instant.ofEpochSecond(startSec + durationSec).atZone(zone).format(clockFmt)
    return "$a – $b"
}

/** "22 hours ago", "just now". */
fun relativeTime(epochSec: Long): String {
    val ms = epochSec * 1000
    val now = System.currentTimeMillis()
    if (now - ms < DateUtils.MINUTE_IN_MILLIS) return "just now"
    return DateUtils.getRelativeTimeSpanString(ms, now, DateUtils.MINUTE_IN_MILLIS).toString()
}

/**
 * A friend's session as a card: who, the poster with its serif duration, the
 * heart and comment counts, who gave kudos, and what it was for.
 *
 * Kudos are optimistic: the heart flips and the count moves the moment you
 * tap, and [SocialRepository.setKudos] catches up in the background.
 * [fullBleed] is the session detail variant: a wider inset card with tighter corners.
 */
@Composable
fun SessionCard(
    item: FeedItem,
    onOpen: (() -> Unit)?,
    onComments: () -> Unit,
    modifier: Modifier = Modifier,
    fullBleed: Boolean = false,
    posterOverlay: (@Composable BoxScope.() -> Unit)? = null,
) {
    val repo = SocialRepository.shared
    val scope = rememberCoroutineScope()
    val mine by repo.myKudos.collectAsState()
    val s = item.session

    // Remember what the server said when this card's numbers arrived, so a local
    // toggle moves the count from that base instead of double counting. Keyed on the
    // kudos figures, not the whole item: the media pass re-emits the same card with
    // patched URLs, and re-reading myKudos there made an optimistic tap look
    // already-counted, so the number visibly dropped by one until the next refresh.
    val serverGiven = remember(s.id, s.kudosCount, item.kudosUsers.size) { s.id in repo.myKudos.value }
    val given = s.id in mine
    val count = (s.kudosCount + (if (given) 1 else 0) - (if (serverGiven) 1 else 0)).coerceAtLeast(0)

    Column(modifier.fillMaxWidth()) {
        // header
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(item.author.avatarUrl, item.author.displayName.ifBlank { item.author.handle }, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.author.displayName.ifBlank { "@${item.author.handle}" },
                    style = LatentTypography.sansSemibold,
                    color = LatentColors.Paper,
                    maxLines = 1,
                )
                val sub = item.author.bio?.takeIf(String::isNotBlank)
                    ?: item.author.handle.takeIf(String::isNotBlank)?.let { "@$it" }
                if (sub != null) {
                    Text(
                        sub,
                        style = LatentTypography.sans.copy(fontSize = 13.sp),
                        color = LatentColors.Text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // No menu is wired to this glyph yet, so it must not announce itself as a
            // control: a "More" that does nothing is worse than silence.
            Icon(Icons.Rounded.MoreHoriz, contentDescription = null, tint = LatentColors.Text2)
        }

        // poster
        // Detail view: a wide inset card, nearly edge to edge with tighter corners, like the iPhone.
        val shape = RoundedCornerShape(if (fullBleed) 12.dp else 16.dp)
        Box(
            Modifier
                .padding(horizontal = if (fullBleed) 4.dp else 12.dp)
                .fillMaxWidth()
                .aspectRatio(4f / 5f)
                .clip(shape)
                .background(posterGradient(s.tag ?: item.author.handle))
                .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier),
        ) {
            val thumb: Any? = s.thumbnailRemoteUrl ?: s.thumbnailLocalPath?.let(::File)
            if (thumb != null) {
                AsyncImage(
                    model = thumb,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // a soft floor so the serif duration always reads
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.55f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.6f),
                        )
                    )
            )
            if (posterOverlay != null) {
                posterOverlay()
            } else {
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = LatentColors.Paper.copy(alpha = 0.55f),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.25f))
                        .padding(8.dp),
                )
            }
            Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                Text(formatDuration(s.durationSec), style = LatentTypography.serif, color = LatentColors.Paper)
                Text(
                    timeRange(s.startedAtSec, s.durationSec),
                    style = LatentTypography.mono,
                    color = LatentColors.Paper.copy(alpha = 0.85f),
                )
            }
        }

        // actions
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            // 44dp touch targets for two 22–24dp glyphs; the row is pulled 10dp left
            // so the heart keeps the same optical left edge as the poster above it.
            Row(Modifier.offset(x = (-10).dp), verticalAlignment = Alignment.CenterVertically) {
                KudosHeart(given = given) {
                    scope.launch { repo.toggleKudos(s.id) }
                }
                Text("$count", style = LatentTypography.sans, color = LatentColors.Paper)
                Spacer(Modifier.width(18.dp))
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onComments),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.ChatBubbleOutline,
                        contentDescription = "Comments",
                        tint = LatentColors.Paper,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Text("${s.commentCount}", style = LatentTypography.sans, color = LatentColors.Paper)
            }
            if (item.kudosUsers.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                KudosRow(item.kudosUsers, total = maxOf(count, item.kudosUsers.size))
            }
            Spacer(Modifier.height(10.dp))
            Text(
                s.tag?.takeIf(String::isNotBlank) ?: "Locked in",
                style = LatentTypography.sansSemibold,
                color = LatentColors.Paper,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                relativeTime(s.sharedAtSec ?: (s.startedAtSec + s.durationSec)),
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Text3,
            )
        }
    }
}

/** Small overlapping faces plus "Kudos from Shlok and 7 others". */
@Composable
private fun KudosRow(names: List<String>, total: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width((18 + 12 * (names.take(3).size - 1)).dp).height(20.dp)) {
            names.take(3).forEachIndexed { i, n ->
                Avatar(
                    null,
                    n,
                    20.dp,
                    Modifier
                        .offset(x = (12 * i).dp)
                        .border(1.5.dp, LatentColors.Ink, CircleShape),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        val others = total - 1
        Text(
            if (others <= 0) "Kudos from ${names.first()}"
            else "Kudos from ${names.first()} and $others ${if (others == 1) "other" else "others"}",
            style = LatentTypography.sans.copy(fontSize = 13.sp),
            color = LatentColors.Text2,
        )
    }
}

/**
 * The heart. Butter when you've given kudos, outline when you haven't, and a
 * quick springy bounce every time it's tapped so the tap feels received.
 */
@Composable
fun KudosHeart(given: Boolean, onToggle: () -> Unit) {
    val scale = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier
            .size(44.dp)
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
            if (given) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            contentDescription = if (given) "Remove kudos" else "Give kudos",
            tint = if (given) LatentColors.Accent else LatentColors.Paper,
            modifier = Modifier.size(24.dp).scale(scale.value),
        )
    }
}

/** A warm, tag-tinted stand-in while the poster loads or when there is none. */
private fun posterGradient(seed: String): Brush {
    val tint = LatentTagPalette.forTag(seed)
    return Brush.linearGradient(
        listOf(
            lerpColor(LatentColors.Control, tint, 0.28f),
            Color(0xFF2A2320),
            LatentColors.Surface,
        )
    )
}

private fun lerpColor(a: Color, b: Color, t: Float) = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = 1f,
)

/** A rounded card in the house style: Surface fill, hairline border. */
@Composable
fun LatentCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(20.dp)),
    ) { content() }
}
