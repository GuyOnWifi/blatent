package com.blatant.latent.feature.edit

import android.graphics.Matrix
import android.net.Uri
import android.view.TextureView
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.formatClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

// ─────────────────────────────── preview ───────────────────────────────

/**
 * The 9:16 story card. Video plays through a TextureView (center-cropped by a
 * transform matrix, since a TextureView otherwise stretches), and the overlay
 * Canvas on top runs the same [StoryOverlayPainter] the exporter uses.
 *
 * Trim and speed are live: the player loops inside the trim window at the
 * chosen rate. Without a video, the clock just runs over ink on a 5s loop.
 *
 * [playhead] is owned by the editor screen and written only from coroutines,
 * then read inside draw/layout lambdas here. Nothing on this screen reads it
 * during composition, so a 30fps playhead invalidates draws, never the tree.
 */
@Composable
internal fun StoryPreview(
    spec: StorySpec,
    videoPath: String?,
    handle: String,
    endedAtSec: Long,
    painter: StoryOverlayPainter,
    exportProgress: Float?,
    playhead: MutableFloatState,
) {
    val context = LocalContext.current
    val latestSpec by rememberUpdatedState(spec)

    // Build + prepare off the composition frame: the card shows its gradient
    // until the first frame, instead of paying player setup inside composition.
    val playerState = remember { mutableStateOf<ExoPlayer?>(null) }
    LaunchedEffect(videoPath) {
        playerState.value?.release()
        playerState.value = null
        val path = videoPath ?: return@LaunchedEffect
        playerState.value = ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
            repeatMode = Player.REPEAT_MODE_OFF
            volume = 0f
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(Unit) { onDispose { playerState.value?.release() } }

    val player = playerState.value
    if (player != null) {
        LaunchedEffect(player, spec.speed) { player.setPlaybackSpeed(spec.speed) }
        LaunchedEffect(player, spec.trimIn, spec.trimOut) {
            val d = player.duration
            if (d != C.TIME_UNSET && d > 0) player.seekTo((d * spec.trimIn).toLong())
        }
        // Poll the playhead ~30fps: drives the overlay clock and the trim loop.
        // The write is a coroutine-side state write; readers are draw lambdas.
        LaunchedEffect(player) {
            while (true) {
                val d = player.duration
                if (d != C.TIME_UNSET && d > 0) {
                    val pos = player.currentPosition
                    val s = latestSpec
                    if (pos >= (d * s.trimOut).toLong() || player.playbackState == Player.STATE_ENDED) {
                        player.seekTo((d * s.trimIn).toLong())
                        player.play()
                    }
                    playhead.floatValue = pos.toFloat() / d
                }
                delay(33)
            }
        }
    } else if (videoPath == null) {
        // No footage: the clock runs over ink on a 5s loop, driven from the frame
        // clock so it lands in state from a coroutine rather than mid-composition.
        LaunchedEffect(Unit) {
            var start = 0L
            while (true) {
                withInfiniteAnimationFrameNanos { now ->
                    if (start == 0L) start = now
                    val s = latestSpec
                    val period = (5_000 / s.speed).toLong().coerceAtLeast(1L)
                    val frac = ((now - start) % period).toFloat() / period
                    playhead.floatValue = s.trimIn + (s.trimOut - s.trimIn) * frac
                }
            }
        }
    }

    Box(
        Modifier
            .fillMaxHeight()
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.verticalGradient(listOf(Color(0xFF2A2724), LatentColors.Surface, LatentColors.Ink)),
            ),
    ) {
        if (player != null) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).also { tv ->
                        player.setVideoTextureView(tv)
                        player.addListener(object : Player.Listener {
                            override fun onVideoSizeChanged(videoSize: VideoSize) = tv.cropTo(videoSize)
                        })
                        tv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> tv.cropTo(player.videoSize) }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        // Darken the edges a touch so paper text reads on bright footage.
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0x55000000), Color.Transparent, Color(0x66000000)))),
        )
        Canvas(Modifier.fillMaxSize()) {
            drawIntoCanvas { painter.draw(it.nativeCanvas, size.width, size.height, spec, playhead.floatValue) }
        }
        StoryChrome(handle, endedAtSec, playhead)

        if (exportProgress != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xB30E0D0C)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Exporting", style = LatentTypography.serif.copy(fontSize = 24.sp), color = LatentColors.Paper)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${(exportProgress * 100).toInt()}%",
                        style = LatentTypography.mono,
                        color = LatentColors.Text2,
                    )
                }
            }
        }
    }
}

/** Center-crop a TextureView: it stretches video to its bounds unless told otherwise. */
private fun TextureView.cropTo(v: VideoSize) {
    if (v.width == 0 || v.height == 0 || width == 0 || height == 0) return
    val videoAspect = v.width * v.pixelWidthHeightRatio / v.height
    val viewAspect = width.toFloat() / height
    val m = Matrix()
    if (videoAspect > viewAspect) {
        m.setScale(videoAspect / viewAspect, 1f, width / 2f, height / 2f)
    } else {
        m.setScale(1f, viewAspect / videoAspect, width / 2f, height / 2f)
    }
    setTransform(m)
}

/** The story chrome: progress bar, avatar, @handle, relative time, X. Preview-only, never exported. */
@Composable
private fun StoryChrome(handle: String, endedAtSec: Long, progress: State<Float>) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
        // Drawn, not laid out: the bar's width follows the playhead inside the
        // draw pass, so 30fps playback never recomposes the chrome.
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(1.dp)),
        ) {
            drawRect(Color(0x55F7F3EA))
            drawRect(
                LatentColors.Paper,
                size = Size(size.width * progress.value.coerceIn(0f, 1f), size.height),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Control),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    handle.take(1).uppercase(Locale.US),
                    style = LatentTypography.sansSemibold.copy(fontSize = 10.sp),
                    color = LatentColors.Paper,
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(handle, style = LatentTypography.sansSemibold.copy(fontSize = 11.sp), color = LatentColors.Paper)
            Spacer(Modifier.width(6.dp))
            Text(relativeAgo(endedAtSec), style = LatentTypography.sans.copy(fontSize = 11.sp), color = LatentColors.Text2)
            Spacer(Modifier.weight(1f))
            Icon(Icons.Rounded.Close, null, tint = LatentColors.Paper, modifier = Modifier.size(14.dp))
        }
    }
}

private fun relativeAgo(atSec: Long): String {
    val d = (System.currentTimeMillis() / 1000 - atSec).coerceAtLeast(0)
    return when {
        d < 60 -> "now"
        d < 3600 -> "${d / 60}m"
        d < 86_400 -> "${d / 3600}h"
        else -> "${d / 86_400}d"
    }
}

// ─────────────────────────────── share row ───────────────────────────────

@Composable
internal fun ShareRow(onShare: (ShareTarget) -> Unit) {
    Column(
        Modifier
            // A compact card hugging the left edge, the way iOS floats it over the
            // preview — not a full-width panel.
            .wrapContentWidth(Alignment.Start)
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Share to", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
        Spacer(Modifier.height(8.dp))
        val context = LocalContext.current
        // Only apps that are actually installed; Messages, Photos and More always
        // show. Re-read on resume: install or remove an app and the row follows
        // without leaving Edit.
        var targets by remember { mutableStateOf(ShareTarget.available(context)) }
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner, context) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    targets = ShareTarget.available(context)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            targets.forEach { t ->
                Box(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        // 38dp glyph + 3dp around = a 44dp target; the drawn tile
                        // carries no semantics of its own.
                        .clickable(onClick = { onShare(t) })
                        .padding(3.dp)
                        .semantics(mergeDescendants = true) { contentDescription = "Share to ${t.label}" },
                ) { ShareGlyph(t) }
            }
        }
    }
}

// ─────────────────────────────── editor sheet ───────────────────────────────

@Composable
internal fun EditorSheet(
    tab: EditTabKey,
    onTab: (EditTabKey) -> Unit,
    spec: StorySpec?,
    onSpec: (StorySpec) -> Unit,
    videoPath: String?,
    playhead: State<Float>,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(LatentColors.Surface)
            .navigationBarsPadding()
            .padding(horizontal = 14.dp),
    ) {
        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(LatentColors.Text3),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(LatentColors.Ink)
                .padding(4.dp),
        ) {
            EditTabKey.entries.forEach { t ->
                val on = t == tab
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (on) LatentColors.Control else Color.Transparent)
                        .clickable { onTab(t) }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        t.name,
                        style = LatentTypography.sansSemibold,
                        color = if (on) LatentColors.Paper else LatentColors.Text3,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(206.dp)) {
            if (spec != null) {
                when (tab) {
                    EditTabKey.Stickers -> StickersTab(spec, onSpec)
                    EditTabKey.Timers -> TimersTab(spec, onSpec)
                    EditTabKey.Trim -> TrimTab(spec, onSpec, videoPath, playhead)
                    EditTabKey.Speed -> SpeedTab(spec, onSpec)
                }
            }
        }
    }
}

internal enum class EditTabKey { Stickers, Timers, Trim, Speed }

/** One square-ish tile: a preview face on Control, a caption under it. */
@Composable
private fun Tile(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    face: @Composable () -> Unit,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(66.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(LatentColors.Control)
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) LatentColors.Accent else LatentColors.Border,
                    shape = RoundedCornerShape(14.dp),
                )
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { face() }
        Spacer(Modifier.height(5.dp))
        Text(
            label,
            style = LatentTypography.sans.copy(fontSize = 12.sp),
            color = if (selected) LatentColors.Paper else LatentColors.Text2,
        )
    }
}

/** Lay tiles out three to a row. */
@Composable
private fun <T> TileGrid(items: List<T>, tile: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { tile(it, Modifier.weight(1f)) }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun TimersTab(spec: StorySpec, onSpec: (StorySpec) -> Unit) {
    val face = LatentTypography.sans.copy(fontSize = 22.sp)
    TileGrid(TimerStyle.entries) { style, mod ->
        Tile(style.label, spec.timerStyle == style, {
            // Picking a timer implies you want to see it.
            onSpec(spec.copy(timerStyle = style, stickers = spec.stickers + Sticker.Clock))
        }, mod) {
            when (style) {
                TimerStyle.None -> Icon(Icons.Rounded.Block, null, tint = LatentColors.Text2, modifier = Modifier.size(24.dp))
                TimerStyle.Timer -> Text("2:36:00", style = face, color = LatentColors.Paper)
                TimerStyle.Stopwatch -> Text("1:24:00", style = face, color = LatentColors.Paper)
                TimerStyle.Clock -> Row(verticalAlignment = Alignment.Bottom) {
                    Text("10:06:00", style = face, color = LatentColors.Paper)
                    Text(" PM", style = LatentTypography.sans.copy(fontSize = 9.sp), color = LatentColors.Paper,
                        modifier = Modifier.padding(bottom = 4.dp))
                }
                TimerStyle.Ring -> Box(contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(48.dp)) {
                        drawArc(
                            LatentColors.Paper, -90f, 250f, false,
                            style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round),
                        )
                    }
                    Text("2:36:00", style = LatentTypography.sans.copy(fontSize = 10.sp), color = LatentColors.Paper)
                }
            }
        }
    }
}

@Composable
private fun StickersTab(spec: StorySpec, onSpec: (StorySpec) -> Unit) {
    TileGrid(Sticker.entries) { sticker, mod ->
        val on = sticker in spec.stickers
        Tile(sticker.label, on, {
            onSpec(spec.copy(stickers = if (on) spec.stickers - sticker else spec.stickers + sticker))
        }, mod) {
            val c = if (on) LatentColors.Paper else LatentColors.Text3
            when (sticker) {
                Sticker.Clock -> Text("2:51:00", style = LatentTypography.sans.copy(fontSize = 18.sp), color = c)
                Sticker.Tag -> Text(
                    (spec.tag ?: "No tag").uppercase(Locale.US),
                    style = LatentTypography.mono.copy(fontSize = 10.sp, letterSpacing = 1.5.sp),
                    color = c, maxLines = 1, modifier = Modifier.padding(horizontal = 6.dp),
                )
                Sticker.Duration -> Text("2h 51m", style = LatentTypography.serif.copy(fontSize = 20.sp), color = c)
                Sticker.Date -> Text("SEP 15 · 8:42 PM", style = LatentTypography.mono.copy(fontSize = 9.sp), color = c)
                Sticker.Wordmark -> Text("Latent.", style = LatentTypography.serif.copy(fontSize = 20.sp), color = c)
                Sticker.Streak -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🔥", fontSize = 16.sp)
                    Spacer(Modifier.width(4.dp))
                    Text("${spec.streakWeeks}W", style = LatentTypography.mono, color = c)
                }
            }
        }
    }
}

@Composable
private fun SpeedTab(spec: StorySpec, onSpec: (StorySpec) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SPEED_CHOICES.forEach { s ->
                val on = spec.speed == s
                Box(
                    Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(if (on) LatentColors.Accent else LatentColors.Control)
                        .clickable { onSpec(spec.copy(speed = s)) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        speedLabel(s),
                        style = LatentTypography.monoBig,
                        color = if (on) LatentColors.OnAccent else LatentColors.Paper,
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "On top of the timelapse. 8× turns an afternoon into a few seconds.",
            style = LatentTypography.sans.copy(fontSize = 13.sp),
            color = LatentColors.Text3,
        )
    }
}

private val SPEED_CHOICES = listOf(1f, 1.5f, 2f, 4f, 8f)

private fun speedLabel(s: Float) = if (s % 1f == 0f) "${s.toInt()}×" else "$s×"

/**
 * Two handles and a playhead over a strip. Handles are clamped to keep at
 * least 5% of the clip between them, so the trim can never be empty.
 */
@Composable
private fun TrimTab(spec: StorySpec, onSpec: (StorySpec) -> Unit, videoPath: String?, playhead: State<Float>) {
    // Disk read off the main thread: the strip draws immediately and the true
    // duration lands a frame or two later.
    val durationMs by produceState(initialValue = 5_000L, videoPath) {
        value = withContext(Dispatchers.IO) {
            videoPath?.let {
                runCatching {
                    android.media.MediaMetadataRetriever().use { r ->
                        r.setDataSource(it)
                        r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong()
                    }
                }.getOrNull()
            } ?: 5_000L
        }
    }
    val latest by rememberUpdatedState(spec)
    val density = LocalDensity.current

    Column {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(64.dp),
        ) {
            val widthPx = with(density) { maxWidth.toPx() }
            val handleW = 14.dp
            // the strip
            Row(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(10.dp))
                    .background(LatentColors.Control),
            ) {
                repeat(12) { i ->
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(horizontal = 0.5.dp)
                            .background(if (i % 2 == 0) Color(0xFF2B2824) else Color(0xFF26231F)),
                    )
                }
            }
            // dim outside the window
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(maxWidth * spec.trimIn)
                    .background(Color(0xAA0E0D0C)),
            )
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(maxWidth * (1f - spec.trimOut))
                    .align(Alignment.CenterEnd)
                    .background(Color(0xAA0E0D0C)),
            )
            // window outline
            Box(
                Modifier
                    .offset(x = maxWidth * spec.trimIn)
                    .width(maxWidth * (spec.trimOut - spec.trimIn))
                    .fillMaxHeight()
                    .border(2.dp, LatentColors.Accent, RoundedCornerShape(10.dp)),
            )
            // playhead: placed in the layout pass, so the 30fps playhead never
            // recomposes the strip, its twelve cells or this tab's labels
            Box(
                Modifier
                    .offset {
                        IntOffset((widthPx * playhead.value.coerceIn(0f, 1f) - 1.dp.toPx()).roundToInt(), 0)
                    }
                    .width(2.dp)
                    .fillMaxHeight()
                    .padding(vertical = 4.dp)
                    .background(LatentColors.Paper),
            )
            TrimHandle(
                Modifier.offset(x = maxWidth * spec.trimIn - handleW / 2),
                onDrag = { dx ->
                    val s = latest
                    onSpec(s.copy(trimIn = (s.trimIn + dx / widthPx).coerceIn(0f, s.trimOut - 0.05f)))
                },
            )
            TrimHandle(
                Modifier.offset(x = maxWidth * spec.trimOut - handleW / 2),
                onDrag = { dx ->
                    val s = latest
                    onSpec(s.copy(trimOut = (s.trimOut + dx / widthPx).coerceIn(s.trimIn + 0.05f, 1f)))
                },
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth()) {
            Text("IN ${secs(durationMs * spec.trimIn)}", style = LatentTypography.mono, color = LatentColors.Text2)
            Spacer(Modifier.weight(1f))
            Text(
                "${secs(durationMs * (spec.trimOut - spec.trimIn) / spec.speed)} OUT",
                style = LatentTypography.mono,
                color = LatentColors.Paper,
            )
            Spacer(Modifier.weight(1f))
            Text("OUT ${secs(durationMs * spec.trimOut)}", style = LatentTypography.mono, color = LatentColors.Text2)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Drag the butter handles. The clock still tells the whole session's truth.",
            style = LatentTypography.sans.copy(fontSize = 13.sp),
            color = LatentColors.Text3,
        )
    }
}

@Composable
private fun TrimHandle(modifier: Modifier, onDrag: (Float) -> Unit) {
    Box(
        modifier
            .width(14.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(5.dp))
            .background(LatentColors.Accent)
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, dx ->
                    change.consume()
                    onDrag(dx)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(width = 2.dp, height = 18.dp)
                .background(LatentColors.OnAccent),
        )
    }
}

private fun secs(ms: Float) = "%.1fs".format(Locale.US, ms / 1000f)
