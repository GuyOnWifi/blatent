package com.blatant.latent.feature.welcome

import android.graphics.BitmapFactory
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.blatant.latent.core.LatentColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * A bundled onboarding clip: muted, looping, center-cropped to fill its box.
 *
 * While [load] is true a player is built and prepared (the caller passes it
 * for the current and next page, so the next clip is already buffered), but
 * it only plays while [active]. Pages further away show just the poster, which
 * keeps hardware decoders free. Until the first frame renders the poster JPG
 * sits on top, and until that decodes, plain ink: nothing here blocks paint.
 */
@Composable
fun OnboardingVideo(name: String, active: Boolean, modifier: Modifier = Modifier, load: Boolean = true) {
    val context = LocalContext.current
    var size by remember(name) { mutableStateOf<VideoSize?>(null) }
    var rendered by remember(name) { mutableStateOf(false) }

    val poster by produceState<ImageBitmap?>(null, name) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open("onboarding/$name.jpg").use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
            }.getOrNull()
        }
    }

    val player = if (!load) null else remember(name) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri("asset:///onboarding/$name.mp4"))
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ALL
            playWhenReady = false
            addListener(object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0) size = videoSize
                }
                override fun onRenderedFirstFrame() { rendered = true }
            })
            prepare()
        }
    }

    // Play only on the visible page and only while the app is in front.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) resumed = true
            if (e == Lifecycle.Event.ON_PAUSE) resumed = false
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(player, active, resumed) { player?.playWhenReady = active && resumed }
    DisposableEffect(player) {
        onDispose {
            player?.release()
            rendered = false
        }
    }

    Box(modifier.clipToBounds().background(LatentColors.Ink)) {
        val vs = size
        if (player != null) {
            AndroidView(
                factory = { ctx -> TextureView(ctx).also(player::setVideoTextureView) },
                modifier = Modifier.cropTo(vs?.let { it.width * it.pixelWidthHeightRatio / it.height }),
            )
        }
        if (!rendered || player == null) {
            poster?.let {
                Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

/** Center-crop a child of the given aspect ratio (w/h) to fill the incoming bounds. */
private fun Modifier.cropTo(aspect: Float?): Modifier = layout { measurable, c ->
    val w = c.maxWidth
    val h = c.maxHeight
    if (w == Constraints.Infinity || h == Constraints.Infinity) {
        val p = measurable.measure(c)
        return@layout layout(p.width, p.height) { p.place(0, 0) }
    }
    // Size unknown yet: fill the box so the TextureView gets a surface and decoding starts.
    if (aspect == null || aspect <= 0f) {
        val p = measurable.measure(Constraints.fixed(w, h))
        return@layout layout(w, h) { p.place(0, 0) }
    }
    val scale = max(w / aspect, h.toFloat())
    val cw = (scale * aspect).toInt()
    val ch = scale.toInt()
    val p = measurable.measure(Constraints.fixed(cw, ch))
    layout(w, h) { p.place((w - cw) / 2, (h - ch) / 2) }
}
