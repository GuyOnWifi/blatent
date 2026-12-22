package com.blatant.latent.feature.home

import com.blatant.latent.core.ui.DoubleTapLikeOverlay
import com.blatant.latent.core.ui.lerpColor
import com.blatant.latent.core.ui.MentionText
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.ui.graphics.graphicsLayer
import com.blatant.latent.data.PostMedia
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTagPalette
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.formatClock
import com.blatant.latent.core.formatDuration
import com.blatant.latent.data.FeedItem
import com.blatant.latent.data.LiveNowUser
import com.blatant.latent.data.Session
import com.blatant.latent.R
import androidx.compose.ui.res.stringResource
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.feature.session.InThisPostSheet
import com.blatant.latent.feature.session.KudosSheet
import com.blatant.latent.feature.session.rememberLocalVideoFrame
import com.blatant.latent.ui.Copy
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

/**
 * Wall-clock seconds as a [State], ticking once a second while on screen.
 *
 * Callers pass the State down and read `.value` only in the leaf that paints a
 * clock, so a tick invalidates that Text instead of the whole card (avatar row,
 * names, copy). [rememberNowSec] stays for callers that just want the number.
 */
@Composable
fun rememberNowSecState(): State<Long> {
    val now = remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) {
        while (true) {
            // Wake on the wall-clock second boundary so every ticker on screen
            // (Home rings, Live card, Record list, Profile) flips together.
            val ms = System.currentTimeMillis()
            delay(1000 - ms % 1000 + 5)
            now.longValue = System.currentTimeMillis() / 1000
        }
    }
    return now
}

/**
 * The shared live timer: `now - startedAtSec`, re-read every second. Every live
 * clock (Home ring, Live card, Record locked-in list, friend profile) is this one
 * Text, so they can't disagree or drift.
 */
@Composable
fun LiveTimerText(
    startedAtSec: Long,
    style: androidx.compose.ui.text.TextStyle,
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color = LatentColors.Recording,
    now: State<Long> = rememberNowSecState(),
) {
    Text(
        liveClock(com.blatant.latent.data.liveElapsedSec(startedAtSec, now.value)),
        style = style,
        color = color,
        maxLines = 1,
        modifier = modifier,
    )
}

@Composable
fun rememberNowSec(): Long = rememberNowSecState().value

/**
 * Red dot, "Live now", and a row of friends recording right this second. Each
 * clock is now minus the server's started_at, so it ticks on-device without
 * hammering the server and never drifts from the other screens.
 */
@Composable
fun LiveNowCard(
    users: List<LiveNowUser>,
    emptyText: String,
    modifier: Modifier = Modifier,
    loaded: Boolean = true,
    failed: Boolean = false,
    onProfile: ((String) -> Unit)? = null,
    onUser: ((LiveNowUser) -> Unit)? = null,
) {
    // Deliberately not unwrapped here: reading `.value` in this scope would
    // recompose the whole card every second. The clock Text reads it instead.
    val now = rememberNowSecState()
    val a11y = if (users.isEmpty()) emptyText else studyingNow(users)
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(20.dp))
            .semantics { contentDescription = a11y }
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
            // Three different truths, three different sentences. "Nobody's
            // recording" is only true once a fetch actually came back empty; it
            // used to show on the first frame and on every failure, including
            // when a friend was in fact live.
            Text(
                when {
                    failed -> Copy.LIVE_FAILED
                    !loaded -> Copy.CHECKING_LIVE
                    else -> emptyText
                },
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
                    val onClick: (() -> Unit)? = when {
                        u.handle.isBlank() -> null
                        onUser != null -> { { onUser(u) } }
                        onProfile != null -> { { onProfile(u.handle) } }
                        else -> null
                    }
                    LiveFriend(u, now = now, onClick = onClick)
                }
            }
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
private fun LiveFriend(user: LiveNowUser, now: State<Long>, onClick: (() -> Unit)? = null) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Box {
            Avatar(
                user.avatarUrl,
                user.displayName.ifBlank { user.handle },
                size = 56.dp,
                modifier = Modifier
                    .border(2.dp, LatentColors.Recording, CircleShape)
                    .padding(3.dp),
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
        // Narrowest possible reader of the ticker: a leaf Text recomposes each
        // second, not the avatar, handle or the rest of the card.
        LiveTimerText(user.startedAtSec, style = LatentTypography.mono, now = now)
    }
}

/** "56:19" under an hour, "1:32:13" past it — matches the iPhone. */
fun liveClock(sec: Long): String = formatClock(sec)

// ----------------------------------------------------------- session card

private val clockFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

/** "9:30 AM – 10:00 AM": when the stretch of work actually happened. */
fun timeRange(startSec: Long, endSec: Long): String {
    val zone = ZoneId.systemDefault()
    val a = Instant.ofEpochSecond(startSec).atZone(zone).format(clockFmt)
    val b = Instant.ofEpochSecond(endSec).atZone(zone).format(clockFmt)
    return "$a – $b"
}

/** "22 hours ago", "just now". */
fun relativeTime(epochSec: Long): String {
    val ms = epochSec * 1000
    val now = System.currentTimeMillis()
    if (now - ms < DateUtils.MINUTE_IN_MILLIS) return "just now"
    return DateUtils.getRelativeTimeSpanString(ms, now, DateUtils.MINUTE_IN_MILLIS).toString()
}

/** Short comment stamp: "now", "5m", "3h", "2d", "1w" or "Dec 3". */
fun relativeShortTime(epochSec: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (epochSec <= 0) return ""
    val diff = (nowMs / 1000 - epochSec).coerceAtLeast(0)
    return when {
        diff < 60 -> "now"
        diff < 3_600 -> "${diff / 60}m"
        diff < 86_400 -> "${diff / 3_600}h"
        diff < 7 * 86_400 -> "${diff / 86_400}d"
        diff < 14 * 86_400 -> "1w"
        else -> Instant.ofEpochSecond(epochSec).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MMM d", Locale.US))
    }
}

/** Keeps the overlay name and track legible over bright footage. */
private val PosterTextShadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 1.5f), blurRadius = 10f)

/**
 * What a post's stamp should draw, from its `post_card` layout.
 *
 * - No layout data at all: the legacy stamp, every part on.
 * - Layout data: only the parts the author asked for.
 * - A `stamp` overlay on the clip card: the author placed the stamp on the clip.
 *   Native draws card overlays live over the media (the uploaded mp4 is the raw
 *   timelapse), so this draws the stamp, and it wins over `hidesStamp` (which iOS
 *   sets when the stamp moved off the default slot into the overlay). With no
 *   part flags on, the overlay keeps the legacy parts so it is never blank.
 * - An author-hidden stamp with no overlay: nothing.
 * - Focus on with more than one tag: the multi-focus Time / Focus / Started card.
 *
 * The stamp belongs to the first slide of a carousel; the card fades it out as
 * the pager moves off slide one.
 */
internal data class StampPlan(
    val multiFocus: Boolean,
    val showFocus: Boolean,
    val showDuration: Boolean,
    val showTime: Boolean,
    val visible: Boolean,
)

internal fun stampPlan(session: Session): StampPlan {
    val card = session.postCard
    val described = card?.described == true
    val overlay = card?.stampEmbedded == true
    val suppressed = !overlay && described && card?.hidesStamp == true
    var showFocus = if (described) card?.showFocus == true else true
    var showDuration = if (described) card?.showDuration == true else true
    var showTime = if (described) card?.showTime == true else true
    if (overlay && !showFocus && !showDuration && !showTime) {
        showFocus = true; showDuration = true; showTime = true
    }
    val multiFocus = showFocus && session.focuses.size > 1
    return StampPlan(
        multiFocus = multiFocus,
        showFocus = showFocus,
        showDuration = showDuration,
        showTime = showTime,
        visible = multiFocus || (!suppressed && (showFocus || showDuration || showTime)),
    )
}

/** "9:50 pm" for a given epoch second, in the device's zone. */
private fun clockAt(epochSec: Long): String =
    Instant.ofEpochSecond(epochSec).atZone(ZoneId.systemDefault())
        .format(clockFmt).lowercase(Locale.US)

/** "25m", "1h 10m": a focus row's length, short enough for one line. */
private fun spanLabel(sec: Long): String {
    val m = (sec / 60).coerceAtLeast(0)
    return if (m < 60) "${m}m" else "${m / 60}h ${m % 60}m"
}

/** The legacy stamp: focus label, serif duration, time range. Parts opt in. */
@Composable
private fun BoxScope.PostStamp(
    tag: String?,
    tagColor: Color?,
    durationSec: Long,
    range: String,
    showFocus: Boolean,
    showDuration: Boolean,
    showTime: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        if (showFocus) {
            tag?.trim()?.takeIf(String::isNotEmpty)?.let { label ->
                Text(
                    label.uppercase(Locale.US),
                    style = LatentTypography.sansSemibold.copy(fontSize = 12.sp, letterSpacing = 1.6.sp),
                    color = LatentColors.Paper.copy(alpha = 0.9f),
                )
                Spacer(Modifier.height(4.dp))
            }
        }
        if (showDuration) {
            Text(formatDuration(durationSec), style = LatentTypography.serif, color = LatentColors.Paper)
        }
        if (showTime) {
            Text(
                range,
                style = LatentTypography.mono,
                color = LatentColors.Paper.copy(alpha = 0.85f),
            )
        }
    }
}

/**
 * The multi-focus stamp the iPad feed uses: a translucent Time / Focus / Started
 * card with one row per tag and the clock time that stretch began.
 */
@Composable
private fun BoxScope.FocusStamp(s: Session, styles: com.blatant.latent.data.TagStyles, modifier: Modifier = Modifier) {
    val focuses = remember(s.id, s.focuses) { s.focuses.sortedBy { it.order } }
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .widthIn(max = 320.dp)
            .clip(shape)
            .background(Color.Black.copy(alpha = 0.42f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Time",
                style = LatentTypography.sansSemibold.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
                color = LatentColors.Paper.copy(alpha = 0.7f),
                modifier = Modifier.width(56.dp),
            )
            Text(
                "Focus",
                style = LatentTypography.sansSemibold.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
                color = LatentColors.Paper.copy(alpha = 0.7f),
                modifier = Modifier.weight(1f),
            )
            Text(
                "Started",
                style = LatentTypography.sansSemibold.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
                color = LatentColors.Paper.copy(alpha = 0.7f),
                modifier = Modifier.width(76.dp),
                textAlign = TextAlign.End,
            )
        }
        var elapsed = 0L
        focuses.forEach { f ->
            val startedAt = s.startedAtSec + elapsed
            elapsed += f.seconds
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    spanLabel(f.seconds),
                    style = LatentTypography.mono.copy(fontSize = 12.sp),
                    color = LatentColors.Paper,
                    modifier = Modifier.width(56.dp),
                )
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(LatentTagPalette.colorFor(f.label, styles)),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    f.label,
                    style = LatentTypography.sans.copy(fontSize = 13.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    clockAt(startedAt),
                    style = LatentTypography.mono.copy(fontSize = 12.sp),
                    color = LatentColors.Paper.copy(alpha = 0.85f),
                    modifier = Modifier.width(76.dp),
                    textAlign = TextAlign.End,
                )
            }
        }
    }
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
    onProfile: ((String) -> Unit)? = null,
    fullBleed: Boolean = false,
    posterOverlay: (@Composable BoxScope.() -> Unit)? = null,
    mutedState: Boolean? = null,
    onToggleMute: (() -> Unit)? = null,
    /** Feed autoplay: draw the clip on the card itself, with no player chrome. */
    autoPlay: Boolean = false,
    /** Feed pool: prepared active/neighbour players shared by the home feed. */
    feedPool: FeedVideoPool? = null,
    /** Overlay overflow menu (feed cards); hidden on detail where the header owns one. */
    showMenu: Boolean = true,
) {
    val repo = SocialRepository.shared
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val s = item.session
    var localMuted by remember(s.id) { mutableStateOf(false) }
    val muted = mutedState ?: localMuted
    // Each card holds a lightweight derived flag rather than reading the whole
    // global set in composition. Any toggle writes a new Set, but only the card
    // whose membership actually changed invalidates, so one heart tap no longer
    // recomposes every visible card (and re-allocates its gradient, File, and
    // date strings).
    val mine by repo.myKudos.collectAsState()
    val given by remember(s.id) { derivedStateOf { s.id in mine } }
    val seed = s.tag?.takeIf(String::isNotBlank) ?: item.author.handle
    // The author's server colours (work_types.color / tag_styles_v3); the local
    // hash palette only for a subject no source coloured.
    val authorStyles = com.blatant.latent.core.ownerTagStyles(item.author.id)
    val serverTint = s.tagColor ?: authorStyles.argb(s.tag)
    val posterBrush = remember(seed, item.posterColors, serverTint) {
        // Six colours sampled from the clip itself, when the backend sent them;
        // otherwise the tag's server colour (or a hash of it) so cards still differ.
        if (item.posterColors.size >= 2) paletteGradient(item.posterColors)
        else posterGradient(serverTint?.let(::Color) ?: LatentTagPalette.forTag(seed))
    }
    val localThumb = remember(s.thumbnailLocalPath) { s.thumbnailLocalPath?.let(::File) }
    val slides = remember(s.id, s.media, s.videoLocalPath, s.videoRemoteUrl, s.thumbnailRemoteUrl, localThumb) {
        cardSlides(s, localThumb)
    }
    val firstVideo = remember(slides) { slides.indexOfFirst { it.video != null } }
    val isPhotoPost = isPhotoPostSlides(slides)
    val track = item.song ?: s.song
    val feedPlayer = feedPool?.players?.get(s.id)
    val pager = rememberPagerState(pageCount = { slides.size.coerceAtLeast(1) })
    // The player reports the true displayed frame size (including rotation) once
    // known. Before playback, the loaded poster/frame's aspect is the best truth
    // (a sideways clip's stored width/height can describe the raw coded frame);
    // the stored media-row size is only the last fallback.
    var liveVideoAspects by remember(s.id) { mutableStateOf<Map<String, Float>>(emptyMap()) }
    var posterAspects by remember(s.id) { mutableStateOf<Map<String, Float>>(emptyMap()) }
    val range = remember(s.startedAtSec, s.durationSec, s.endedAtSec) {
        timeRange(s.startedAtSec, s.endedAtOrFallbackSec)
    }
    val sharedAt = remember(s.sharedAtSec, s.startedAtSec, s.durationSec, s.endedAtSec) {
        s.sharedAtSec ?: s.endedAtOrFallbackSec
    }
    val sharedLabel = remember(sharedAt) { relativeTime(sharedAt) }
    var showPeople by remember(s.id) { mutableStateOf(false) }
    var showKudos by remember(s.id) { mutableStateOf(false) }

    // Remember what the server said when this card's numbers arrived, so a local
    // toggle moves the count from that base instead of double counting. Keyed on the
    // kudos figures, not the whole item: the media pass re-emits the same card with
    // patched URLs, and re-reading myKudos there made an optimistic tap look
    // already-counted, so the number visibly dropped by one until the next refresh.
    val serverGiven = remember(s.id, s.kudosCount, item.kudosUsers.size) { s.id in repo.myKudos.value }
    val count = (s.kudosCount + (if (given) 1 else 0) - (if (serverGiven) 1 else 0)).coerceAtLeast(0)

    Column(modifier.fillMaxWidth()) {
        // Photo posts put the author above the picture on the ink background;
        // video posts keep the author overlaid on the footage.
        if (isPhotoPost) {
            AuthorHeader(
                item = item,
                s = s,
                onProfile = onProfile,
                showMenu = showMenu,
                modifier = Modifier
                    .background(LatentColors.Ink)
                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            )
        }
        // poster
        // Poster card: 4:5 (height = 1.25 x width), matching the native feed.
        // Portrait media fills it centre-cropped. A landscape slide is fitted whole
        // at full card width on a black card, centred vertically with black space
        // above and below it for the author row and the stamp. Each carousel page
        // owns its own stage inside this fixed card, so mixed portrait/landscape
        // slides never resize the pager mid-swipe.
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(FEED_CARD_ASPECT)
                .clip(RoundedCornerShape(16.dp))
                .background(posterBrush),
        ) {
            DoubleTapLikeOverlay(
                liked = given,
                onLike = {
                    if (!repo.myKudos.value.contains(s.id)) {
                        scope.launch { repo.toggleKudos(s.id) }
                    }
                },
                onTap = onOpen,
            ) {
                Box(Modifier.fillMaxSize()) {
                    // Every slide of the post (timelapse, then added photos), swiped
                    // sideways. A single-slide post draws the same way with no pager chrome.
                    // Feed autoplay plays the first clip only while its slide is showing;
                    // the layout never changes between the still and the moving picture.
                    if (slides.size > 1) {
                        HorizontalPager(
                            state = pager,
                            modifier = Modifier.fillMaxSize(),
                            key = { slides[it].key },
                        ) { page ->
                            val slide = slides[page]
                            FeedSlideStage(
                                slide = slide,
                                play = autoPlay && page == firstVideo && pager.currentPage == page,
                                muted = muted,
                                placeholder = posterBrush,
                                liveVideoAspect = liveVideoAspects[slide.key],
                                posterAspect = posterAspects[slide.key],
                                onVideoAspect = { aspect ->
                                    if (liveVideoAspects[slide.key] != aspect) {
                                        liveVideoAspects = liveVideoAspects + (slide.key to aspect)
                                    }
                                },
                                onPosterAspect = { aspect ->
                                    if (posterAspects[slide.key] != aspect) {
                                        posterAspects = posterAspects + (slide.key to aspect)
                                    }
                                },
                                feedPool = feedPool,
                                feedPlayer = if (page == firstVideo && pager.currentPage == page) feedPlayer else null,
                                feedId = s.id,
                                posterOverlay = posterOverlay,
                            )
                        }
                    } else if (slides.isNotEmpty()) {
                        val slide = slides[0]
                        FeedSlideStage(
                            slide = slide,
                            play = autoPlay && firstVideo == 0,
                            muted = muted,
                            placeholder = posterBrush,
                            liveVideoAspect = liveVideoAspects[slide.key],
                            posterAspect = posterAspects[slide.key],
                            onVideoAspect = { aspect ->
                                if (liveVideoAspects[slide.key] != aspect) {
                                    liveVideoAspects = liveVideoAspects + (slide.key to aspect)
                                }
                            },
                            onPosterAspect = { aspect ->
                                if (posterAspects[slide.key] != aspect) {
                                    posterAspects = posterAspects + (slide.key to aspect)
                                }
                            },
                            feedPool = feedPool,
                            feedPlayer = if (firstVideo == 0) feedPlayer else null,
                            feedId = s.id,
                            posterOverlay = posterOverlay,
                        )
                    }
                    if (slides.size > 1) {
                        if (pager.currentPage > 0) {
                            CarouselArrow(
                                forward = false,
                                modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp),
                            ) { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
                        }
                        if (pager.currentPage < slides.lastIndex) {
                            CarouselArrow(
                                forward = true,
                                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp),
                            ) { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }
                        }
                    }
                    // The author rides on the footage itself for video posts (and carousels):
                    // face, name, song and overflow menu over a soft top scrim. Photo posts
                    // draw the same header above the media instead.
                    if (!isPhotoPost) {
                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(124.dp)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent)
                                    )
                                ),
                        )
                        AuthorHeader(
                            item = item,
                            s = s,
                            onProfile = onProfile,
                            showMenu = showMenu,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(start = 12.dp, end = 4.dp, top = 8.dp),
                        )
                    }

                    // Stamp: the post owns this. A post with layout flags is drawn exactly
                    // as asked (label / duration / time range, a multi-focus card, or
                    // nothing at all when the stamp is hidden or already part of the clip);
                    // an older post with no format data keeps the legacy stamp.
                    // The stamp rides on the first slide and fades away as the pager leaves it.
                    val plan = stampPlan(s)
                    val stampModifier = Modifier
                        .align(Alignment.BottomStart)
                        .graphicsLayer { alpha = slideOneVisibility(pager.currentPage, pager.currentPageOffsetFraction) }
                        .padding(16.dp)
                    when {
                        plan.multiFocus -> FocusStamp(s, authorStyles, stampModifier)
                        !plan.visible -> Unit
                        else -> PostStamp(
                            tag = s.tag,
                            tagColor = serverTint?.let(::Color) ?: s.tag?.takeIf(String::isNotBlank)?.let(LatentTagPalette::forTag),
                            durationSec = s.durationSec,
                            range = range,
                            showFocus = plan.showFocus,
                            showDuration = plan.showDuration,
                            showTime = plan.showTime,
                            modifier = stampModifier,
                        )
                    }
                    // Mute toggle bottom-right (photos only when the post has a song).
                    // In the feed the card owns local state; the session detail screen
                    // wires it to the clip and song players.
                    if (!isPhotoPost || track != null) {
                        Box(
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    if (onToggleMute != null) onToggleMute() else localMuted = !localMuted
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.38f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = if (muted) "Unmute" else "Mute",
                                    tint = LatentColors.Paper,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }
                } // inner media Box
            } // DoubleTapLikeOverlay
        }

        if (slides.size > 1) {
            PageDots(count = slides.size, current = pager.currentPage, Modifier.padding(top = 10.dp))
        }
        // actions
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            // 44dp touch targets for two 22–24dp glyphs; the row is pulled 10dp left
            // so the heart keeps the same optical left edge as the poster above it.
            Row(
                Modifier.fillMaxWidth().offset(x = (-10).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KudosHeart(given = given) {
                    scope.launch { repo.toggleKudos(s.id) }
                }
                Text("$count", style = LatentTypography.sans, color = LatentColors.Paper)
                Spacer(Modifier.width(14.dp))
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
                        modifier = Modifier.size(20.dp),
                    )
                }
                if (s.commentCount > 0) {
                    Text("${s.commentCount}", style = LatentTypography.sans, color = LatentColors.Paper)
                }
                if (s.taggedPeople.isNotEmpty()) {
                    Spacer(Modifier.width(14.dp))
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClickLabel = "In this post") { showPeople = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.Person,
                            contentDescription = "In this post",
                            tint = LatentColors.Paper,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Text("${s.taggedPeople.size}", style = LatentTypography.sans, color = LatentColors.Paper)
                }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { shareSession(context, item) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.Send,
                        contentDescription = "Share",
                        tint = LatentColors.Paper,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (item.kudosUsers.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                KudosRow(
                    item.kudosUsers,
                    avatars = item.kudosUsers.indices.map { item.kudosers.getOrNull(it)?.avatarUrl },
                    total = maxOf(count, item.kudosUsers.size),
                    onClick = { showKudos = true },
                )
            }
            Spacer(Modifier.height(10.dp))
            // One line, the way iOS writes it: first name in semibold then the
            // caption in regular ("RJ  Interview prep"). Falls back to the tag.
            // The name opens the author's profile and @mentions open theirs.
            val note = s.note?.takeIf(String::isNotBlank)
            val first = item.author.displayName.substringBefore(' ').ifBlank { item.author.handle }
            if (note != null) {
                val openAuthor: (() -> Unit)? = onProfile
                    ?.takeIf { item.author.handle.isNotBlank() }
                    ?.let { f -> { f(item.author.handle) } }
                MentionText(
                    text = note,
                    leadingName = first,
                    onLeadingNameClick = openAuthor,
                    onProfile = onProfile,
                    style = LatentTypography.sans.copy(fontSize = 14.sp),
                    color = LatentColors.Paper,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    s.tag?.takeIf(String::isNotBlank) ?: Copy.UNTAGGED,
                    style = LatentTypography.sans.copy(fontSize = 14.sp),
                    color = LatentColors.Paper,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                sharedLabel,
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Text3,
            )
        }
    }
    if (showPeople) {
        InThisPostSheet(
            people = s.taggedPeople,
            onDismiss = { showPeople = false },
            onPerson = onProfile?.let { f ->
                { handle: String ->
                    showPeople = false
                    f(handle)
                }
            },
        )
    }
    if (showKudos) {
        KudosSheet(
            sessionId = s.id,
            onDismiss = { showKudos = false },
            onProfile = onProfile?.let { f ->
                { handle: String ->
                    showKudos = false
                    f(handle)
                }
            },
        )
    }
}

/**
 * The author row shared by photo posts (above the media on ink) and video posts
 * (overlaid on the top scrim): avatar, name, attached song and the overflow menu.
 */
@Composable
private fun AuthorHeader(
    item: FeedItem,
    s: Session,
    onProfile: ((String) -> Unit)?,
    showMenu: Boolean,
    modifier: Modifier = Modifier,
) {
    val repo = SocialRepository.shared
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val track = item.song ?: s.song
    val song = listOfNotNull(
        track?.artist?.takeIf(String::isNotBlank),
        track?.title?.takeIf(String::isNotBlank),
    ).joinToString(" · ")
    val openProfile = onProfile?.takeIf { item.author.handle.isNotBlank() }
        ?.let { f -> { f(item.author.handle) } }
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .then(if (openProfile != null) Modifier.clickable(onClick = openProfile) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(item.author.avatarUrl, item.author.displayName.ifBlank { item.author.handle }, 32.dp)
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.author.displayName.ifBlank { "@${item.author.handle}" },
                    style = LatentTypography.sansSemibold.copy(shadow = PosterTextShadow),
                    color = LatentColors.Paper,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (song.isNotBlank()) {
                    Text(
                        "♪ $song",
                        style = LatentTypography.sans.copy(fontSize = 13.sp, shadow = PosterTextShadow),
                        color = LatentColors.Paper.copy(alpha = 0.9f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (showMenu) {
            // Own posts delete; friends' posts share or open the profile. We have no
            // report/block endpoint, so those rows stay absent rather than dead.
            var menu by remember { mutableStateOf(false) }
            Box {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { menu = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.MoreHoriz,
                        contentDescription = "More",
                        tint = LatentColors.Text2,
                        modifier = Modifier.size(20.dp),
                    )
                }
                DropdownMenu(
                    expanded = menu,
                    onDismissRequest = { menu = false },
                    containerColor = LatentColors.Control,
                ) {
                    if (repo.isMine(item)) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Delete post",
                                    style = LatentTypography.sans,
                                    color = LatentColors.Recording,
                                )
                            },
                            onClick = {
                                menu = false
                                scope.launch {
                                    SessionRepository(AppDatabase.instance)
                                        .moveToRecentlyDeleted(listOf(s.id))
                                    SocialRepository.shared.hideRemote(s.id)
                                    // The feed reads its own rows, so poke it after the write.
                                    SocialRepository.shared.poke()
                                }
                            },
                        )
                    } else {
                        if (openProfile != null) {
                            DropdownMenuItem(
                                text = {
                                    Text("View profile", style = LatentTypography.sans, color = LatentColors.Paper)
                                },
                                onClick = {
                                    menu = false
                                    openProfile()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Text("Share post", style = LatentTypography.sans, color = LatentColors.Paper)
                            },
                            onClick = {
                                menu = false
                                shareSession(context, item)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Hands a plain-text summary to the system share sheet; never invents a URL. */
private fun shareSession(context: Context, item: FeedItem) {
    val s = item.session
    val who = item.author.displayName.ifBlank { "@${item.author.handle}" }
    val tag = s.tag?.takeIf(String::isNotBlank) ?: Copy.UNTAGGED
    val text = buildString {
        append("$who on Latent · $tag · ${formatDuration(s.durationSec)}")
        s.note?.takeIf(String::isNotBlank)?.let { append("\n$it") }
    }
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, "Share post")) }
}

/** "Kudos from Shlok", "Kudos from Shlok and 1 other", "Kudos from Shlok and 12 others". */
internal fun kudosLine(first: String, total: Int): String {
    val others = total - 1
    return if (others <= 0) "Kudos from $first"
    else "Kudos from $first and $others ${if (others == 1) "other" else "others"}"
}

/**
 * How much of slide one is on screen, 1 while it is settled and 0 once the
 * pager is a full page away: the stamp's alpha, so it belongs to the first slide.
 */
internal fun slideOneVisibility(currentPage: Int, offsetFraction: Float): Float =
    (1f - kotlin.math.abs(currentPage + offsetFraction)).coerceIn(0f, 1f)

/**
 * Width/height of the post card media box: 4:5, i.e. 1.25x as tall as it is
 * wide, matching the native feed card so the engagement row below stays in view.
 */
internal const val FEED_CARD_ASPECT = 4f / 5f

/** Portrait slides fill the 4:5 card and are centre-cropped. */
internal const val FEED_PORTRAIT_ASPECT = FEED_CARD_ASPECT

/** Until a landscape frame's true aspect is known, assume a 16:9 video. */
internal const val FEED_LANDSCAPE_FALLBACK_ASPECT = 16f / 9f

/** Edge-fade strength over a portrait slide: enough for text, never a dark band. */
internal const val FEED_PORTRAIT_VIGNETTE_ALPHA = 0.14f

/** Edge-fade strength over a letterboxed landscape slide: barely there. */
internal const val FEED_LANDSCAPE_VIGNETTE_ALPHA = 0.08f

/** Which darkening layers sit over a slide in the card. */
internal data class FeedOverlayPlan(
    val bottomScrim: Boolean,
    val vignetteAlpha: Float,
)

/**
 * Portrait slides carry the header and stamp over the picture, so they keep the
 * bottom scrim and a soft vignette. Landscape video is letterboxed on black:
 * the header and stamp already sit in the black bars, so the picture gets no
 * bottom band and only the lightest edge fade, as on the native card.
 */
internal fun feedOverlayPlan(landscape: Boolean): FeedOverlayPlan =
    if (landscape) {
        FeedOverlayPlan(bottomScrim = false, vignetteAlpha = FEED_LANDSCAPE_VIGNETTE_ALPHA)
    } else {
        FeedOverlayPlan(bottomScrim = true, vignetteAlpha = FEED_PORTRAIT_VIGNETTE_ALPHA)
    }

/** Width/height of a media row's stored size, or null when it did not record one. */
internal fun storedMediaAspect(width: Int?, height: Int?): Float? {
    val w = width ?: return null
    val h = height ?: return null
    if (w <= 0 || h <= 0) return null
    val aspect = w.toFloat() / h.toFloat()
    return aspect.takeIf { it.isFinite() && it > 0f }
}

internal fun feedStoredAspect(slide: CardSlide?): Float? =
    slide?.let { storedMediaAspect(it.width, it.height) }

/**
 * Picks the aspect a feed card should use: decoded playback wins, then the
 * loaded poster/frame (available before playback), then the stored row size.
 */
internal fun feedMediaAspect(
    liveVideoAspect: Float?,
    posterAspect: Float?,
    storedAspect: Float?,
): Float? = listOf(liveVideoAspect, posterAspect, storedAspect).firstOrNull { aspect ->
    aspect != null && aspect.isFinite() && aspect > 0f
}

/**
 * How a feed card draws its current slide. Landscape media fits whole at full
 * card width at its true aspect (falling back to 16:9 until known), centred in
 * the 4:5 card; portrait media fills the 4:5 box centre-cropped.
 */
internal data class FeedMediaFit(
    val landscape: Boolean,
    val aspect: Float,
)

internal fun feedMediaFit(aspect: Float?, landscapeHint: Boolean = false): FeedMediaFit {
    val known = aspect?.takeIf { it.isFinite() && it > 0f }
    val landscape = known?.let { it > 1f } ?: landscapeHint
    val fitted = when {
        !landscape -> FEED_PORTRAIT_ASPECT
        known != null && known > 1f -> known
        else -> FEED_LANDSCAPE_FALLBACK_ASPECT
    }
    return FeedMediaFit(landscape = landscape, aspect = fitted)
}

/** One page of the card's media: a clip (with its poster) or a photo. */
internal data class CardSlide(
    val key: String,
    /** Coil model for the still: a URL or a local File. */
    val poster: Any?,
    /** The clip to play, as a URI string, for a video slide. */
    val video: String?,
    val kind: PostMedia.Kind,
    val width: Int? = null,
    val height: Int? = null,
)

/**
 * The slides a card shows. Remote posts carry every `media` row in order; a post
 * without them (device-local, or before the media pass lands) is one slide built
 * from its clip and poster, as the card has always drawn it.
 */
internal fun cardSlides(s: Session, localThumb: File?): List<CardSlide> {
    val localVideo = s.videoLocalPath?.takeIf { File(it).exists() }?.let { "file://" + File(it).absolutePath }
    if (s.media.isNotEmpty()) {
        var usedLocal = false
        return s.media.mapIndexed { i, m ->
            val video = if (m.isVideo) {
                // Your own clip plays from disk when it is still there.
                (if (!usedLocal && localVideo != null) localVideo.also { usedLocal = true } else null) ?: m.url
            } else null
            CardSlide(
                // Page one keeps the poster's long-standing cache key.
                key = if (i == 0) "thumb-" + s.id else "media-" + m.id.ifBlank { "${s.id}-$i" },
                poster = if (m.isVideo) m.thumbnailUrl ?: (if (i == 0) localThumb else null)
                else m.url ?: m.thumbnailUrl,
                video = video,
                kind = m.kind,
                width = m.width,
                height = m.height,
            )
        }
    }
    val video = localVideo ?: s.videoRemoteUrl
    return listOf(
        CardSlide(
            key = "thumb-" + s.id,
            poster = s.thumbnailRemoteUrl ?: localThumb,
            video = video,
            kind = if (video != null) PostMedia.Kind.Video else PostMedia.Kind.Image,
        ),
    )
}

/** A post is a photo post only when it is a single still slide; carousels page. */
internal fun isPhotoPostSlides(slides: List<CardSlide>): Boolean =
    slides.size == 1 && slides[0].kind == PostMedia.Kind.Image

/**
 * One slide inside the fixed 4:5 card. Portrait media fills the page and is
 * centre-cropped; landscape media sits in a centred true-aspect rect at full
 * card width on black. The rect is computed from the slide's own decoded /
 * poster / stored aspect, so each carousel page fits independently.
 */
@Composable
private fun FeedSlideStage(
    slide: CardSlide,
    play: Boolean,
    muted: Boolean,
    placeholder: Brush,
    liveVideoAspect: Float?,
    posterAspect: Float?,
    onVideoAspect: (Float) -> Unit,
    onPosterAspect: (Float) -> Unit,
    feedPool: FeedVideoPool?,
    feedPlayer: ExoPlayer?,
    feedId: String?,
    posterOverlay: (@Composable BoxScope.() -> Unit)? = null,
) {
    val fit = feedMediaFit(
        feedMediaAspect(
            liveVideoAspect = liveVideoAspect,
            posterAspect = posterAspect,
            storedAspect = feedStoredAspect(slide),
        )
    )
    Box(
        Modifier
            .fillMaxSize()
            .background(if (fit.landscape) Color.Black else Color.Transparent),
    ) {
        Box(
            Modifier
                .then(
                    if (fit.landscape) {
                        Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth()
                            .aspectRatio(fit.aspect)
                    } else {
                        Modifier.fillMaxSize()
                    }
                )
                .background(if (fit.landscape) Color.Black else Color.Transparent),
        ) {
            SlideMedia(
                slide = slide,
                play = play,
                muted = muted,
                placeholder = placeholder,
                fit = fit.landscape,
                onVideoAspect = onVideoAspect,
                onPosterAspect = onPosterAspect,
                feedPool = feedPool,
                feedPlayer = feedPlayer,
                feedId = feedId,
            )
            // Portrait media sits under the header and stamp, so a soft floor
            // keeps the serif duration legible. Landscape media is letterboxed:
            // those overlays live in the black bars, so the picture stays clean.
            val overlay = feedOverlayPlan(fit.landscape)
            if (overlay.bottomScrim) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(PosterScrim)
                )
            }
            // Subtle vignette over the footage, still or moving: the edges fall
            // away while the middle stays clear. Lighter on landscape so the clip
            // is not dimmed like the old heavy vignette. Drawn after the player
            // and before posterOverlay, so it also sits under the comment bubbles
            // in session detail.
            if (overlay.vignetteAlpha > 0f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            if (fit.landscape) PosterVignetteLandscape else PosterVignette
                        )
                )
            }
            if (posterOverlay != null) {
                posterOverlay()
            }
        }
    }
}

/**
 * A slide's picture. Portrait media fills the 4:5 card with a centre crop;
 * landscape media is contained in its true-aspect rect (the poster and the
 * player alike use fit, never crop) while the card keeps a black backdrop.
 */
@Composable
private fun SlideMedia(
    slide: CardSlide,
    play: Boolean,
    muted: Boolean,
    placeholder: Brush,
    fit: Boolean = false,
    onVideoAspect: ((Float) -> Unit)? = null,
    onPosterAspect: ((Float) -> Unit)? = null,
    feedPool: FeedVideoPool? = null,
    feedPlayer: ExoPlayer? = null,
    feedId: String? = null,
) {
    // Stable cache key: the signed URL's query changes every 10 minutes, so
    // keying on the URL made Coil re-download every poster on every refresh.
    // Same slide → same key → disk cache hit, instant poster.
    val ctx = coil3.compose.LocalPlatformContext.current
    val latestOnPosterAspect = rememberUpdatedState(onPosterAspect)
    val posterReq = slide.poster?.let { poster ->
        remember(poster, slide.key) {
            ImageRequest.Builder(ctx)
                .data(poster)
                .memoryCacheKey(slide.key)
                .diskCacheKey(slide.key)
                .crossfade(true)
                .build()
        }
    }
    val fallbackFrame = rememberLocalVideoFrame(
        source = if (slide.poster == null) slide.video else null,
        cacheKey = "slide-cover-" + slide.key,
    )
    LaunchedEffect(fallbackFrame) {
        val frame = fallbackFrame ?: return@LaunchedEffect
        if (frame.width > 0 && frame.height > 0) {
            val aspect = frame.width.toFloat() / frame.height.toFloat()
            if (aspect.isFinite() && aspect > 0f) {
                latestOnPosterAspect.value?.invoke(aspect)
            }
        }
    }
    val cover: @Composable (Boolean) -> Unit = { fitted ->
        val scale = if (fitted) ContentScale.Fit else ContentScale.Crop
        when {
            posterReq != null -> AsyncImage(
                model = posterReq,
                contentDescription = null,
                contentScale = scale,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { state ->
                    val image = state.result.image
                    if (image.width > 0 && image.height > 0) {
                        val aspect = image.width.toFloat() / image.height.toFloat()
                        if (aspect.isFinite() && aspect > 0f) {
                            latestOnPosterAspect.value?.invoke(aspect)
                        }
                    }
                },
            )
            fallbackFrame != null -> Image(
                bitmap = fallbackFrame,
                contentDescription = null,
                contentScale = scale,
                modifier = Modifier.fillMaxSize(),
            )
            // Keep the card's own wash above the player while a local frame decodes.
            else -> Box(Modifier.fillMaxSize().background(placeholder))
        }
    }
    val videoUri = slide.video
    when {
        videoUri != null && feedPool != null && feedPlayer != null && feedId != null -> {
            FeedVideoSurface(
                pool = feedPool,
                id = feedId,
                player = feedPlayer,
                uri = android.net.Uri.parse(videoUri),
                playing = play,
                muted = muted,
                modifier = Modifier.fillMaxSize(),
                fitHint = fit,
                autoFit = false,
                onVideoAspect = onVideoAspect,
                cover = cover,
            )
        }
        // Feed cards only use the shared pool; a missing entry stays on its poster.
        feedPool != null -> cover(fit)
        play && videoUri != null -> {
            com.blatant.latent.feature.session.VideoSurface(
                uri = android.net.Uri.parse(videoUri),
                muted = muted,
                modifier = Modifier.fillMaxSize(),
                fitHint = fit,
                autoFit = false,
                onVideoAspect = onVideoAspect,
                cover = cover,
            )
        }
        else -> cover(fit)
    }
}

/** The round < > buttons over a carousel. */
@Composable
private fun CarouselArrow(forward: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(role = Role.Button, onClickLabel = if (forward) "Next" else "Previous", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (forward) Icons.AutoMirrored.Rounded.KeyboardArrowRight else Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
            contentDescription = if (forward) "Next" else "Previous",
            tint = LatentColors.Paper,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** The page dots under a carousel card: the showing slide in paper, the rest dim. */
@Composable
private fun PageDots(count: Int, current: Int, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { i ->
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (i == current) LatentColors.Paper else LatentColors.Text3.copy(alpha = 0.6f)),
            )
        }
    }
}

/** Small overlapping faces plus "Kudos from Shlok and 7 others". */
@Composable
private fun KudosRow(
    names: List<String>,
    avatars: List<String?>,
    total: Int,
    onClick: (() -> Unit)? = null,
) {
    val clickModifier = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
    } else {
        Modifier
    }
    Row(
        Modifier.then(clickModifier).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width((18 + 11 * (names.take(3).size - 1)).dp).height(18.dp)) {
            names.take(3).forEachIndexed { i, n ->
                Avatar(
                    avatars.getOrNull(i),
                    n,
                    18.dp,
                    Modifier
                        .offset(x = (11 * i).dp)
                        .border(1.5.dp, LatentColors.Ink, CircleShape),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            kudosLine(names.first(), total),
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
            if (given) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = if (given) "Remove kudos" else "Give kudos",
            tint = if (given) LatentColors.Accent else LatentColors.Paper,
            modifier = Modifier.size(20.dp).scale(scale.value),
        )
    }
}

/**
 * The soft bottom scrim behind the stamp and mute control on portrait media:
 * transparent over the top 60% of the picture, falling to ~55% black at the
 * bottom edge. Allocated once and shared by photo and video cards alike.
 * Landscape media skips it (see [feedOverlayPlan]).
 */
private val PosterScrim = Brush.verticalGradient(
    0.6f to Color.Transparent,
    1f to Color.Black.copy(alpha = 0.55f),
)

/**
 * A subtle edge fade for portrait footage. Transparent through the middle so
 * the clip is never dimmed where you are looking, falling to a light 14% black
 * at the borders (the old 30% read as a dark frame). Shared by every card, like
 * [PosterScrim].
 */
private val PosterVignette = Brush.radialGradient(
    0.68f to Color.Transparent,
    1f to Color.Black.copy(alpha = FEED_PORTRAIT_VIGNETTE_ALPHA),
)

/**
 * The landscape letterbox vignette: only the outermost edge softens, to 8%
 * black, so a landscape clip keeps its native brightness and contrast.
 */
private val PosterVignetteLandscape = Brush.radialGradient(
    0.78f to Color.Transparent,
    1f to Color.Black.copy(alpha = FEED_LANDSCAPE_VIGNETTE_ALPHA),
)

/** A warm, tag-tinted stand-in while the poster loads or when there is none. */
private fun posterGradient(tint: Color): Brush {
    return Brush.linearGradient(
        listOf(
            lerpColor(LatentColors.Control, tint, 0.28f),
            Color(0xFF2A2320),
            LatentColors.Surface,
        )
    )
}

/**
 * A poster built from the six colours the backend sampled from the clip. The
 * first and last are pulled toward the app's ink so overlaid text keeps its
 * contrast, and the middle one is used as-is: the result reads like a soft
 * blur of the video rather than a flat placeholder.
 */
private fun paletteGradient(colors: List<Int>): Brush {
    val sampled = colors.map { Color(it) }
    // Pulled well toward the ink: a clip's brightest sample (a lamp, a screen)
    // should tint the poster, not become it — overlaying text has to stay legible.
    val top = lerpColor(LatentColors.Control, sampled.first(), 0.34f)
    val middle = lerpColor(LatentColors.Control, sampled[sampled.size / 2], 0.55f)
    val bottom = lerpColor(LatentColors.Surface, sampled.last(), 0.30f)
    return Brush.linearGradient(listOf(top, middle, bottom))
}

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
