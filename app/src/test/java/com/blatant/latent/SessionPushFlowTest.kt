package com.blatant.latent

import com.blatant.latent.data.SessionPushFlow
import com.blatant.latent.data.SessionPushRemote
import com.blatant.latent.data.Song
import com.blatant.latent.data.pushDirtyRows
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Posting order, fallback and failure handling around `post_card.song`. */
class SessionPushFlowTest {

    private val song = Song(
        id = "track-1",
        title = "Deep Focus",
        artist = "The Artist",
        preview = "https://cdn.example/preview.m4a",
        artwork = "https://cdn.example/art.jpg",
        link = "https://music.example/track-1",
        startSec = 12.5,
        lengthSec = 30.0,
    )

    private val savePayload = json("""{"p_session_id":"s1","p_visibility":"private"}""")
    private val publishPayload = json(
        """{"p_session_id":"s1","p_visibility":"friends","p_feed_published_at":"2026-01-01T00:00:00Z"}""",
    )
    private val fallbackPayload = json(
        """{"id":"s1","visibility":"friends","feed_published_at":"2026-01-01T00:00:00Z"}""",
    )

    private suspend fun push(remote: FakeRemote, shared: Boolean, song: Song?) {
        SessionPushFlow.push(
            remote = remote,
            sessionId = "s1",
            ownerId = "u1",
            savePayload = savePayload,
            publishPayload = publishPayload,
            fallbackPayload = fallbackPayload,
            shared = shared,
            song = song,
            tag = "Math",
            durationSec = 60L,
        )
    }

    @Test
    fun rpcPathWritesSongBeforePublishingAndNeverUsesFallback() = runBlocking {
        val remote = FakeRemote()

        push(remote, shared = true, song = song)

        assertEquals(
            listOf("save_session_v5", "sync_song:track-1", "set_session_audience_v3", "replace_tags:Math"),
            remote.calls,
        )
        assertEquals(listOf(savePayload), remote.saved)
        assertEquals(listOf(publishPayload), remote.published)
        assertTrue(remote.upserted.isEmpty())
        assertEquals("private", (remote.saved.single()["p_visibility"] as JsonPrimitive).content)
        assertEquals("friends", (remote.published.single()["p_visibility"] as JsonPrimitive).content)
    }

    @Test
    fun rpcPathSkipsSongSyncWhenTheLocalRowHasNone() = runBlocking {
        val remote = FakeRemote()

        push(remote, shared = true, song = null)

        assertEquals(
            listOf("save_session_v5", "set_session_audience_v3", "replace_tags:Math"),
            remote.calls,
        )
        assertTrue(remote.upserted.isEmpty())
    }

    @Test
    fun privateRpcPathStillWritesSongButNeverPublishes() = runBlocking {
        val remote = FakeRemote()

        push(remote, shared = false, song = song)

        assertEquals(
            listOf("save_session_v5", "sync_song:track-1", "replace_tags:Math"),
            remote.calls,
        )
        assertTrue(remote.published.isEmpty())
        assertTrue(remote.upserted.isEmpty())
    }

    @Test
    fun fallbackUpsertStillWritesSongWhenSaveRpcRefuses() = runBlocking {
        val remote = FakeRemote().apply {
            failSave = IllegalStateException("save_session_v5 unavailable")
        }

        push(remote, shared = true, song = song)

        assertEquals(
            listOf("save_session_v5", "upsert_fallback", "sync_song:track-1", "replace_tags:Math"),
            remote.calls,
        )
        assertEquals(listOf(fallbackPayload), remote.upserted)
        assertTrue(remote.published.isEmpty())
        assertEquals("friends", (remote.upserted.single()["visibility"] as JsonPrimitive).content)
        assertTrue("feed_published_at" in remote.upserted.single())
    }

    @Test
    fun fallbackUpsertSkipsSongSyncWhenLocalSongIsNull() = runBlocking {
        val remote = FakeRemote().apply {
            failSave = IllegalStateException("save_session_v5 unavailable")
        }

        push(remote, shared = false, song = null)

        assertEquals(
            listOf("save_session_v5", "upsert_fallback", "replace_tags:Math"),
            remote.calls,
        )
        assertTrue(remote.published.isEmpty())
    }

    @Test
    fun publishFailureUsesFallbackUpsertAndRetriesSongWithoutLosingThePost() = runBlocking {
        val remote = FakeRemote().apply {
            failPublish = IllegalStateException("set_session_audience_v3 failed")
        }

        push(remote, shared = true, song = song)

        assertEquals(
            listOf(
                "save_session_v5",
                "sync_song:track-1",
                "set_session_audience_v3",
                "upsert_fallback",
                "sync_song:track-1",
                "replace_tags:Math",
            ),
            remote.calls,
        )
        assertEquals(listOf(fallbackPayload), remote.upserted)
    }

    @Test
    fun songFailureOnNormalPathFallsBackThenRetriesSong() = runBlocking {
        val remote = FakeRemote().apply {
            songFailures.addLast(IllegalStateException("post_card patch failed"))
        }

        push(remote, shared = true, song = song)

        assertEquals(
            listOf("save_session_v5", "sync_song:track-1", "upsert_fallback", "sync_song:track-1", "replace_tags:Math"),
            remote.calls,
        )
        assertTrue(remote.published.isEmpty())
        assertEquals(listOf(fallbackPayload), remote.upserted)
    }

    @Test
    fun songFailureOnBothPathsThrowsAfterFallbackAttempt() = runBlocking {
        val remote = FakeRemote().apply {
            songFailures.addLast(IllegalStateException("first post_card failure"))
            songFailures.addLast(IllegalStateException("second post_card failure"))
        }
        var failed: Throwable? = null

        try {
            push(remote, shared = true, song = song)
        } catch (t: Throwable) {
            failed = t
        }

        assertEquals("second post_card failure", failed?.message)
        assertEquals(
            listOf("save_session_v5", "sync_song:track-1", "upsert_fallback", "sync_song:track-1"),
            remote.calls,
        )
    }

    @Test
    fun failedSongPersistenceLeavesTheRowDirtyForTheNextPush() = runBlocking {
        val remote = FakeRemote().apply {
            failSave = IllegalStateException("save_session_v5 unavailable")
            songFailures.addLast(IllegalStateException("post_card write failed"))
        }
        var markedClean = 0
        val failures = mutableListOf<String>()

        pushDirtyRows(
            rows = listOf("s1"),
            isPushable = { true },
            push = { push(remote, shared = true, song = song) },
            markClean = { markedClean++ },
            onFailure = { id, e -> failures += "$id:${e.message}" },
        )

        assertEquals(listOf("save_session_v5", "upsert_fallback", "sync_song:track-1"), remote.calls)
        assertEquals(0, markedClean)
        assertEquals(listOf("s1:post_card write failed"), failures)
    }

    @Test
    fun successfulPushMarksCleanWhileCancellationStillPropagates() = runBlocking {
        var markedClean = 0
        pushDirtyRows(
            rows = listOf("ok", "draft"),
            isPushable = { it != "draft" },
            push = { },
            markClean = { markedClean++ },
            onFailure = { _, _ -> },
        )
        assertEquals(1, markedClean)

        var cancelled = false
        try {
            pushDirtyRows(
                rows = listOf("s1"),
                isPushable = { true },
                push = { throw CancellationException("screen left") },
                markClean = { markedClean++ },
                onFailure = { _, _ -> },
            )
        } catch (e: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals(1, markedClean)
    }

    private fun json(text: String): JsonObject =
        Json.parseToJsonElement(text.trimIndent()) as JsonObject

    private class FakeRemote : SessionPushRemote {
        val calls = mutableListOf<String>()
        val saved = mutableListOf<JsonObject>()
        val published = mutableListOf<JsonObject>()
        val upserted = mutableListOf<JsonObject>()
        var failSave: Throwable? = null
        var failPublish: Throwable? = null
        var failUpsert: Throwable? = null
        val songFailures = ArrayDeque<Throwable?>()

        override suspend fun saveSessionV5(payload: JsonObject) {
            calls += "save_session_v5"
            saved += payload
            failSave?.let { throw it }
        }

        override suspend fun publish(payload: JsonObject) {
            calls += "set_session_audience_v3"
            published += payload
            failPublish?.let { throw it }
        }

        override suspend fun upsertFallback(payload: JsonObject) {
            calls += "upsert_fallback"
            upserted += payload
            failUpsert?.let { throw it }
        }

        override suspend fun syncSong(sessionId: String, ownerId: String, song: Song?) {
            calls += "sync_song:${song?.id ?: "none"}"
            val failure = songFailures.removeFirstOrNull()
            if (failure != null) throw failure
        }

        override suspend fun replaceTags(sessionId: String, tag: String?, durationSec: Long) {
            calls += "replace_tags:${tag ?: "none"}"
        }
    }
}
