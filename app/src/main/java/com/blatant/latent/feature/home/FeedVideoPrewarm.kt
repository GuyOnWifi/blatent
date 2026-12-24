package com.blatant.latent.feature.home

import android.content.Context
import android.graphics.SurfaceTexture
import android.net.Uri
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import com.blatant.latent.data.remote.ClipCache
import com.blatant.latent.feature.session.CoveredVideo

/**
 * Feed video player pool.
 *
 * The active card plus at most the card immediately below it share at most two
 * ExoPlayers. The neighbour is prepared, paused, muted and renders its first
 * frame onto a tiny off-screen surface, so when the pick moves to it its
 * composable only has to attach the surface and call play. Anything further away
 * is released; when Home is not resumed, no neighbour is warmed.
 *
 * All calls are made on the main thread from Compose.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class FeedVideoPool internal constructor(context: Context) {
    private val appContext = context.applicationContext
    private val entries = LinkedHashMap<String, Entry>()

    /** Players currently alive, keyed by feed item id. State so cards recompose. */
    var players by mutableStateOf<Map<String, ExoPlayer>>(emptyMap())
        private set

    /**
     * Reconcile the pool with [active] (the playing card, if it has a video) and
     * [neighbors] (at most one prewarmed card). [activePlaying] false keeps the
     * active player alive but paused and muted, e.g. while the app is backgrounded.
     */
    internal fun sync(
        active: Pair<String, String>?,
        neighbors: List<Pair<String, String>>,
        activePlaying: Boolean,
    ) {
        val desired = LinkedHashMap<String, String>()
        if (active != null) desired[active.first] = active.second
        neighbors.forEach { (id, uri) ->
            if (desired.size < MAX_PLAYERS && id !in desired) desired[id] = uri
        }

        // Drop entries that are no longer wanted, or whose clip changed.
        entries.keys.toList().forEach { id ->
            val entry = entries[id] ?: return@forEach
            if (desired[id] != entry.uri) {
                entries.remove(id)
                entry.release()
            }
        }

        // Create missing entries, never exceeding the pool limit.
        desired.forEach { (id, uri) ->
            if (id in entries || entries.size >= MAX_PLAYERS) return@forEach
            val entry = runCatching { createEntry(id, uri) }.getOrNull() ?: return@forEach
            entries[id] = entry
        }

        // Everything except the resumed active card stays silent and paused.
        val activeId = active?.first
        entries.forEach { (id, entry) ->
            val playing = id == activeId && activePlaying
            if (!playing) {
                runCatching {
                    entry.player.volume = 0f
                    if (entry.player.playWhenReady) entry.player.playWhenReady = false
                }
            }
        }
        publishPlayers()
    }

    /** A card entered composition: release the warm surface now that a real view renders. */
    internal fun onCardAttached(id: String, player: ExoPlayer) {
        val entry = entries[id] ?: return
        if (entry.player !== player) return
        entry.detachWarmSurface()
    }

    /** A card left composition: keep its player warm off-screen if it is still pooled. */
    internal fun onCardDetached(id: String, player: ExoPlayer) {
        val entry = entries[id] ?: return
        if (entry.player !== player) return
        runCatching {
            entry.player.volume = 0f
            if (entry.player.playWhenReady) entry.player.playWhenReady = false
        }
        entry.attachWarmSurface()
    }

    internal fun releaseAll() {
        entries.values.forEach { it.release() }
        entries.clear()
        if (players.isNotEmpty()) players = emptyMap()
    }

    private fun publishPlayers() {
        val next = entries.mapValues { it.value.player }
        if (next != players) players = next
    }

    private fun createEntry(id: String, uri: String): Entry {
        var player: ExoPlayer? = null
        var entry: Entry? = null
        try {
            // Start fast (half a second before the first frame) but keep enough
            // cushion that normal playback does not drain to empty and re-stall.
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 5_000,
                    /* maxBufferMs = */ 30_000,
                    /* bufferForPlaybackMs = */ 500,
                    /* bufferForPlaybackAfterRebufferMs = */ 2_000,
                )
                .build()
            val built = ExoPlayer.Builder(appContext)
                .setMediaSourceFactory(ClipCache.mediaSourceFactory(appContext))
                .setLoadControl(loadControl)
                .build()
            player = built
            built.setMediaItem(MediaItem.fromUri(uri))
            built.repeatMode = Player.REPEAT_MODE_ALL
            built.volume = 0f
            built.playWhenReady = false
            val created = Entry(id, uri, built)
            entry = created
            created.attachWarmSurface()
            built.prepare()
            return created
        } catch (t: Throwable) {
            val created = entry
            if (created != null) {
                runCatching { created.release() }
            } else {
                runCatching { player?.release() }
            }
            throw t
        }
    }

    private class Entry(
        val id: String,
        val uri: String,
        val player: ExoPlayer,
    ) {
        private var warmTexture: SurfaceTexture? = null
        private var warmSurface: Surface? = null
        private var released = false

        /**
         * Attach a fresh off-screen Surface. ExoPlayer renders the paused first
         * frame into its SurfaceTexture, so preparation/decoding is already done
         * before the card is composed; replacing the texture clears any stale
         * queued frame.
         */
        fun attachWarmSurface() {
            if (released) return
            detachWarmSurface()
            runCatching {
                val texture = SurfaceTexture(false)
                val surface = Surface(texture)
                warmTexture = texture
                warmSurface = surface
                player.setVideoSurface(surface)
            }
        }

        /** Detach and release the off-screen surface before handing the player to a real view. */
        fun detachWarmSurface() {
            val surface = warmSurface
            val texture = warmTexture
            warmSurface = null
            warmTexture = null
            if (surface != null) {
                runCatching { player.clearVideoSurface(surface) }
                runCatching { surface.release() }
            }
            runCatching { texture?.release() }
        }

        fun release() {
            if (released) return
            released = true
            runCatching { player.playWhenReady = false }
            detachWarmSurface()
            runCatching { player.release() }
        }
    }

    private companion object {
        const val MAX_PLAYERS = 2
    }
}

/**
 * The card side of a pooled feed player. While [playing] is false the player
 * stays prepared, muted and paused (a prewarmed neighbour); when its card becomes
 * the autoplay pick, its existing player simply starts playing. The cover in
 * [CoveredVideo] stays over the surface until a real first frame renders.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun FeedVideoSurface(
    pool: FeedVideoPool,
    id: String,
    player: ExoPlayer,
    uri: Uri,
    playing: Boolean,
    muted: Boolean,
    modifier: Modifier = Modifier,
    fitHint: Boolean = false,
    autoFit: Boolean = true,
    cover: (@Composable (Boolean) -> Unit)? = null,
    onVideoAspect: ((Float) -> Unit)? = null,
) {
    LaunchedEffect(player, uri, playing, muted) {
        runCatching {
            player.volume = if (playing && !muted) 1f else 0f
            player.playWhenReady = playing
        }
    }
    DisposableEffect(pool, id, player) {
        pool.onCardAttached(id, player)
        onDispose { pool.onCardDetached(id, player) }
    }
    CoveredVideo(
        player = player,
        mediaKey = uri,
        modifier = modifier,
        fitHint = fitHint,
        autoFit = autoFit,
        // TextureView applies the frame's rotation and pixel aspect explicitly
        // (same path as the prewarm SurfaceTexture) and clips to the card shape;
        // a plain SurfaceView can bypass Compose clipping and rotation handling.
        useTextureView = true,
        prepare = true,
        // A paused/prewarmed card keeps its cover photo until it becomes the
        // autoplay pick and playback actually starts.
        holdCover = !playing,
        onVideoAspect = onVideoAspect,
        cover = cover,
    )
}
