package com.blatant.latent

import com.blatant.latent.data.PostCardSnapshot
import com.blatant.latent.data.PostCardSongSync
import com.blatant.latent.data.PostCardStore
import com.blatant.latent.data.Song
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** `post_card.song` sync: native field shape, key-preserving merge and CAS retries. */
class PostCardSongSyncTest {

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

    @Test
    fun writesNativeSongFieldsAndPreservesEveryExistingCardKey() = runBlocking {
        val existing = json(
            """
            {
              "showFocus": false,
              "stickerCenterX": 0.25,
              "mediaCards": {"clip": {"overlays": [{"kind": "stamp"}]}},
              "futureKey": ["keep", 1]
            }
            """,
        )
        val store = FakePostCardStore(card = existing)

        PostCardSongSync(store).sync("s1", "u1", song)

        val card = store.card!!
        assertEquals(existing.keys + "song", card.keys)
        assertEquals(existing["showFocus"], card["showFocus"])
        assertEquals(existing["stickerCenterX"], card["stickerCenterX"])
        assertEquals(existing["mediaCards"], card["mediaCards"])
        assertEquals(existing["futureKey"], card["futureKey"])

        val songJson = card["song"] as JsonObject
        assertEquals(
            setOf("id", "title", "artist", "preview", "artwork", "link", "start", "length"),
            songJson.keys,
        )
        assertEquals("track-1", (songJson["id"] as JsonPrimitive).content)
        assertEquals("Deep Focus", (songJson["title"] as JsonPrimitive).content)
        assertEquals("The Artist", (songJson["artist"] as JsonPrimitive).content)
        assertEquals("https://cdn.example/preview.m4a", (songJson["preview"] as JsonPrimitive).content)
        assertEquals("https://cdn.example/art.jpg", (songJson["artwork"] as JsonPrimitive).content)
        assertEquals("https://music.example/track-1", (songJson["link"] as JsonPrimitive).content)
        assertEquals(12.5, (songJson["start"] as JsonPrimitive).content.toDouble(), 0.0)
        assertEquals(30.0, (songJson["length"] as JsonPrimitive).content.toDouble(), 0.0)
        assertEquals(song, Song.fromJson(songJson))
    }

    @Test
    fun nullSongPreservesTheExistingSongAndLayoutWithoutWriting() = runBlocking {
        val existing = json(
            """
            {
              "song": {"id": "old", "title": "Old"},
              "showFocus": true,
              "mediaCards": {"clip": {"overlays": [{"kind": "stamp"}]}},
              "futureKey": "keep"
            }
            """,
        )
        val store = FakePostCardStore(card = existing)

        PostCardSongSync(store).sync("s1", "u1", null)

        assertEquals(existing, store.card)
        assertEquals(0, store.readCount)
        assertEquals(0, store.writeAttempts)
    }

    @Test
    fun nullSongPreservesASongOnlyCardWithoutClearingIt() = runBlocking {
        val existing = json("""{"song":{"id":"old","title":"Old"}}""")
        val store = FakePostCardStore(card = existing)

        PostCardSongSync(store).sync("s1", "u1", null)

        assertEquals(existing, store.card)
        assertEquals(0, store.readCount)
        assertEquals(0, store.writeAttempts)
    }

    @Test
    fun songCreatesAMissingCardAndNullSongIsANoOp() = runBlocking {
        val emptyStore = FakePostCardStore(card = null)
        PostCardSongSync(emptyStore).sync("s1", "u1", song)
        assertEquals(setOf("song"), emptyStore.card!!.keys)
        assertEquals(song, Song.fromJson(emptyStore.card!!["song"] as JsonObject))

        val noSongStore = FakePostCardStore(card = json("""{"showFocus":true}"""))
        PostCardSongSync(noSongStore).sync("s1", "u1", null)
        assertEquals(0, noSongStore.readCount)
        assertEquals(0, noSongStore.writeAttempts)
        assertEquals(json("""{"showFocus":true}"""), noSongStore.card)
    }

    @Test
    fun missingSessionRowFailsInsteadOfPretendingSongWasSaved() = runBlocking {
        val store = FakePostCardStore(card = null, exists = false)
        var failed: Throwable? = null

        try {
            PostCardSongSync(store).sync("s1", "u1", song)
        } catch (t: Throwable) {
            failed = t
        }

        assertTrue(failed is IllegalStateException)
        assertEquals(0, store.writeAttempts)
    }

    @Test
    fun concurrentCardEditForcesReReadAndPreservesTheNewLayout() = runBlocking {
        val initial = json(
            """
            {
              "showFocus": true,
              "mediaCards": {"clip": {"overlays": [{"kind": "stamp"}]}}
            }
            """,
        )
        val store = FakePostCardStore(card = initial)
        // The iPhone (or another phone) writes a new layout key after our read but before our update.
        store.beforeCompareAndSet = {
            store.card = JsonObject(store.card!! + ("stickerWidthFraction" to JsonPrimitive(0.4)))
        }

        PostCardSongSync(store).sync("s1", "u1", song)

        val card = store.card!!
        assertEquals(2, store.readCount)
        assertEquals(2, store.writeAttempts)
        assertEquals(initial["showFocus"], card["showFocus"])
        assertEquals(initial["mediaCards"], card["mediaCards"])
        assertEquals(JsonPrimitive(0.4), card["stickerWidthFraction"])
        assertEquals(song, Song.fromJson(card["song"] as JsonObject))
    }

    @Test
    fun repeatedConcurrentChangesFailInsteadOfOverwritingOrReportingSuccess() = runBlocking {
        val original = json("""{"showFocus":true}""")
        val store = FakePostCardStore(card = original)
        store.alwaysConflict = true

        var failed: Throwable? = null
        try {
            PostCardSongSync(store, maxAttempts = 3).sync("s1", "u1", song)
        } catch (t: Throwable) {
            failed = t
        }

        assertTrue(failed is IllegalStateException)
        assertEquals(3, store.readCount)
        assertEquals(3, store.writeAttempts)
        assertEquals(original, store.card)
    }

    private fun json(text: String): JsonObject =
        Json.parseToJsonElement(text.trimIndent()) as JsonObject

    private class FakePostCardStore(
        var card: JsonObject?,
        var exists: Boolean = true,
    ) : PostCardStore {
        var readCount = 0
        var writeAttempts = 0
        var beforeCompareAndSet: (() -> Unit)? = null
        var alwaysConflict = false

        override suspend fun read(sessionId: String, ownerId: String): PostCardSnapshot? {
            readCount++
            return if (exists) PostCardSnapshot(card) else null
        }

        override suspend fun compareAndSet(
            sessionId: String,
            ownerId: String,
            expected: JsonObject?,
            replacement: JsonObject,
        ): Boolean {
            writeAttempts++
            beforeCompareAndSet?.invoke()
            beforeCompareAndSet = null
            if (alwaysConflict || card != expected) return false
            card = replacement
            return true
        }
    }
}
