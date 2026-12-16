package com.blatant.latent.feature.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.blatant.latent.data.Song

/**
 * Plays the poster's chosen window of [song]'s public preview (`start` for `length`
 * seconds, looping) while it is on screen. A second, audio-only ExoPlayer released with
 * the composable. No preview URL, or any playback error, means silence, never a crash.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun SongAudio(song: Song?, volume: Float = 0.4f) {
    val url = song?.preview?.takeIf { it.startsWith("http") } ?: return
    val context = LocalContext.current
    val player = remember(url, song.startSec, song.lengthSec) {
        runCatching {
            val startMs = (song.startSec * 1000).toLong().coerceAtLeast(0)
            val endMs = startMs + (song.lengthSec * 1000).toLong().coerceAtLeast(1000)
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(
                    MediaItem.Builder().setUri(url)
                        .setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(startMs)
                                .setEndPositionMs(endMs)
                                .build(),
                        ).build(),
                )
                this.volume = volume
                repeatMode = Player.REPEAT_MODE_ALL
                addListener(object : Player.Listener {
                    // dead link, no network, odd codec: stay quiet
                    override fun onPlayerError(error: PlaybackException) { runCatching { stop() } }
                })
                playWhenReady = true
                prepare()
            }
        }.getOrNull()
    }
    LaunchedEffect(player, volume) { runCatching { player?.volume = volume } }
    DisposableEffect(player) { onDispose { runCatching { player?.release() } } }
}
