package com.blatant.latent.feature.welcome

import android.graphics.BitmapFactory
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
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.blatant.latent.core.LatentColors
import com.blatant.latent.feature.session.CoveredVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A bundled onboarding clip: muted, looping, center-cropped to fill its box.
 *
 * While [load] is true a player is built and prepared (the caller passes it
 * for the current and next page, so the next clip is already buffered), but
 * it only plays while [active]. Pages further away show just the poster, which
 * keeps hardware decoders free. The shared surface keeps the poster JPG on top
 * until ExoPlayer reports the first rendered frame; until that decodes, plain
 * ink: nothing here blocks paint.
 */
@Composable
fun OnboardingVideo(name: String, active: Boolean, modifier: Modifier = Modifier, load: Boolean = true) {
    val context = LocalContext.current

    val poster by produceState<ImageBitmap?>(null, name) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open("onboarding/$name.jpg").use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
            }.getOrNull()
        }
    }

    val player = if (!load) {
        null
    } else {
        remember(name) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri("asset:///onboarding/$name.mp4"))
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ALL
                playWhenReady = false
            }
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
        onDispose { player?.release() }
    }

    CoveredVideo(
        player = player,
        mediaKey = name,
        modifier = modifier.clipToBounds().background(LatentColors.Ink),
        fitHint = false,
        autoFit = false,
        useTextureView = true,
        prepare = player != null,
        cover = { _ ->
            val image = poster
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize().background(LatentColors.Ink))
            }
        },
    )
}
