package com.blatant.latent.feature.edit

import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.blatant.latent.data.Song
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToLong

private val PreviewAudioAttributes: AudioAttributes = AudioAttributes.Builder()
    .setUsage(C.USAGE_MEDIA)
    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
    .build()

private fun Song?.previewUrl(): String? =
    this?.preview?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }

/**
 * Plays the song's public preview through a single ExoPlayer and loops the
 * selected [window] live: moving a handle while playing seeks only when the
 * playhead falls outside the new window, so drags don't restart the audio on
 * every frame. Bumping [restartToken] (after a drag ends, a tap, or a length
 * change) seeks to the current clip start and starts playing again. Progress is
 * reported as 0..1 across the current window.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun SongWindowPreview(
    song: Song?,
    window: ClipWindow,
    playing: Boolean,
    restartToken: Int = 0,
    onDurationKnown: (Double) -> Unit,
    onProgress: (Float) -> Unit,
) {
    val context = LocalContext.current
    val url = song.previewUrl()
    val player = remember(url) {
        if (url == null) {
            null
        } else {
            runCatching {
                ExoPlayer.Builder(context).build().apply {
                    setAudioAttributes(PreviewAudioAttributes, true)
                    setHandleAudioBecomingNoisy(true)
                    setMediaItem(MediaItem.fromUri(url))
                    playWhenReady = false
                    prepare()
                }
            }.getOrNull()
        }
    }

    val currentWindow by rememberUpdatedState(window)
    val currentPlaying by rememberUpdatedState(playing)
    val durationCallback by rememberUpdatedState(onDurationKnown)
    val progressCallback by rememberUpdatedState(onProgress)

    DisposableEffect(player) {
        onDispose { runCatching { player?.release() } }
    }

    LaunchedEffect(player, url, restartToken) {
        val exo = player
        if (exo == null) {
            progressCallback(0f)
            return@LaunchedEffect
        }
        val startWindow = currentWindow
        runCatching {
            exo.seekTo((startWindow.startSec * 1000.0).roundToLong())
            exo.playWhenReady = currentPlaying
        }
        progressCallback(0f)

        while (isActive) {
            val durationMs = runCatching { exo.duration }.getOrDefault(C.TIME_UNSET)
            if (durationMs != C.TIME_UNSET && durationMs > 0L) {
                durationCallback(durationMs / 1000.0)
            }

            val win = currentWindow
            val startMs = (win.startSec * 1000.0).roundToLong()
            val endMs = (win.endSec * 1000.0).roundToLong()
            val wantPlaying = currentPlaying
            val state = runCatching { exo.playbackState }.getOrDefault(Player.STATE_IDLE)

            // Keep playWhenReady in sync even while buffering, but never seek in a
            // tight loop before the player reports a real position.
            if (wantPlaying) {
                if (!exo.playWhenReady) runCatching { exo.play() }
            } else if (exo.playWhenReady) {
                runCatching { exo.pause() }
            }

            var progress = 0f
            if (state == Player.STATE_READY || state == Player.STATE_ENDED) {
                val positionMs = runCatching { exo.currentPosition }.getOrDefault(startMs)

                if (wantPlaying) {
                    // Loop the chosen window; seek only once the playhead leaves it.
                    if (positionMs >= endMs || positionMs < startMs - 60L ||
                        state == Player.STATE_ENDED
                    ) {
                        runCatching {
                            exo.seekTo(startMs)
                            exo.play()
                        }
                    }
                } else if (positionMs < startMs - 30L || positionMs >= endMs) {
                    runCatching { exo.seekTo(startMs) }
                }

                val shownSec = if (positionMs in startMs..endMs) {
                    positionMs / 1000.0
                } else {
                    win.startSec
                }
                progress = ((shownSec - win.startSec) / win.lengthSec.coerceAtLeast(0.001))
                    .coerceIn(0.0, 1.0)
                    .toFloat()
            }
            progressCallback(progress)

            delay(40)
        }
    }
}
