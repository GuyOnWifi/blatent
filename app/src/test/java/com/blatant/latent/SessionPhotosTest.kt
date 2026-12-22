package com.blatant.latent

import com.blatant.latent.data.PostMedia
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionPhotos
import com.blatant.latent.data.localPhotos
import com.blatant.latent.data.localPhotoFile
import com.blatant.latent.feature.home.cardSlides
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Added Save-session photos: local slide encoding, ordering and carousel merging. */
class SessionPhotosTest {

    private fun localPhoto(
        id: String,
        path: String = "/tmp/latent-session-photos/s1/$id.jpg",
        position: Int? = null,
        width: Int? = 1080,
        height: Int? = 1440,
    ) = PostMedia(
        id = id,
        kind = PostMedia.Kind.Image,
        url = SessionPhotos.fileUri(File(path)),
        position = position,
        width = width,
        height = height,
    )

    @Test
    fun localFileRoundTripsOnlyFileImageSlides() {
        val photo = localPhoto("p1", path = "/tmp/latent photos/p1.jpg", position = 1)
        assertEquals("/tmp/latent photos/p1.jpg", photo.localPhotoFile()?.path)
        assertTrue(SessionPhotos.isLocalPhoto(photo))

        // Remote images, local/remote clips and null URLs are not local photos.
        assertFalse(SessionPhotos.isLocalPhoto(photo.copy(url = "https://cdn.example/p1.jpg")))
        assertFalse(SessionPhotos.isLocalPhoto(photo.copy(kind = PostMedia.Kind.Video)))
        assertFalse(SessionPhotos.isLocalPhoto(photo.copy(url = null)))
        assertFalse(SessionPhotos.isLocalPhoto(photo.copy(url = "content://media/1")))
    }

    @Test
    fun encodeAndDecodeKeepOrderSizeAndLocalFiles() {
        val photos = listOf(
            localPhoto("p2", position = 3, width = 800, height = 600),
            localPhoto("p1", position = 2, width = 1080, height = 1920),
        )
        val json = SessionPhotos.encodeLocalPhotos(photos)
        assertNotNull(json)
        val decoded = SessionPhotos.decodeLocalPhotos(json)
        assertEquals(listOf("p1", "p2"), decoded.map { it.id })
        assertEquals(listOf(2, 3), decoded.map { it.position })
        assertEquals(1080, decoded[0].width)
        assertEquals(1920, decoded[0].height)
        assertTrue(decoded.all { SessionPhotos.isLocalPhoto(it) })
        assertEquals(SessionPhotos.encodeLocalPhotos(photos), SessionPhotos.encodeLocalPhotos(decoded))

        // Remote and clip slides never leak into the persisted local-photo list.
        val mixed = listOf(
            PostMedia("remote", PostMedia.Kind.Image, url = "https://cdn.example/r.jpg", position = 1),
            PostMedia("clip", PostMedia.Kind.Video, url = "file:///tmp/clip.mp4", position = 0),
            localPhoto("p1", position = 2),
        )
        val onlyLocal = SessionPhotos.encodeLocalPhotos(mixed)
        assertEquals(listOf("p1"), SessionPhotos.decodeLocalPhotos(onlyLocal).map { it.id })
        assertNull(SessionPhotos.encodeLocalPhotos(emptyList()))
        assertNull(SessionPhotos.encodeLocalPhotos(mixed.take(2)))
    }

    @Test
    fun malformedPhotoJsonDegradesToEmptyAndSkipsBadRows() {
        assertTrue(SessionPhotos.decodeLocalPhotos(null).isEmpty())
        assertTrue(SessionPhotos.decodeLocalPhotos("not json").isEmpty())
        assertTrue(SessionPhotos.decodeLocalPhotos("{}").isEmpty())
        val partial = """
            [
              {"id":"ok","url":"file:///tmp/ok.jpg","position":1,"width":"1080","height":1920},
              {"id":"remote","url":"https://cdn.example/x.jpg"},
              {"url":"file:///tmp/no-id.jpg"},
              {"id":"dup","url":"file:///tmp/dup.jpg","position":2},
              {"id":"dup","url":"file:///tmp/dup2.jpg","position":3},
              42
            ]
        """.trimIndent()
        val decoded = SessionPhotos.decodeLocalPhotos(partial)
        assertEquals(listOf("ok", "dup"), decoded.map { it.id })
        assertEquals(1080, decoded[0].width)
        assertEquals(1920, decoded[0].height)
        assertEquals("/tmp/dup.jpg", decoded[1].localPhotoFile()?.path)
    }

    @Test
    fun nextPositionStartsAtOneAndNeverReusesARemovedSlot() {
        assertEquals(1, SessionPhotos.nextPosition(emptyList()))
        val existing = listOf(localPhoto("p1", position = 1), localPhoto("p3", position = 3))
        assertEquals(4, SessionPhotos.nextPosition(existing))
        val one = listOf(localPhoto("p1"))
        assertEquals(1, SessionPhotos.nextPosition(one))
    }

    @Test
    fun localSessionSlidesPutTheClipFirstThenPhotos() {
        // No added photos: keep the old empty-media fallback untouched.
        assertTrue(
            SessionPhotos.localMediaSlides(
                sessionId = "s1",
                videoLocalPath = "/tmp/clip.mp4",
                videoRemoteUrl = null,
                thumbnailRemoteUrl = null,
                photos = emptyList(),
            ).isEmpty(),
        )

        val photos = listOf(
            localPhoto("p1", position = 1),
            localPhoto("p2", position = 2),
        )
        val slides = SessionPhotos.localMediaSlides(
            sessionId = "s1",
            videoLocalPath = "/tmp/clip.mp4",
            videoRemoteUrl = "https://cdn.example/clip.mp4",
            thumbnailRemoteUrl = "https://cdn.example/thumb.jpg",
            photos = photos,
        )
        assertEquals(listOf("local-video-s1", "p1", "p2"), slides.map { it.id })
        assertEquals(PostMedia.Kind.Video, slides[0].kind)
        assertEquals(0, slides[0].position)
        assertEquals(1, slides[1].position)
        assertEquals(2, slides[2].position)

        // Photo-only session (clip removed): just the photo slides.
        val photoOnly = SessionPhotos.localMediaSlides(
            sessionId = "s2",
            videoLocalPath = null,
            videoRemoteUrl = null,
            thumbnailRemoteUrl = null,
            photos = photos,
        )
        assertEquals(listOf("p1", "p2"), photoOnly.map { it.id })
        assertTrue(photoOnly.all { it.kind == PostMedia.Kind.Image })
    }

    @Test
    fun localPhotosAppearInThePostCarousel() {
        val photos = listOf(localPhoto("p1", position = 1), localPhoto("p2", position = 2))
        val session = Session(
            id = "s1",
            startedAtSec = 0,
            durationSec = 600,
            videoLocalPath = "/tmp/clip.mp4",
            media = SessionPhotos.localMediaSlides(
                sessionId = "s1",
                videoLocalPath = "/tmp/clip.mp4",
                videoRemoteUrl = null,
                thumbnailRemoteUrl = null,
                photos = photos,
            ),
        )
        assertEquals(listOf("p1", "p2"), session.localPhotos.map { it.id })
        val slides = cardSlides(session, localThumb = null)
        assertEquals(3, slides.size)
        assertEquals(PostMedia.Kind.Video, slides[0].kind)
        assertEquals(PostMedia.Kind.Image, slides[1].kind)
        assertEquals(SessionPhotos.fileUri(File("/tmp/latent-session-photos/s1/p1.jpg")), slides[1].poster)
        assertNull(slides[1].video)
        assertEquals(1080, slides[1].width)
        assertEquals(1440, slides[1].height)
        assertEquals(3, slides.map { it.key }.distinct().size)
    }

    @Test
    fun mergingLocalPhotosSkipsUploadedRowsAndKeepsPendingOnes() {
        val remoteClip = PostMedia(
            id = "clip-remote",
            kind = PostMedia.Kind.Video,
            url = "https://cdn.example/clip.mp4",
            thumbnailUrl = "https://cdn.example/clip.jpg",
            position = 0,
        )
        val remotePhoto = PostMedia(
            id = "img-remote",
            kind = PostMedia.Kind.Image,
            url = "https://cdn.example/p1.jpg",
            position = 1,
            width = 1080,
            height = 1440,
        )
        val session = Session(
            id = "s1",
            startedAtSec = 0,
            durationSec = 600,
            media = listOf(remoteClip, remotePhoto),
        )
        val local = listOf(localPhoto("p1", position = 1), localPhoto("p2", position = 2))

        // p1 is already the cloud row at position 1; p2 is still pending.
        val merged = SessionPhotos.mergeLocalPhotos(session, local)
        assertEquals(listOf("clip-remote", "img-remote", "p2"), merged.map { it.id })
        assertTrue(merged.first { it.id == "p2" }.let(SessionPhotos::isLocalPhoto))

        // Once both positions exist remotely, no local duplicate is added.
        val allRemote = session.copy(
            media = listOf(
                remoteClip,
                remotePhoto,
                remotePhoto.copy(id = "img-remote-2", url = "https://cdn.example/p2.jpg", position = 2),
            ),
        )
        assertEquals(allRemote.media, SessionPhotos.mergeLocalPhotos(allRemote, local))
    }

    @Test
    fun mergingPhotosIntoRemotePostWithoutMediaRowsKeepsClipFirst() {
        val session = Session(
            id = "s1",
            startedAtSec = 0,
            durationSec = 600,
            videoRemoteUrl = "https://cdn.example/clip.mp4",
            thumbnailRemoteUrl = "https://cdn.example/thumb.jpg",
        )
        val merged = SessionPhotos.mergeLocalPhotos(
            session,
            listOf(localPhoto("p1", position = 1)),
        )
        assertEquals(listOf("local-video-s1", "p1"), merged.map { it.id })
        assertEquals(PostMedia.Kind.Video, merged[0].kind)
        assertEquals(PostMedia.Kind.Image, merged[1].kind)
        assertEquals("https://cdn.example/clip.mp4", merged[0].url)
    }
}
