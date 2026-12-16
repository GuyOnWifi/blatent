package com.blatant.latent

import com.blatant.latent.data.PostMedia
import com.blatant.latent.data.Session
import com.blatant.latent.data.remote.Engagement
import com.blatant.latent.feature.home.cardSlides
import com.blatant.latent.feature.home.kudosLine
import com.blatant.latent.feature.home.slideOneVisibility
import com.blatant.latent.feature.session.isLandscapeFrame
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bug #128: carousel slides, letterboxing, the kudos line and the engagement RPC. */
class FeedCarouselTest {

    private fun m(id: String, kind: PostMedia.Kind, pos: Int?) = PostMedia(id = id, kind = kind, position = pos)

    @Test
    fun slidesKeepEveryRowInPositionOrder() {
        val ordered = PostMedia.ordered(
            listOf(
                m("p2", PostMedia.Kind.Image, 2),
                m("none", PostMedia.Kind.Image, null),
                m("clip", PostMedia.Kind.Video, 0),
                m("p1", PostMedia.Kind.Image, 1),
            ),
        )
        assertEquals(listOf("clip", "p1", "p2", "none"), ordered.map { it.id })
    }

    @Test
    fun clipBeatsPhotoOnTiedPosition() {
        val ordered = PostMedia.ordered(listOf(m("photo", PostMedia.Kind.Image, 0), m("clip", PostMedia.Kind.Video, 0)))
        assertEquals(listOf("clip", "photo"), ordered.map { it.id })
    }

    @Test
    fun mediaKinds() {
        assertEquals(PostMedia.Kind.Video, PostMedia.kindOf("timelapse"))
        assertEquals(PostMedia.Kind.Image, PostMedia.kindOf("image"))
        assertNull(PostMedia.kindOf("audio"))
        assertNull(PostMedia.kindOf(null))
    }

    @Test
    fun sidewaysClipsAndPhotosFitPortraitClipsFill() {
        assertTrue(PostMedia.fits(PostMedia.Kind.Video, 1920, 1080))
        assertFalse(PostMedia.fits(PostMedia.Kind.Video, 1080, 1920))
        assertFalse(PostMedia.fits(PostMedia.Kind.Video, null, null))
        assertTrue(PostMedia.fits(PostMedia.Kind.Image, 1080, 1920))
        assertTrue(PostMedia.fits(PostMedia.Kind.Image, null, null))
    }

    @Test
    fun decodedFrameOrientation() {
        assertTrue(isLandscapeFrame(1920, 1080))
        assertFalse(isLandscapeFrame(1080, 1920))
        // Stored landscape but rotated for display: portrait.
        assertFalse(isLandscapeFrame(1920, 1080, rotationDegrees = 90))
        assertTrue(isLandscapeFrame(1080, 1920, rotationDegrees = 270))
        // Anamorphic pixels widen a square frame.
        assertTrue(isLandscapeFrame(1000, 1000, pixelRatio = 1.33f))
        assertFalse(isLandscapeFrame(0, 0))
    }

    @Test
    fun cardSlidesFromMediaRows() {
        val s = Session(
            id = "s1", startedAtSec = 0, durationSec = 60,
            media = listOf(
                PostMedia("clip", PostMedia.Kind.Video, url = "https://v", thumbnailUrl = "https://vt", position = 0, width = 1920, height = 1080),
                PostMedia("p1", PostMedia.Kind.Image, url = "https://i1", thumbnailUrl = "https://t1", position = 1),
                PostMedia("p2", PostMedia.Kind.Image, url = null, thumbnailUrl = "https://t2", position = 2),
            ),
        )
        val slides = cardSlides(s, localThumb = null)
        assertEquals(3, slides.size)
        assertEquals("thumb-s1", slides[0].key)
        assertEquals("https://v", slides[0].video)
        assertEquals("https://vt", slides[0].poster)
        assertEquals(1920, slides[0].width)
        // Photos show the full picture, falling back to the thumbnail.
        assertEquals("https://i1", slides[1].poster)
        assertNull(slides[1].video)
        assertEquals("https://t2", slides[2].poster)
        assertEquals(3, slides.map { it.key }.distinct().size)
    }

    @Test
    fun cardWithoutMediaRowsIsOneSlide() {
        val s = Session(id = "s2", startedAtSec = 0, durationSec = 60, videoRemoteUrl = "https://v", thumbnailRemoteUrl = "https://t")
        val slides = cardSlides(s, localThumb = null)
        assertEquals(1, slides.size)
        assertEquals("https://v", slides[0].video)
        assertEquals(PostMedia.Kind.Video, slides[0].kind)
    }

    @Test
    fun stampFadesWithSlideOne() {
        assertEquals(1f, slideOneVisibility(0, 0f), 0f)
        assertEquals(0.5f, slideOneVisibility(0, 0.5f), 1e-6f)
        assertEquals(0f, slideOneVisibility(1, 0f), 0f)
        assertEquals(0f, slideOneVisibility(2, -0.3f), 0f)
    }

    @Test
    fun kudosLineWording() {
        assertEquals("Kudos from Shlok", kudosLine("Shlok", 1))
        assertEquals("Kudos from Shlok and 1 other", kudosLine("Shlok", 2))
        assertEquals("Kudos from Shlok and 12 others", kudosLine("Shlok", 13))
    }

    @Test
    fun engagementRowsParse() {
        val body = Json.parseToJsonElement(
            """
            [
              {"session_id":"a","kudos_count":13,"liked_by_me":true,
               "top_kudosers":[{"user_id":"u1","username":"shlok","display_name":"Shlok Patel","avatar_url":"https://a/1"},
                               {"user_id":"u2","username":"rj","display_name":null,"avatar_url":null}]},
              {"session_id":"b","kudos_count":"0","liked_by_me":false,"top_kudosers":[]},
              {"session_id":"c","kudos_count":2,"liked_by_me":"t","top_kudosers":"[{\"id\":\"u3\",\"username\":\"mo\"}]"}
            ]
            """.trimIndent(),
        )
        val e = Engagement.parse(body)
        assertEquals(mapOf("a" to 13, "b" to 0, "c" to 2), e.counts)
        assertEquals(setOf("a", "c"), e.mine)
        assertEquals(listOf("Shlok", "rj"), e.names["a"])
        assertEquals("https://a/1", e.kudosers["a"]!![0].avatarUrl)
        assertNull(e.kudosers["b"])
        assertEquals(listOf("mo"), e.names["c"])
    }

    @Test
    fun engagementWrappedAndKeyedShapes() {
        val wrapped = Engagement.parse(Json.parseToJsonElement("""{"rows":[{"session_id":"a","kudos_count":3,"top_kudosers":["Ann"]}]}"""))
        assertEquals(3, wrapped.counts["a"])
        assertEquals(listOf("Ann"), wrapped.names["a"])
        val keyed = Engagement.parse(Json.parseToJsonElement("""{"a":{"kudos_count":4,"liked_by_me":true}}"""))
        assertEquals(4, keyed.counts["a"])
        assertEquals(setOf("a"), keyed.mine)
        assertTrue(Engagement.parse(null).counts.isEmpty())
    }
}
