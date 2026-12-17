package com.blatant.latent.feature.session

import android.net.Uri
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.navigation.NavHostController
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.ui.BackChevron
import com.blatant.latent.core.ui.BackChevronEdgeInset
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.FeedComment
import com.blatant.latent.data.FeedItem
import com.blatant.latent.data.SocialRepository
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.remote.Supabase
import io.github.jan.supabase.auth.auth
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.feature.home.Avatar
import com.blatant.latent.feature.home.SessionCard
import com.blatant.latent.feature.home.relativeShortTime
import com.blatant.latent.ui.Copy
import com.blatant.latent.ui.Routes
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

/**
 * One session up close: the same card as the feed, nearly edge to edge, with the
 * timelapse playable in place and the conversation underneath.
 */
@Composable
fun SessionDetailScreen(nav: NavHostController, sessionId: String) {
    val repo = SocialRepository.shared
    // Boxed so "still looking" (nothing emitted yet) is not the same thing as
    // "gone" (the flow answered null). Both used to read as null, which left a
    // deleted or private session spinning on "Finding this session…" forever.
    // Re-keyed on retry so the whole lookup starts again.
    var attempt by remember(sessionId) { mutableIntStateOf(0) }
    val found by remember(sessionId, attempt) { repo.feedItem(sessionId) }
        .collectAsStateWithLifecycle(initialValue = null)
    // loading / failed / empty are three different answers: only "empty" gets the copy
    val comments by remember(sessionId) { repo.comments(sessionId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val signedIn = rememberSignedIn() == true
    var showComments by remember(sessionId) { mutableStateOf(false) }
    var replyTo by remember(sessionId) { mutableStateOf<FeedComment?>(null) }
    // Sharing goes through the editor, which builds a story for the session's
    // owner. On someone else's post there is nothing honest to share, so the
    // glyph is absent rather than opening an editor that fabricates a 00:00 story.
    val myId = if (Supabase.enabled) runCatching { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull() else null
    val item = found?.item
    val authorName = item?.author?.let { a ->
        a.displayName.substringBefore(' ').ifBlank { a.handle }
    }
    // Ownership must not wait for the network. A row that exists on this phone is
    // yours, and that is a local database read — gating the ⋯ on `item` made the
    // menu appear seconds late, after the remote fetch answered.
    var localMine by remember(sessionId) { mutableStateOf(false) }
    LaunchedEffect(sessionId) {
        localMine = runCatching {
            SessionRepository(AppDatabase.instance).get(sessionId) != null
        }.getOrDefault(false)
    }
    val mine = localMine || item?.author?.id == myId || item?.author?.id == "me"
    val share: (() -> Unit)? = if (mine) ({ nav.navigate(Routes.edit(sessionId)) }) else null
    // Deleting lives here because your own posts are private by default and never
    // appear in the feed, where the card menu offers it.
    val delete: (() -> Unit)? = if (mine) ({
        scope.launch {
            SessionRepository(AppDatabase.instance).moveToRecentlyDeleted(listOf(sessionId))
            SocialRepository.shared.hideRemote(sessionId)
            SocialRepository.shared.poke()
            nav.popBackStack()
        }
    }) else null

    Box(Modifier.fillMaxSize().background(LatentColors.Ink)) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            TopBar(
                onBack = { nav.popBackStack() },
                onShare = share,
                onDelete = delete,
            )
        LazyColumn(Modifier.weight(1f), state = listState) {
            item(key = "card") {
                val box = found
                when {
                    box == null || !box.loaded -> Text(
                        "Finding this session…",
                        style = LatentTypography.mono,
                        color = LatentColors.Text3,
                        modifier = Modifier.padding(24.dp),
                    )
                    box.item == null -> Column(Modifier.padding(24.dp)) {
                        Text(
                            if (box.failed) Copy.COULDNT_REACH
                            else "This session isn't available. It may have been deleted.",
                            style = LatentTypography.sans,
                            color = LatentColors.Text2,
                        )
                        if (box.failed) {
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = { attempt++ },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = LatentColors.Accent,
                                    contentColor = LatentColors.OnAccent,
                                ),
                            ) {
                                Text(Copy.TRY_AGAIN, style = LatentTypography.sansSemibold)
                            }
                        }
                    }
                    else -> DetailCard(
                        item = box.item,
                        comments = comments?.items.orEmpty(),
                        onComments = { showComments = true },
                        onProfile = { h -> nav.navigate(Routes.friend(h)) },
                    )
                }
            }
            item(key = "comments-header") {
                Text(
                    "COMMENTS",
                    style = LatentTypography.mono.copy(fontSize = 11.sp),
                    color = LatentColors.Text3,
                    modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 8.dp),
                )
            }
            val loaded = comments?.items
            when {
                comments == null -> item(key = "comments-loading") {
                    Text(
                        "Loading comments…",
                        style = LatentTypography.mono,
                        color = LatentColors.Text3,
                        modifier = Modifier.padding(start = 20.dp, bottom = 8.dp),
                    )
                }
                comments?.failed == true && loaded.isNullOrEmpty() -> item(key = "comments-failed") {
                    // Never invite someone to be "first" when the truth is we
                    // couldn't load the thread.
                    Text(
                        "Couldn't load comments.",
                        style = LatentTypography.sans.copy(fontSize = 14.sp),
                        color = LatentColors.Text2,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
                comments?.loaded == true && loaded?.isEmpty() == true -> item(key = "no-comments") {
                    Text(
                        if (signedIn) "No comments yet. Say something kind."
                        else "Comments appear here once you sign in.",
                        style = LatentTypography.sans.copy(fontSize = 14.sp),
                        // Readable body copy: Text3 is ~3.6:1 on Ink.
                        color = LatentColors.Text2,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
            }
            items(loaded.orEmpty(), key = { it.id }) { c ->
                CommentListItem(
                    c = c,
                    onToggleLike = {
                        when {
                            !Supabase.enabled -> Unit
                            !signedIn -> AuthPrompt.show()
                            else -> scope.launch { repo.toggleCommentKudos(c.id) }
                        }
                    },
                    onReply = { replyTo = c },
                    onProfile = { h -> nav.navigate(Routes.friend(h)) },
                )
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
        CommentComposer(
            recipientName = authorName,
            replyTo = replyTo,
            onCancelReply = { replyTo = null },
            enabled = signedIn,
            canPost = Supabase.enabled,
            onSignIn = { AuthPrompt.show() },
            onSend = { body, parentId -> repo.addComment(sessionId, body, parentId) },
        )
        }
        if (showComments) {
            CommentsSheet(
                sessionId = sessionId,
                recipientName = authorName,
                onDismiss = { showComments = false },
                onProfile = { h ->
                    showComments = false
                    nav.navigate(Routes.friend(h))
                },
            )
        }
    }
}

@Composable
private fun TopBar(onBack: () -> Unit, onShare: (() -> Unit)?, onDelete: (() -> Unit)?) {
    Box(
        Modifier.fillMaxWidth().padding(start = BackChevronEdgeInset, end = 16.dp, top = 8.dp, bottom = 8.dp).height(44.dp),
    ) {
        BackChevron(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart))
        Text(
            "History.",
            style = LatentTypography.serif.copy(fontSize = 32.sp, lineHeight = 36.sp),
            color = LatentColors.Paper,
            modifier = Modifier.align(Alignment.Center),
        )
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
            if (onShare != null) {
                CircleButton(onShare) {
                    Icon(Icons.Rounded.IosShare, contentDescription = "Share", tint = LatentColors.Paper)
                }
            }
            if (onDelete != null) {
                var menu by remember { mutableStateOf(false) }
                if (onShare != null) Spacer(Modifier.width(8.dp))
                Box {
                    CircleButton({ menu = true }) {
                        Icon(Icons.Rounded.MoreHoriz, contentDescription = "More", tint = LatentColors.Paper)
                    }
                    DropdownMenu(
                        expanded = menu,
                        onDismissRequest = { menu = false },
                        containerColor = LatentColors.Control,
                    ) {
                        DropdownMenuItem(
                            text = { Text("Delete post", style = LatentTypography.sans, color = LatentColors.Recording) },
                            onClick = { menu = false; onDelete() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CircleButton(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * The feed card, as a wide inset card. Tapping the poster swaps it for the timelapse
 * itself; we only spin up a player once you ask for one.
 */
@Composable
private fun DetailCard(
    item: FeedItem,
    comments: List<FeedComment>,
    onComments: () -> Unit,
    onProfile: (String) -> Unit,
) {
    val s = item.session
    val source: Uri? = s.videoLocalPath?.let { File(it) }?.takeIf { it.exists() }?.let(Uri::fromFile)
        ?: s.videoRemoteUrl?.let(Uri::parse)
    var playing by remember(s.id) { mutableStateOf(false) }
    // One speaker switch for songs across the app: muting here carries to the feed.
    val muted = SongMute.muted
    val resumed = rememberResumed()
    // Autoplay once a source exists (the signed URL can arrive after the first
    // paint); a tap to stop is remembered so we don't restart it behind the user.
    var stoppedByUser by remember(s.id) { mutableStateOf(false) }
    LaunchedEffect(s.id, source != null) {
        if (source != null && !stoppedByUser) playing = true
    }

    SessionCard(
        item = item,
        // Tap toggles: start the clip, tap again to stop back to the poster.
        onOpen = if (source != null) ({ playing = !playing; stoppedByUser = !playing }) else null,
        onComments = onComments,
        onProfile = onProfile,
        fullBleed = true,
        mutedState = muted,
        onToggleMute = { SongMute.toggle() },
        // The card plays the clip on its first slide itself, so a carousel's photos
        // stay swipeable and the stamp keeps riding on top of the footage.
        autoPlay = playing && source != null,
        // Single overflow lives in the History header, not duplicated on the card.
        showMenu = false,
        posterOverlay = {
            // iOS floats the newest comments over the clip as speech bubbles, so the
            // video reads as something people are reacting to. We show the two most
            // recent; the full thread is below.
            if (!playing && comments.isNotEmpty()) {
                CommentBubbles(comments.take(2), onProfile)
            }
        },
    )
    // The poster's chosen window, looping while this screen is resumed, whether or
    // not the clip is playing (and for posts with no clip at all).
    SongAudio(item.song ?: s.song, muted = muted, active = resumed, key = s.id)
}

/**
 * Player for the clip. A raw TextureView stretched a 9:16 clip into the 4:5 card.
 * A portrait clip fills the card (RESIZE_MODE_ZOOM, cropping, never distorting);
 * a sideways clip is shown whole (RESIZE_MODE_FIT) on black with bars above and
 * below, the way the iPhone shows it. The choice follows the decoded frame size,
 * rotation and pixel aspect included, so it is right even with no size metadata.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun VideoSurface(uri: Uri, muted: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val player = remember(uri) {
        // Start sooner: wait for a quarter second of buffer instead of the
        // default full second before the first frame.
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            // min, max, buffer-for-playback, buffer-after-rebuffer (ms)
            .setBufferDurationsMs(1_000, 15_000, 250, 250)
            .build()
        ExoPlayer.Builder(context).setLoadControl(loadControl).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            repeatMode = Player.REPEAT_MODE_ALL
            playWhenReady = true
            prepare()
        }
    }
    var landscape by remember(player) { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                landscape = isLandscapeFrame(
                    videoSize.width,
                    videoSize.height,
                    videoSize.unappliedRotationDegrees,
                    videoSize.pixelWidthHeightRatio,
                )
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    AndroidView(
        factory = { ctx ->
            androidx.media3.ui.PlayerView(ctx).apply {
                useController = false
                resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                // Until the first frame the poster underneath stays visible.
                setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                this.player = player
            }
        },
        update = {
            it.player = player
            player.volume = if (muted) 0f else 1f
            it.resizeMode = if (landscape) androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
            else androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            it.setBackgroundColor(if (landscape) android.graphics.Color.BLACK else android.graphics.Color.TRANSPARENT)
        },
        modifier = modifier,
    )
}

/**
 * True when a decoded frame displays wider than tall. A 90/270 degree rotation the
 * decoder left for the view swaps the sides; non-square pixels stretch the width.
 */
internal fun isLandscapeFrame(width: Int, height: Int, rotationDegrees: Int = 0, pixelRatio: Float = 1f): Boolean {
    if (width <= 0 || height <= 0) return false
    val rotated = ((rotationDegrees % 360) + 360) % 360 == 90 || ((rotationDegrees % 360) + 360) % 360 == 270
    val w = width * (if (pixelRatio > 0f) pixelRatio else 1f)
    val h = height.toFloat()
    return if (rotated) h > w else w > h
}

/**
 * The newest comments, floating over the clip the way the iPhone shows them:
 * a dark rounded card, the display name above, the words in body size. The first
 * sits higher and the second lower so they don't stack into a wall.
 */
@Composable
private fun BoxScope.CommentBubbles(comments: List<FeedComment>, onProfile: (String) -> Unit) {
    Column(
        Modifier
            .align(Alignment.TopStart)
            // clear of the author overlay that now rides on the footage
            .padding(top = 76.dp)
            .fillMaxWidth(0.94f),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        comments.forEachIndexed { i, c ->
            Row(
                Modifier
                    .padding(start = if (i == 0) 12.dp else 28.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(LatentColors.Surface.copy(alpha = 0.94f))
                    .border(1.dp, LatentColors.Border, RoundedCornerShape(22.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val commenter = c.authorHandle
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .then(
                            if (commenter.isNotBlank()) Modifier.clickable(role = Role.Button, onClickLabel = "View profile") {
                                onProfile(commenter)
                            } else Modifier
                        )
                        .border(1.5.dp, LatentColors.Accent.copy(alpha = 0.85f), CircleShape)
                        .padding(3.dp),
                ) {
                    Avatar(c.authorAvatarUrl, commentAuthorName(c), 40.dp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            commentAuthorName(c),
                            style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                            color = LatentColors.Paper,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            relativeShortTime(c.createdAtSec),
                            style = LatentTypography.sans.copy(fontSize = 11.sp),
                            color = LatentColors.Text3,
                        )
                    }
                    Text(
                        c.body.ifBlank { if (c.gifUrl != null) "GIF" else "" },
                        style = LatentTypography.sansSemibold.copy(fontSize = 16.sp, lineHeight = 21.sp),
                        color = LatentColors.Paper,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
