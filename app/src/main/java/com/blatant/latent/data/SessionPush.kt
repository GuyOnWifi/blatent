package com.blatant.latent.data

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/** What a post_card compare-and-set write must still match, or null when the row is gone. */
internal data class PostCardSnapshot(val postCard: JsonObject?)

/** The two remote operations needed to change `sessions.post_card.song` safely. */
internal interface PostCardStore {
    /** Null when no session row with this id belongs to [ownerId]. */
    suspend fun read(sessionId: String, ownerId: String): PostCardSnapshot?

    /**
     * Writes [replacement] only while the row still has [expected] as its whole
     * post_card (null means SQL NULL). Returns false when another writer got there first.
     */
    suspend fun compareAndSet(
        sessionId: String,
        ownerId: String,
        expected: JsonObject?,
        replacement: JsonObject,
    ): Boolean
}

internal object PostCardMerge {
    const val SONG_KEY = "song"

    /**
     * Returns the post_card that should be written, or null when [existing]
     * already says the right thing or [song] is null. Every key except `song`
     * is copied verbatim. A null [song] is deliberately a no-op: local null
     * can mean legacy or incompletely synced data, not an explicit removal.
     */
    fun updatedCard(existing: JsonObject?, song: Song?): JsonObject? {
        if (song == null) return null
        val next = JsonObject((existing ?: JsonObject(emptyMap())) + (SONG_KEY to song.toJson()))
        return next.takeIf { it != existing }
    }
}

/**
 * Writes `post_card.song` without dropping the rest of the card.
 * Reads and conditional writes are retried when the card changes underneath
 * us (e.g. the iPhone updates layout while this device attaches a song), so a
 * retry re-merges against the new card instead of overwriting it.
 *
 * Null [Song] is ignored rather than treated as removal: `sessions.songJson`
 * is nullable with no song-specific loaded/removed marker, so a null row can
 * still have a song on the server. Removing a song is therefore local-only
 * until a non-destructive explicit-removal marker exists.
 */
internal class PostCardSongSync(
    private val store: PostCardStore,
    private val maxAttempts: Int = 8,
) {
    init {
        require(maxAttempts > 0) { "maxAttempts must be positive" }
    }

    suspend fun sync(sessionId: String, ownerId: String, song: Song?) {
        if (song == null) return
        repeat(maxAttempts) {
            val snapshot = store.read(sessionId, ownerId)
                ?: error("Session $sessionId is missing for owner $ownerId")
            val next = PostCardMerge.updatedCard(snapshot.postCard, song) ?: return
            if (store.compareAndSet(sessionId, ownerId, snapshot.postCard, next)) return
        }
        error("post_card changed concurrently; gave up after $maxAttempts attempts for $sessionId")
    }
}

internal interface SessionPushRemote {
    suspend fun saveSessionV5(payload: JsonObject)
    suspend fun publish(payload: JsonObject)
    suspend fun upsertFallback(payload: JsonObject)
    suspend fun syncSong(sessionId: String, ownerId: String, song: Song?)
    suspend fun replaceTags(sessionId: String, tag: String?, durationSec: Long)
}

/**
 * Native posting order: save private, attach the song on post_card, then
 * publish. If any RPC in that chain fails, the old upsert still writes the post
 * and the song is synced again afterwards. Song failures are never swallowed:
 * they propagate so the caller leaves the row dirty for the next push.
 *
 * A null [song] skips the post_card write entirely, preserving an existing
 * server song: local `songJson` null is ambiguous (legacy/incomplete sync),
 * so it cannot prove an explicit removal.
 */
internal object SessionPushFlow {
    suspend fun push(
        remote: SessionPushRemote,
        sessionId: String,
        ownerId: String,
        savePayload: JsonObject,
        publishPayload: JsonObject,
        fallbackPayload: JsonObject,
        shared: Boolean,
        song: Song?,
        tag: String?,
        durationSec: Long,
        onRpcFailure: (Throwable) -> Unit = {},
    ) {
        val viaRpc = try {
            remote.saveSessionV5(savePayload)
            if (song != null) remote.syncSong(sessionId, ownerId, song)
            if (shared) remote.publish(publishPayload)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            onRpcFailure(t)
            false
        }
        if (!viaRpc) {
            remote.upsertFallback(fallbackPayload)
            if (song != null) remote.syncSong(sessionId, ownerId, song)
        }
        remote.replaceTags(sessionId, tag, durationSec)
    }
}

/**
 * Runs the push queue, clearing a row only after [push] returned successfully.
 * A row whose push failed (song included) stays dirty and is retried next time.
 */
internal suspend fun <T> pushDirtyRows(
    rows: List<T>,
    isPushable: (T) -> Boolean,
    push: suspend (T) -> Unit,
    markClean: suspend (T) -> Unit,
    onFailure: (T, Throwable) -> Unit,
) {
    for (row in rows) {
        if (!isPushable(row)) continue
        try {
            push(row)
            markClean(row)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            onFailure(row, t)
        }
    }
}
