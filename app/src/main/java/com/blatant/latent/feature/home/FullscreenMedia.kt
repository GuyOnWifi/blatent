package com.blatant.latent.feature.home

import android.graphics.drawable.ColorDrawable
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.formatDuration
import com.blatant.latent.core.ui.DoubleTapLikeOverlay
import com.blatant.latent.data.FeedItem
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.remote.ClipCache
import com.blatant.latent.feature.session.CoveredVideo
import com.blatant.latent.feature.session.SongAudio
import com.blatant.latent.feature.session.SongMute
import com.blatant.latent.feature.session.playablePreview
import com.blatant.latent.feature.session.rememberLocalVideoFrame
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/** Default when a slide did not record its dimensions: a portrait phone video. */
private const val DEFAULT_PORTRAIT_ASPECT = 9f / 16f

/** Where the uncropped media sits inside the full-screen area, in pixels. */
internal data class FitRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

/**
 * Aspect-fit [mediaAspect] (width / height) centered inside the given area.
 * Shared by the full-screen UI and its unit test; returns an empty rect when
 * the area has no size.
 */
internal fun fitMediaRect(
    mediaAspect: Float,
    areaLeft: Float,
    areaTop: Float,
    areaWidth: Float,
    areaHeight: Float,
): FitRect {
    if (areaWidth <= 0f || areaHeight <= 0f) return FitRect(areaLeft, areaTop, 0f, 0f)
    val aspect = if (mediaAspect.isFinite() && mediaAspect > 0f) mediaAspect else DEFAULT_PORTRAIT_ASPECT
    val widthAtFullWidth = areaWidth
    val heightAtFullWidth = widthAtFullWidth / aspect
    val (width, height) = if (heightAtFullWidth <= areaHeight) {
        widthAtFullWidth to heightAtFullWidth
    } else {
        areaHeight * aspect to areaHeight
    }
    return FitRect(
        left = areaLeft + (areaWidth - width) / 2f,
        top = areaTop + (areaHeight - height) / 2f,
        width = width,
        height = height,
    )
}

/** Decoded frame aspect as displayed, honoring rotation and non-square pixels. */
internal fun mediaDisplayAspect(
    width: Int,
    height: Int,
    rotationDegrees: Int = 0,
    pixelRatio: Float = 1f,
): Float? {
    if (width <= 0 || height <= 0) return null
    val ratio = if (pixelRatio > 0f && pixelRatio.isFinite()) pixelRatio else 1f
    val raw = width * ratio / height
    if (!raw.isFinite() || raw <= 0f) return null
    val rotation = ((rotationDegrees % 360) + 360) % 360
    val display = if (rotation == 90 || rotation == 270) 1f / raw else raw
    return display.takeIf { it.isFinite() && it > 0f }
}

/**
 * Full-screen media playback laid over Home. A black dialog covers the whole
 * window (wordmark, tabs, bottom pill and feed), fades/scales in from the card,
 * and dismisses on system back or a downward swipe. Video plays its own clip
 * while the feed autoplay is paused by the caller; double tap likes, single tap
 * pauses/resumes video, and songs follow play/pause through [SongAudio].
 */
@Composable
fun FullscreenMediaOverlay(
    item: FeedItem,
    resumed: Boolean,
    onDismiss: () -> Unit,
) {
    var closing by remember { mutableStateOf(false) }
    val drag = remember { mutableFloatStateOf(0f) }
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    val scope = rememberCoroutineScope()
    val enter = remember { Animatable(0f) }
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(Unit) {
        enter.animateTo(1f, tween(220))
    }

    fun requestDismiss() {
        if (closing) return
        closing = true
        scope.launch {
            coroutineScope {
                launch { enter.animateTo(0f, tween(200)) }
                if (drag.floatValue > 1f) {
                    launch {
                        animate(
                            initialValue = drag.floatValue,
                            targetValue = rootSize.height.toFloat().coerceAtLeast(1f),
                            animationSpec = tween(200),
                        ) { value, _ -> drag.floatValue = value }
                    }
                }
            }
            latestOnDismiss()
        }
    }

    Dialog(
        onDismissRequest = { requestDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        ConfigureFullscreenWindow()
        FullscreenMediaContent(
            item = item,
            resumed = resumed,
            closing = closing,
            enter = enter.value,
            drag = drag,
            rootSize = rootSize,
            onRootSize = { rootSize = it },
            onDismissRequest = { requestDismiss() },
        )
    }
}

@Composable
private fun ConfigureFullscreenWindow() {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window
    DisposableEffect(window) {
        if (window != null) {
            window.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
            )
            window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        onDispose {}
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun FullscreenMediaContent(
    item: FeedItem,
    resumed: Boolean,
    closing: Boolean,
    enter: Float,
    drag: MutableFloatState,
    rootSize: IntSize,
    onRootSize: (IntSize) -> Unit,
    onDismissRequest: () -> Unit,
) {
    val s = item.session
    val repo = SocialRepository.shared
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current
    val mine by repo.myKudos.collectAsState()
    val given = s.id in mine
    val muted = SongMute.muted

    val thumb = remember(s.thumbnailLocalPath) { s.thumbnailLocalPath?.let(::File) }
    val slides = remember(s.id, s.media, s.videoLocalPath, s.videoRemoteUrl, s.thumbnailRemoteUrl, thumb) {
        cardSlides(s, thumb)
    }
    val slide = slides.firstOrNull()
    val videoUri = slide?.video
    val isVideo = videoUri != null
    val track = item.song ?: s.song
    val hasSong = track != null
    val songPlayable = track?.playablePreview() != null
    val showProgress = isVideo || (!isVideo && songPlayable)

    var paused by remember(s.id) { mutableStateOf(false) }
    val storedAspect = remember(s.id, slide?.key) {
        val w = slide?.width ?: 0
        val h = slide?.height ?: 0
        if (w > 0 && h > 0) w.toFloat() / h.toFloat() else null
    }
    // The decoded video size (with rotation and pixel aspect ratio applied) is
    // authoritative once ExoPlayer reports it. A video row's stored width/height
    // can misdescribe a sideways clip, so only stills start from it.
    var videoAspect by remember(s.id, slide?.key) { mutableStateOf<Float?>(null) }
    var posterAspect by remember(s.id, slide?.key) { mutableStateOf<Float?>(null) }
    val progress = remember(s.id) { mutableStateOf(0f) }

    val coilContext = coil3.compose.LocalPlatformContext.current
    val slideKey = slide?.key ?: s.id
    val slidePoster = slide?.poster
    val posterReq = slidePoster?.let { poster ->
        remember(poster, slideKey) {
            ImageRequest.Builder(coilContext)
                .data(poster)
                .memoryCacheKey(slideKey)
                .diskCacheKey(slideKey)
                .crossfade(true)
                .build()
        }
    }
    val fallbackFrame = rememberLocalVideoFrame(
        source = if (posterReq == null && isVideo) videoUri else null,
        cacheKey = "fullscreen-cover-" + (slide?.key ?: s.id),
    )
    val fallbackAspect = remember(fallbackFrame) {
        fallbackFrame?.takeIf { it.width > 0 && it.height > 0 }?.let {
            it.width.toFloat() / it.height.toFloat()
        }
    }
    val mediaAspect = videoAspect
        ?: posterAspect
        ?: fallbackAspect
        ?: (if (isVideo) DEFAULT_PORTRAIT_ASPECT else storedAspect ?: DEFAULT_PORTRAIT_ASPECT)

    val player = remember(videoUri, context) {
        if (videoUri == null) {
            null
        } else {
            runCatching {
                val loadControl = DefaultLoadControl.Builder()
                    .setBufferDurationsMs(1_000, 15_000, 250, 250)
                    .build()
                ExoPlayer.Builder(context.applicationContext)
                    .setMediaSourceFactory(ClipCache.mediaSourceFactory(context))
                    .setLoadControl(loadControl)
                    .build().apply {
                    setMediaItem(MediaItem.fromUri(videoUri))
                    repeatMode = Player.REPEAT_MODE_ALL
                    volume = 0f
                    playWhenReady = false
                }
            }.getOrNull()
        }
    }

    LaunchedEffect(player, paused, muted, resumed, closing) {
        val p = player ?: return@LaunchedEffect
        runCatching {
            p.volume = if (muted) 0f else 1f
            p.playWhenReady = resumed && !closing && !paused
        }
    }

    DisposableEffect(player) {
        if (player == null) {
            onDispose {}
        } else {
            val listener = object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    mediaDisplayAspect(
                        videoSize.width,
                        videoSize.height,
                        videoSize.unappliedRotationDegrees,
                        videoSize.pixelWidthHeightRatio,
                    )?.let { videoAspect = it }
                }
            }
            player.addListener(listener)
            val current = player.videoSize
            if (current.width > 0 && current.height > 0) {
                mediaDisplayAspect(
                    current.width,
                    current.height,
                    current.unappliedRotationDegrees,
                    current.pixelWidthHeightRatio,
                )?.let { videoAspect = it }
            }
            onDispose {
                player.removeListener(listener)
                runCatching { player.playWhenReady = false }
                runCatching { player.release() }
            }
        }
    }

    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        while (true) {
            val duration = runCatching { p.duration }.getOrDefault(0L)
            if (duration > 0L) {
                val position = runCatching { p.currentPosition }.getOrDefault(0L)
                progress.value = (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
            }
            delay(50)
        }
    }

    val songActive = resumed && !closing && (!isVideo || !paused)
    SongAudio(
        song = track,
        muted = muted,
        active = songActive,
        key = s.id,
        onProgress = if (!isVideo) {
            { positionMs: Long, durationMs: Long ->
                if (durationMs > 0L) {
                    progress.value = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                }
            }
        } else null,
    )

    val statusPad = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues()
    val navPad = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues()
    val topInsetPx = with(density) { statusPad.calculateTopPadding().toPx() }
    val bottomInsetPx = with(density) { navPad.calculateBottomPadding().toPx() }
    val progressBottomMarginDp = 20.dp
    val progressHeightDp = 3.dp
    val progressBottomMarginPx = with(density) { progressBottomMarginDp.toPx() }
    val progressHeightPx = with(density) { progressHeightDp.toPx() }
    val rootWidth = rootSize.width.toFloat()
    val rootHeight = rootSize.height.toFloat()
    val areaBottom = if (showProgress) {
        rootHeight - bottomInsetPx - progressBottomMarginPx - progressHeightPx
    } else {
        rootHeight - bottomInsetPx
    }
    val rect = fitMediaRect(
        mediaAspect = mediaAspect,
        areaLeft = 0f,
        areaTop = topInsetPx,
        areaWidth = rootWidth,
        areaHeight = (areaBottom - topInsetPx).coerceAtLeast(0f),
    )
    val isPortrait = mediaAspect < 1f
    val leftPadPx = with(density) { 16.dp.toPx() }
    val belowGapPx = with(density) { 55.dp.toPx() }
    val dismissThresholdPx = with(density) { 110.dp.toPx() }
    val navBottomDp = with(density) { bottomInsetPx.toDp() }
    val closingNow by rememberUpdatedState(closing)
    val latestDismiss by rememberUpdatedState(onDismissRequest)

    val onTap: (() -> Unit)? = if (isVideo) {
        { paused = !paused }
    } else null

    val cover: @Composable (Boolean) -> Unit = {
        when {
            posterReq != null -> AsyncImage(
                model = posterReq,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { state ->
                    val image = state.result.image
                    if (image.width > 0 && image.height > 0) {
                        val aspect = image.width.toFloat() / image.height.toFloat()
                        if (aspect.isFinite() && aspect > 0f) posterAspect = aspect
                    }
                },
            )
            fallbackFrame != null -> Image(
                bitmap = fallbackFrame,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            else -> Box(Modifier.fillMaxSize().background(LatentColors.Surface))
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { onRootSize(it) }
            .graphicsLayer {
                val clamped = enter.coerceIn(0f, 1f)
                alpha = clamped
                val scale = 0.92f + 0.08f * clamped
                scaleX = scale
                scaleY = scale
                translationY = drag.floatValue
            }
            .background(Color.Black)
            .pointerInput(s.id) {
                detectVerticalDragGestures(
                    onVerticalDrag = { change, dragAmount ->
                        if (!closingNow) {
                            change.consume()
                            drag.floatValue = (drag.floatValue + dragAmount).coerceAtLeast(0f)
                        }
                    },
                    onDragEnd = {
                        if (!closingNow) {
                            if (drag.floatValue > dismissThresholdPx) {
                                latestDismiss()
                            } else if (drag.floatValue > 0f) {
                                scope.launch {
                                    animate(
                                        initialValue = drag.floatValue,
                                        targetValue = 0f,
                                        animationSpec = tween(180),
                                    ) { value, _ -> drag.floatValue = value }
                                }
                            }
                        }
                    },
                    onDragCancel = {
                        if (!closingNow && drag.floatValue > 0f) {
                            scope.launch {
                                animate(
                                    initialValue = drag.floatValue,
                                    targetValue = 0f,
                                    animationSpec = tween(180),
                                ) { value, _ -> drag.floatValue = value }
                            }
                        }
                    },
                )
            },
    ) {
        if (rootSize.width > 0 && rootSize.height > 0 && rect.width > 0f && rect.height > 0f) {
            val mediaShape = if (isPortrait) RoundedCornerShape(17.dp) else RectangleShape
            Box(
                Modifier
                    .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                    .size(
                        width = with(density) { rect.width.toDp() },
                        height = with(density) { rect.height.toDp() },
                    )
                    .clip(mediaShape),
            ) {
                DoubleTapLikeOverlay(
                    liked = given,
                    onLike = {
                        if (!repo.myKudos.value.contains(s.id)) {
                            scope.launch { repo.toggleKudos(s.id) }
                        }
                    },
                    onTap = onTap,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        if (isVideo && player != null) {
                            CoveredVideo(
                                player = player,
                                mediaKey = videoUri,
                                modifier = Modifier.fillMaxSize(),
                                fitHint = true,
                                autoFit = false,
                                useTextureView = true,
                                prepare = true,
                                cover = cover,
                            )
                        } else if (isVideo) {
                            cover(true)
                        } else {
                            Box(Modifier.fillMaxSize().background(LatentColors.Surface)) {
                                if (posterReq != null) {
                                    AsyncImage(
                                        model = posterReq,
                                        contentDescription = null,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize(),
                                        onSuccess = { state ->
                                            val image = state.result.image
                                            if (image.width > 0 && image.height > 0) {
                                                val aspect = image.width.toFloat() / image.height.toFloat()
                                                if (aspect.isFinite() && aspect > 0f) {
                                                    posterAspect = aspect
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (isPortrait) {
                            FullscreenStamp(
                                item = item,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(16.dp),
                            )
                        }

                        if (isVideo) {
                            val playAlpha by animateFloatAsState(
                                targetValue = if (paused) 1f else 0f,
                                animationSpec = tween(140),
                                label = "fullscreen-play",
                            )
                            if (playAlpha > 0.001f) {
                                Box(
                                    Modifier
                                        .align(Alignment.Center)
                                        .size(75.dp)
                                        .graphicsLayer {
                                            alpha = playAlpha
                                            val scale = 0.86f + 0.14f * playAlpha
                                            scaleX = scale
                                            scaleY = scale
                                        }
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.55f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Rounded.PlayArrow,
                                        contentDescription = "Play",
                                        tint = Color.White,
                                        modifier = Modifier.size(42.dp),
                                    )
                                }
                            }
                        }

                        // The mute control shows only together with the play button
                        // (video paused); photos have no pause state, so it stays.
                        val muteAlpha by animateFloatAsState(
                            targetValue = if (!isVideo || paused) 1f else 0f,
                            animationSpec = tween(140),
                            label = "fullscreen-mute",
                        )
                        if (hasSong && muteAlpha > 0.001f) {
                            Box(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 28.dp)
                                    .size(44.dp)
                                    .graphicsLayer { alpha = muteAlpha }
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { SongMute.toggle() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.42f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        if (muted) Icons.AutoMirrored.Rounded.VolumeOff
                                        else Icons.AutoMirrored.Rounded.VolumeUp,
                                        contentDescription = if (muted) "Unmute" else "Mute",
                                        tint = LatentColors.Paper,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!isPortrait) {
                val textLeft = rect.left + leftPadPx
                val textTop = rect.top + rect.height + belowGapPx
                val maxWidth = with(density) {
                    (rootWidth - textLeft - leftPadPx).coerceAtLeast(0f).toDp()
                }
                FullscreenStamp(
                    item = item,
                    modifier = Modifier
                        .offset { IntOffset(textLeft.roundToInt(), textTop.roundToInt()) }
                        .widthIn(max = maxWidth),
                )
            }
        }

        if (showProgress) {
            FullscreenProgressBar(
                progress = progress,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = 23.dp,
                        end = 23.dp,
                        bottom = navBottomDp + progressBottomMarginDp,
                    ),
            )
        }
    }
}

@Composable
private fun FullscreenStamp(
    item: FeedItem,
    modifier: Modifier = Modifier,
) {
    val s = item.session
    val range = remember(s.startedAtSec, s.durationSec, s.endedAtSec) {
        timeRange(s.startedAtSec, s.endedAtOrFallbackSec)
    }
    val tag = s.tag?.trim()?.takeIf(String::isNotEmpty)
    val shadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 1.5f), blurRadius = 10f)
    Column(modifier) {
        if (tag != null) {
            Text(
                tag.uppercase(Locale.US),
                style = LatentTypography.sansSemibold.copy(
                    fontSize = 12.sp,
                    letterSpacing = 1.6.sp,
                    shadow = shadow,
                ),
                color = LatentColors.Paper.copy(alpha = 0.9f),
            )
            Spacer(Modifier.height(4.dp))
        }
        Text(
            formatDuration(s.durationSec),
            style = LatentTypography.serif.copy(shadow = shadow),
            color = LatentColors.Paper,
        )
        Text(
            range,
            style = LatentTypography.mono.copy(shadow = shadow),
            color = LatentColors.Paper.copy(alpha = 0.85f),
        )
    }
}

@Composable
private fun FullscreenProgressBar(
    progress: State<Float>,
    modifier: Modifier = Modifier,
) {
    val fraction = progress.value.coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(RoundedCornerShape(1.5.dp))
            .background(Color(0xFF2B2B2B)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .fillMaxHeight()
                .background(Color.White),
        )
    }
}
