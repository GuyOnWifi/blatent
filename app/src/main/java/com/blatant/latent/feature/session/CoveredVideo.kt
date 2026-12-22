package com.blatant.latent.feature.session

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One video surface with its cover layered *on top* until ExoPlayer reports
 * [Player.Listener.onRenderedFirstFrame]. The PlayerView shutter is transparent
 * and keeps its content across player resets for looping/replay, so there is no
 * black frame between the cover and the first decoded frame.
 *
 * [fitHint] is used before the video dimensions are known (and when [autoFit] is
 * false); otherwise the frame's own aspect decides whether a sideways clip is
 * letterboxed (true) or a portrait one is cropped (false). The same effective
 * `fit` value is handed to [cover] so the image swaps with no crop jump.
 *
 * [mediaKey] identifies the current media/version: changing it re-arms the
 * cover until the new first frame renders. When [prepare] is true, the player is
 * prepared from inside the listener effect, after the listener is attached, so
 * a very fast local first frame cannot be missed.
 *
 * [onVideoAspect] reports the decoded frame's displayed width/height aspect as
 * soon as the player knows it (honoring rotation and non-square pixels), so a
 * card can size its media rect to the true frame even before playback.
 *
 * When [holdCover] is true the cover stays over the surface even after a frame
 * renders (e.g. a prewarmed card that is still paused), so its poster photo is
 * shown until playback actually starts.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun CoveredVideo(
    player: ExoPlayer?,
    mediaKey: Any?,
    modifier: Modifier = Modifier,
    fitHint: Boolean = false,
    autoFit: Boolean = true,
    useTextureView: Boolean = false,
    prepare: Boolean = false,
    holdCover: Boolean = false,
    cover: (@Composable (Boolean) -> Unit)? = null,
    onVideoAspect: ((Float) -> Unit)? = null,
) {
    var rendered by remember(player, mediaKey) { mutableStateOf(false) }
    var frameSize by remember(player) { mutableStateOf<VideoSize?>(null) }
    var measuredFit by remember(player) { mutableStateOf<Boolean?>(null) }
    val fit = if (autoFit) measuredFit ?: fitHint else fitHint
    val latestOnVideoAspect = rememberUpdatedState(onVideoAspect)

    DisposableEffect(player, mediaKey) {
        rendered = false
        val p = player
        if (p == null) return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                rendered = true
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                frameSize = videoSize
                measuredFit = isLandscapeFrame(
                    videoSize.width,
                    videoSize.height,
                    videoSize.unappliedRotationDegrees,
                    videoSize.pixelWidthHeightRatio,
                )
                videoDisplayAspect(
                    videoSize.width,
                    videoSize.height,
                    videoSize.unappliedRotationDegrees,
                    videoSize.pixelWidthHeightRatio,
                )?.let { aspect -> latestOnVideoAspect.value?.invoke(aspect) }
            }
        }
        val current = p.videoSize
        if (current.width > 0 && current.height > 0) {
            frameSize = current
            measuredFit = isLandscapeFrame(
                current.width,
                current.height,
                current.unappliedRotationDegrees,
                current.pixelWidthHeightRatio,
            )
            videoDisplayAspect(
                current.width,
                current.height,
                current.unappliedRotationDegrees,
                current.pixelWidthHeightRatio,
            )?.let { aspect -> latestOnVideoAspect.value?.invoke(aspect) }
        }
        p.addListener(listener)
        if (prepare && p.playbackState == Player.STATE_IDLE) {
            p.prepare()
        } else if (prepare && p.playbackState == Player.STATE_READY) {
            // A prewarmed player may already have painted its first frame into an
            // off-screen surface before this listener and card surface existed.
            // Seeking to the current position re-arms the renderer so the new
            // surface gets a real frame and onRenderedFirstFrame fires; the cover
            // lifts only when that frame arrives, never on a black/blank surface.
            val position = p.currentPosition
            p.seekTo(position)
        }
        onDispose { p.removeListener(listener) }
    }

    Box(modifier) {
        if (player != null) {
            if (useTextureView) {
                var viewSize by remember { mutableStateOf(IntSize.Zero) }
                AndroidView(
                    modifier = Modifier.fillMaxSize().onSizeChanged { viewSize = it },
                    factory = { ctx ->
                        TextureView(ctx).also { tv ->
                            player.setVideoTextureView(tv)
                            tv.tag = player
                        }
                    },
                    update = { tv ->
                        if (tv.tag !== player) {
                            player.setVideoTextureView(tv)
                            tv.tag = player
                        }
                        tv.applyVideoTransform(frameSize, viewSize, fit)
                    },
                )
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            resizeMode = if (fit) {
                                AspectRatioFrameLayout.RESIZE_MODE_FIT
                            } else {
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            }
                            setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                            setKeepContentOnPlayerReset(true)
                            setBackgroundColor(
                                if (fit) android.graphics.Color.BLACK else android.graphics.Color.TRANSPARENT
                            )
                            this.player = player
                        }
                    },
                    update = { view ->
                        view.player = player
                        view.resizeMode = if (fit) {
                            AspectRatioFrameLayout.RESIZE_MODE_FIT
                        } else {
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        }
                        view.setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        view.setKeepContentOnPlayerReset(true)
                        view.setBackgroundColor(
                            if (fit) android.graphics.Color.BLACK else android.graphics.Color.TRANSPARENT
                        )
                    },
                )
            }
        }
        if (videoCoverVisible(rendered, holdCover) && cover != null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                cover(fit)
            }
        }
    }
}

/** The poster/cover stays until the first rendered frame, or longer while held. */
internal fun videoCoverVisible(renderedFirstFrame: Boolean, holdCover: Boolean): Boolean =
    !renderedFirstFrame || holdCover

/** Decoded frame aspect as displayed, honoring rotation and non-square pixels. */
internal fun videoDisplayAspect(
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
 * Center-crop or letterbox a TextureView to the decoded frame, honoring the
 * video's unapplied rotation and pixel aspect ratio. Mirrors the PlayerView
 * RESIZE_MODE_ZOOM/FIT used by the cover-backed surfaces.
 */
private fun TextureView.applyVideoTransform(videoSize: VideoSize?, viewSize: IntSize, fit: Boolean) {
    val viewW = viewSize.width
    val viewH = viewSize.height
    if (videoSize == null || videoSize.width <= 0 || videoSize.height <= 0 || viewW <= 0 || viewH <= 0) {
        setTransform(Matrix())
        return
    }
    val ratio = if (videoSize.pixelWidthHeightRatio > 0f) videoSize.pixelWidthHeightRatio else 1f
    val rawAspect = videoSize.width * ratio / videoSize.height
    if (rawAspect <= 0f) {
        setTransform(Matrix())
        return
    }
    val rotation = ((videoSize.unappliedRotationDegrees % 360) + 360) % 360
    val turned = rotation == 90 || rotation == 270
    val displayAspect = if (turned) 1f / rawAspect else rawAspect
    val viewAspect = viewW.toFloat() / viewH
    val finalW: Float
    val finalH: Float
    if (fit) {
        if (displayAspect > viewAspect) {
            finalW = viewW.toFloat()
            finalH = viewW / displayAspect
        } else {
            finalW = viewH * displayAspect
            finalH = viewH.toFloat()
        }
    } else {
        if (displayAspect > viewAspect) {
            finalW = viewH * displayAspect
            finalH = viewH.toFloat()
        } else {
            finalW = viewW.toFloat()
            finalH = viewW / displayAspect
        }
    }
    val cx = viewW / 2f
    val cy = viewH / 2f
    val matrix = Matrix()
    if (turned) {
        matrix.setScale(finalH / viewW, finalW / viewH, cx, cy)
    } else {
        matrix.setScale(finalW / viewW, finalH / viewH, cx, cy)
    }
    if (rotation != 0) matrix.postRotate(rotation.toFloat(), cx, cy)
    setTransform(matrix)
}

/** Cover image for a decoded local clip frame, using the surface's own fit/crop. */
@Composable
internal fun LocalVideoFrameCover(
    frame: ImageBitmap?,
    fit: Boolean,
    modifier: Modifier = Modifier,
) {
    if (frame == null) return
    Image(
        bitmap = frame,
        contentDescription = null,
        contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
        modifier = modifier,
    )
}

/**
 * A frame decoded from a local clip, cached in memory and on disk. Used as the
 * cover wherever there is no thumbnail file/poster for a local recording.
 *
 * The previous frame is deliberately kept while a new [version]/path decodes,
 * so an in-place clip rewrite never drops the cover to black. Disk cache keys
 * include the version (or file stamp when no version is passed) so a rewritten
 * clip is decoded fresh rather than replaying the old cached poster.
 */
@Composable
internal fun rememberLocalVideoFrame(
    source: String?,
    version: Any? = null,
    cacheKey: String? = null,
    frameTimeUs: Long = 1_000_000L,
): ImageBitmap? {
    val context = LocalContext.current
    val path = remember(source) { localFilePath(source) }
    val requestKey = remember(path, version, cacheKey, frameTimeUs) {
        if (path == null) {
            null
        } else {
            val stamp = version?.toString() ?: runCatching {
                File(path).let { "${it.lastModified()}-${it.length()}" }
            }.getOrDefault("")
            "${cacheKey ?: path}|$stamp|$frameTimeUs"
        }
    }
    var frame by remember {
        mutableStateOf<ImageBitmap?>(requestKey?.let { LocalVideoFrames.cached(it) })
    }
    LaunchedEffect(path, requestKey) {
        if (path == null || requestKey == null) {
            frame = null
            return@LaunchedEffect
        }
        val loaded = LocalVideoFrames.cached(requestKey)
            ?: LocalVideoFrames.load(context, path, requestKey, frameTimeUs)
        if (loaded != null) frame = loaded
    }
    return frame
}

private fun localFilePath(source: String?): String? {
    if (source.isNullOrBlank()) return null
    val path = when {
        source.startsWith("file://") -> runCatching { Uri.parse(source).path }.getOrNull()
        source.startsWith("content://") -> null
        source.startsWith("http://") || source.startsWith("https://") -> null
        source.startsWith("asset://") -> null
        else -> source
    }
    return path?.takeIf { it.isNotBlank() }
}

private object LocalVideoFrames {
    private const val MAX_EDGE = 720
    private val memory = object : LruCache<String, ImageBitmap>(48) {}
    private val gate = Semaphore(2)

    fun cached(key: String): ImageBitmap? = memory.get(key)

    suspend fun load(
        context: Context,
        path: String,
        key: String,
        frameTimeUs: Long,
    ): ImageBitmap? {
        memory.get(key)?.let { return it }
        val appContext = context.applicationContext
        return withContext(Dispatchers.IO) {
            gate.withPermit {
                val inMemory = memory.get(key)
                if (inMemory != null) {
                    inMemory
                } else {
                    val file = File(
                        File(appContext.cacheDir, "video-covers").apply { mkdirs() },
                        "${java.lang.Integer.toHexString(key.hashCode())}.jpg",
                    )
                    val disk = if (file.exists()) {
                        runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
                    } else {
                        null
                    }
                    val bitmap = disk ?: grab(path, frameTimeUs)?.also { bmp ->
                        runCatching {
                            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                        }
                    }
                    bitmap?.asImageBitmap()?.also { memory.put(key, it) }
                }
            }
        }
    }

    private fun grab(path: String, frameTimeUs: Long): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            val frame = retriever.getFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0)
                ?: return null
            if (frame.width <= 0 || frame.height <= 0) return null
            val scale = MAX_EDGE.toFloat() / maxOf(frame.width, frame.height)
            if (scale >= 1f) {
                frame
            } else {
                Bitmap.createScaledBitmap(
                    frame,
                    (frame.width * scale).toInt().coerceAtLeast(1),
                    (frame.height * scale).toInt().coerceAtLeast(1),
                    true,
                ).also { if (it !== frame) frame.recycle() }
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
