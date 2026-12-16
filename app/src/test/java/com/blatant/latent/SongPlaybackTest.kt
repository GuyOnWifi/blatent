package com.blatant.latent

import com.blatant.latent.data.Song
import com.blatant.latent.feature.home.mostVisibleKey
import com.blatant.latent.feature.session.playablePreview
import com.blatant.latent.feature.session.songWindowMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SongPlaybackTest {
    private fun song(preview: String? = "https://x/p.m4a", start: Double = 0.0, length: Double = 15.0) =
        Song(id = "1", title = "t", artist = "a", preview = preview, startSec = start, lengthSec = length)

    @Test fun windowUsesStartAndLength() {
        assertEquals(12_500L to 27_500L, songWindowMs(song(start = 12.5, length = 15.0)))
    }

    @Test fun windowClampsBadValues() {
        assertEquals(0L to 1_000L, songWindowMs(song(start = -3.0, length = 0.2)))
        assertEquals(0L to 15_000L, songWindowMs(song(start = Double.NaN, length = Double.POSITIVE_INFINITY)))
    }

    @Test fun onlyHttpPreviewsPlay() {
        assertEquals("https://x/p.m4a", song().playablePreview())
        assertNull(song(preview = null).playablePreview())
        assertNull(song(preview = "file:///a.m4a").playablePreview())
        assertNull((null as Song?).playablePreview())
    }

    @Test fun picksMostVisibleEligibleRowAtLeastHalfViewport() {
        val rows = listOf<Triple<Any, Int, Int>>(
            Triple("header", 0, 300),
            Triple("a", 300, 800),   // 700 of 1000 visible
            Triple("b", 1100, 800),  // off-screen
        )
        assertEquals("a", mostVisibleKey(rows, 0, 1000, setOf("a", "b")))
        // header isn't eligible even when biggest; "a" alone is under half -> nothing
        val sliver = listOf<Triple<Any, Int, Int>>(Triple("header", 0, 700), Triple("a", 700, 800))
        assertNull(mostVisibleKey(sliver, 0, 1000, setOf("a")))
        assertNull(mostVisibleKey(rows, 0, 1000, emptySet()))
    }
}
