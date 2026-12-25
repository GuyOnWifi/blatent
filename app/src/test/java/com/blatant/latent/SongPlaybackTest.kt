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
        assertEquals(5_000L to 35_000L, songWindowMs(song(start = 5.0, length = 30.0)))
        assertEquals(2_000L to 7_000L, songWindowMs(song(start = 2.0, length = 5.0)))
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

    @Test fun picksMostVisibleEligibleRow() {
        val rows = listOf<Triple<Any, Int, Int>>(
            Triple("header", 0, 300),
            Triple("a", 300, 800),   // 700 of 1000 visible
            Triple("b", 1100, 800),  // off-screen
        )
        assertEquals("a", mostVisibleKey(rows, 0, 1000, setOf("a", "b")))
        // header isn't eligible even when biggest.
        assertNull(mostVisibleKey(rows, 0, 1000, emptySet()))
    }

    @Test fun tenPercentOrSmallCapPeeksAreEligible() {
        // 800px card: 10% is 80px, so the 64px cap is the smaller threshold.
        val justBelowCap = listOf<Triple<Any, Int, Int>>(Triple("a", 1000 - 63, 800))
        assertNull(mostVisibleKey(justBelowCap, 0, 1000, setOf("a"), minVisiblePx = 64))
        val peekCap = listOf<Triple<Any, Int, Int>>(Triple("a", 1000 - 64, 800))
        assertEquals("a", mostVisibleKey(peekCap, 0, 1000, setOf("a"), minVisiblePx = 64))

        // 300px card: 10% is 30px, smaller than the 64px cap.
        val justBelowTen = listOf<Triple<Any, Int, Int>>(Triple("s", 1000 - 29, 300))
        assertNull(mostVisibleKey(justBelowTen, 0, 1000, setOf("s"), minVisiblePx = 64))
        val peekTen = listOf<Triple<Any, Int, Int>>(Triple("s", 1000 - 30, 300))
        assertEquals("s", mostVisibleKey(peekTen, 0, 1000, setOf("s"), minVisiblePx = 64))
    }

    @Test fun keepsCurrentOverMarginallyMoreVisibleChallenger() {
        val rows = listOf<Triple<Any, Int, Int>>(
            Triple("a", -120, 600), // 480 visible
            Triple("b", 480, 600),  // 520 visible, only 1.08x
        )
        assertEquals("a", mostVisibleKey(rows, 0, 1000, setOf("a", "b"), currentKey = "a"))
        // Without a current pick, the row with more pixels wins.
        assertEquals("b", mostVisibleKey(rows, 0, 1000, setOf("a", "b")))
    }

    @Test fun switchesWhenChallengerShowsAtLeastQuarterMore() {
        val exact = listOf<Triple<Any, Int, Int>>(
            Triple("a", -200, 600), // 400 visible
            Triple("b", 400, 500),  // 500 visible = 1.25x
        )
        assertEquals("b", mostVisibleKey(exact, 0, 1000, setOf("a", "b"), currentKey = "a"))

        val clear = listOf<Triple<Any, Int, Int>>(
            Triple("a", -200, 600), // 400 visible
            Triple("b", 400, 600),  // 600 visible = 1.5x
        )
        assertEquals("b", mostVisibleKey(clear, 0, 1000, setOf("a", "b"), currentKey = "a"))
    }

    @Test fun dropsCurrentWhenBelowThresholdOrNoLongerEligible() {
        val mostlyGone = listOf<Triple<Any, Int, Int>>(
            Triple("a", -770, 800), // 30px visible, below the 64px cap
            Triple("b", 30, 800),   // 800 visible
        )
        assertEquals("b", mostVisibleKey(mostlyGone, 0, 1000, setOf("a", "b"), currentKey = "a"))

        val moved = listOf<Triple<Any, Int, Int>>(
            Triple("a", 0, 200),
            Triple("b", 200, 800),
        )
        assertEquals("b", mostVisibleKey(moved, 0, 1000, setOf("b"), currentKey = "a"))
    }
}
