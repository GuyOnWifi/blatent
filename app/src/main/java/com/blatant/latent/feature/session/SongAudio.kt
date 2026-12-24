package com.blatant.latent.feature.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.blatant.latent.data.Song
import kotlinx.coroutines.delay

/**
 * The one speaker switch for post songs, shared by every feed card and the session
 * detail screen, so muting one post keeps the next one quiet too. Lives for the app
 * process (the "session"); songs start audible, like the iPhone app.
 */
object SongMute {
    var muted by mutableStateOf(false)
    fun toggle() { muted = !muted }
}

/** The poster's chosen window in ms: `start` for `length` seconds (at least 1 s). */
internal fun songWindowMs(song: Song): Pair<Long, Long> {
    val start = song.startSec.takeIf { it.isFinite() } ?: 0.0
    val length = song.lengthSec.takeIf { it.isFinite() } ?: 15.0
    val startMs = (start * 1000).toLong().coerceAtLeast(0)
    val endMs = startMs + (length * 1000).toLong().coerceAtLeast(1000)
    return startMs to endMs
}

/** A song we can actually play: it has an http(s) preview URL. */
internal fun Song?.playablePreview(): String? =
    this?.preview?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }

/**
 * Plays the poster's chosen window of [song]'s public preview (`start` for `length`
 * seconds, looping) while it is composed and [active]. A single audio-only ExoPlayer,
 * released with the composable. [key] restarts the song for a different post even when
 * two posts share a track.
 *
 * Audio focus: while audible the player holds focus through Media3's focus handling
 * (an `AudioFocusRequest` with music/media attributes on API 26+), so it pauses or ducks
 * for calls and other apps and stops on headphone unplug. While [muted] it gives focus
 * back and plays silently, so a muted feed never stops someone's music.
 *
 * No preview URL, or any playback error, means silence, never a crash.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun SongAudio(
    song: Song?,
    muted: Boolean = SongMute.muted,
    active: Boolean = true,
    key: Any? = null,
    volume: Float = 0.4f,
    /** Optional playback position/duration poll (ms), used by full-screen song progress. */
    onProgress: ((positionMs: Long, durationMs: Long) -> Unit)? = null,
) {
    val url = song.playablePreview() ?: return
    if (!active) return
    song!!
    val context = LocalContext.current
    val (startMs, endMs) = songWindowMs(song)
    val player = remember(key, url, startMs, endMs) {
        runCatching {
            val clipped = MediaItem.Builder().setUri(url)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(startMs)
                        .setEndPositionMs(endMs)
                        .build(),
                ).build()
            ExoPlayer.Builder(context).build().apply {
                setAudioAttributes(SongAttributes, !muted)
                setHandleAudioBecomingNoisy(true)
                setMediaItem(clipped)
                this.volume = if (muted) 0f else volume
                repeatMode = Player.REPEAT_MODE_ALL
                addListener(object : Player.Listener {
                    var retried = false
                    override fun onPlayerError(error: PlaybackException) {
                        runCatching {
                            // A window past the end of a short preview can't be clipped;
                            // fall back once to the whole preview rather than silence.
                            if (!retried) {
                                retried = true
                                setMediaItem(MediaItem.fromUri(url))
                                prepare()
                                play()
                            } else {
                                stop()
                            }
                        }
                    }
                })
                playWhenReady = true
                prepare()
            }
        }.getOrNull()
    }
    LaunchedEffect(player, muted, volume) {
        val p = player ?: return@LaunchedEffect
        runCatching {
            p.volume = if (muted) 0f else volume
            // Hold focus only while audible; release it when muted.
            p.setAudioAttributes(SongAttributes, !muted)
            // Unmuting after another app took focus permanently: ask again.
            if (!muted && !p.playWhenReady) p.play()
        }
    }
    val progressCallback = rememberUpdatedState(onProgress)
    // Only full-screen image posts draw song progress. Everywhere else there is no
    // listener, so don't wake the main thread 20 times a second for nobody.
    val wantsProgress = onProgress != null
    LaunchedEffect(player, wantsProgress) {
        val p = player ?: return@LaunchedEffect
        if (!wantsProgress) return@LaunchedEffect
        while (true) {
            val position = runCatching { p.currentPosition }.getOrDefault(0L)
            val duration = runCatching { p.duration }.getOrDefault(0L)
            progressCallback.value?.invoke(position, duration)
            delay(50)
        }
    }
    DisposableEffect(player) { onDispose { runCatching { player?.release() } } }
}

private val SongAttributes: AudioAttributes = AudioAttributes.Builder()
    .setUsage(C.USAGE_MEDIA)
    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
    .build()

/** True while the current lifecycle owner (screen / nav entry) is RESUMED. */
@Composable
fun rememberResumed(): Boolean {
    val owner = LocalLifecycleOwner.current
    var resumed by remember(owner) {
        mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, _ ->
            resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return resumed
}
