package com.blatant.latent.feature.edit

import com.blatant.latent.data.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SongClipWindowTest {

    private fun song(id: String = "1", start: Double = 1.0, length: Double = 15.0) =
        Song(id = id, title = "Title", artist = "Artist", preview = "https://example.com/p.m4a", startSec = start, lengthSec = length)

    @Test fun defaultWindowIsFifteenSecondsFromOneSecond() {
        val window = defaultClipWindow(30.0)
        assertEquals(1.0, window.startSec, 0.0001)
        assertEquals(15.0, window.lengthSec, 0.0001)
        assertEquals(16.0, window.endSec, 0.0001)
        assertEquals(15, window.lengthRoundedSec)
    }

    @Test fun defaultWindowClampsToShortPreview() {
        val window = defaultClipWindow(10.0)
        assertEquals(0.0, window.startSec, 0.0001)
        assertEquals(10.0, window.lengthSec, 0.0001)
        assertEquals(10.0, window.endSec, 0.0001)
    }

    @Test fun defaultWindowKeepsStartNearEndOfShortPreviewWithinBounds() {
        val window = defaultClipWindow(20.0)
        assertEquals(1.0, window.startSec, 0.0001)
        assertEquals(15.0, window.lengthSec, 0.0001)

        val nearEnd = clampClipWindow(15.0, 15.0, 20.0)
        assertEquals(5.0, nearEnd.startSec, 0.0001)
        assertEquals(15.0, nearEnd.lengthSec, 0.0001)
    }

    @Test fun resizeStartClampsAtZeroAndAtMinimumLength() {
        val base = defaultClipWindow(30.0) // 1..16
        val draggedLeft = base.resizeStart(-5.0)
        assertEquals(0.0, draggedLeft.startSec, 0.0001)
        assertEquals(16.0, draggedLeft.lengthSec, 0.0001)

        val draggedPastEnd = base.resizeStart(20.0)
        assertEquals(15.0, draggedPastEnd.startSec, 0.0001)
        assertEquals(1.0, draggedPastEnd.lengthSec, 0.0001)
        assertEquals(16.0, draggedPastEnd.endSec, 0.0001)
    }

    @Test fun resizeStartShrinksAndGrowsWindow() {
        val base = defaultClipWindow(30.0) // 1..16
        val shrunk = base.resizeStart(5.0)
        assertEquals(5.0, shrunk.startSec, 0.0001)
        assertEquals(11.0, shrunk.lengthSec, 0.0001)

        val grown = shrunk.resizeStart(2.0)
        assertEquals(2.0, grown.startSec, 0.0001)
        assertEquals(14.0, grown.lengthSec, 0.0001)
    }

    @Test fun resizeEndClampsAtDurationAndAtMinimumLength() {
        val base = defaultClipWindow(30.0) // 1..16
        val draggedRight = base.resizeEnd(45.0)
        assertEquals(1.0, draggedRight.startSec, 0.0001)
        assertEquals(29.0, draggedRight.lengthSec, 0.0001)
        assertEquals(30.0, draggedRight.endSec, 0.0001)

        val draggedPastStart = base.resizeEnd(0.0)
        assertEquals(1.0, draggedPastStart.startSec, 0.0001)
        assertEquals(1.0, draggedPastStart.lengthSec, 0.0001)
        assertEquals(2.0, draggedPastStart.endSec, 0.0001)
    }

    @Test fun shiftKeepsLengthAndClampsBothEdges() {
        val base = defaultClipWindow(30.0) // 1..16, length 15
        val shifted = base.shiftedBy(5.0)
        assertEquals(6.0, shifted.startSec, 0.0001)
        assertEquals(15.0, shifted.lengthSec, 0.0001)
        assertEquals(21.0, shifted.endSec, 0.0001)

        val rightEdge = base.shiftedBy(100.0)
        assertEquals(15.0, rightEdge.startSec, 0.0001)
        assertEquals(15.0, rightEdge.lengthSec, 0.0001)
        assertEquals(30.0, rightEdge.endSec, 0.0001)

        val leftEdge = base.shiftedBy(-100.0)
        assertEquals(0.0, leftEdge.startSec, 0.0001)
        assertEquals(15.0, leftEdge.lengthSec, 0.0001)
    }

    @Test fun invalidInputsAreSanitized() {
        val badStart = defaultClipWindow(30.0).resizeStart(Double.NaN)
        assertEquals(1.0, badStart.startSec, 0.0001)
        val badEnd = defaultClipWindow(30.0).resizeEnd(Double.POSITIVE_INFINITY)
        assertEquals(16.0, badEnd.endSec, 0.0001)
        val badShift = defaultClipWindow(30.0).shiftedBy(Double.NaN)
        assertEquals(1.0, badShift.startSec, 0.0001)

        val fallback = clampClipWindow(Double.NaN, Double.POSITIVE_INFINITY, Double.NaN)
        assertEquals(FALLBACK_PREVIEW_DURATION_SEC, fallback.durationSec, 0.0001)
        assertEquals(15.0, fallback.lengthSec, 0.0001)
        assertEquals(0.0, fallback.startSec, 0.0001)
    }

    @Test fun withDurationAdaptsWhenPreviewIsShorterThanWindow() {
        val window = defaultClipWindow(30.0).resizeStart(10.0).resizeEnd(30.0) // 10..30, length 20
        val shorter = window.withDuration(25.0)
        assertEquals(25.0, shorter.durationSec, 0.0001)
        assertEquals(5.0, shorter.startSec, 0.0001)
        assertEquals(20.0, shorter.lengthSec, 0.0001)
        assertEquals(25.0, shorter.endSec, 0.0001)
    }

    @Test fun resetLengthReturnsToFifteenSeconds() {
        val base = defaultClipWindow(30.0).resizeStart(8.0).resizeEnd(10.0) // 8..10, length 2
        val reset = base.resetLength()
        assertEquals(8.0, reset.startSec, 0.0001)
        assertEquals(15.0, reset.lengthSec, 0.0001)
        assertEquals(15, reset.lengthRoundedSec)
    }

    @Test fun clipLengthButtonCyclesFiveTenFifteenThirty() {
        assertEquals(10.0, nextClipLength(5.0), 0.0001)
        assertEquals(15.0, nextClipLength(10.0), 0.0001)
        assertEquals(30.0, nextClipLength(15.0), 0.0001)
        assertEquals(5.0, nextClipLength(30.0), 0.0001)
        // Non-option lengths move to the next larger option, wrapping past 30.
        assertEquals(10.0, nextClipLength(8.0), 0.0001)
        assertEquals(30.0, nextClipLength(20.0), 0.0001)
        assertEquals(5.0, nextClipLength(31.0), 0.0001)
        assertEquals(30.0, nextClipLength(Double.NaN), 0.0001)
    }

    @Test fun withLengthKeepsStartWhileClampingIntoPreview() {
        val base = defaultClipWindow(30.0).resizeStart(10.0).resizeEnd(26.0) // 10..26, length 16
        val sameStartLonger = base.withLength(15.0)
        assertEquals(10.0, sameStartLonger.startSec, 0.0001)
        assertEquals(15.0, sameStartLonger.lengthSec, 0.0001)
        assertEquals(25.0, sameStartLonger.endSec, 0.0001)

        val shorter = base.withLength(5.0)
        assertEquals(10.0, shorter.startSec, 0.0001)
        assertEquals(5.0, shorter.lengthSec, 0.0001)

        val tooLong = base.withLength(30.0)
        assertEquals(0.0, tooLong.startSec, 0.0001)
        assertEquals(30.0, tooLong.lengthSec, 0.0001)
        assertEquals(30.0, tooLong.endSec, 0.0001)

        val nearEnd = defaultClipWindow(30.0).resizeStart(20.0).resizeEnd(30.0) // 20..30
        val grown = nearEnd.withLength(15.0)
        assertEquals(15.0, grown.startSec, 0.0001)
        assertEquals(15.0, grown.lengthSec, 0.0001)
        assertEquals(30.0, grown.endSec, 0.0001)
    }

    @Test fun withLengthSafelyClampsWhenPreviewIsShorterThanChoice() {
        val shortPreview = defaultClipWindow(12.0).resizeStart(4.0).resizeEnd(10.0) // 4..10
        val thirty = shortPreview.withLength(30.0)
        assertEquals(0.0, thirty.startSec, 0.0001)
        assertEquals(12.0, thirty.lengthSec, 0.0001)
        assertEquals(12.0, thirty.endSec, 0.0001)

        val tiny = clampClipWindow(0.0, 5.0, 0.4).withLength(30.0)
        assertEquals(0.4, tiny.lengthSec, 0.0001)
        assertEquals(0.4, tiny.endSec, 0.0001)
    }

    @Test fun applyToSetsStartAndLengthOnSong() {
        val window = defaultClipWindow(30.0).resizeStart(4.0).resizeEnd(12.0) // 4..12
        val picked = window.applyTo(song())
        assertEquals(4.0, picked.startSec, 0.0001)
        assertEquals(8.0, picked.lengthSec, 0.0001)
        assertEquals("1", picked.id)
        assertEquals("https://example.com/p.m4a", picked.preview)
    }

    @Test fun applyToSavesCycledThirtySecondLength() {
        val window = defaultClipWindow(30.0).withLength(nextClipLength(15.0)) // 30 s
        val picked = window.applyTo(song())
        assertEquals(0.0, picked.startSec, 0.0001)
        assertEquals(30.0, picked.lengthSec, 0.0001)
        val restored = Song.parse(picked.toJson().toString())!!
        assertEquals(0.0, restored.startSec, 0.0001)
        assertEquals(30.0, restored.lengthSec, 0.0001)
    }

    @Test fun initialWindowPreservesCurrentSongWindowOnlyForSameTrack() {
        val current = song(id = "42", start = 6.0, length = 9.0)
        val same = initialClipWindow(song(id = "42"), current)
        assertEquals(6.0, same.startSec, 0.0001)
        assertEquals(9.0, same.lengthSec, 0.0001)

        val other = initialClipWindow(song(id = "99"), current)
        assertEquals(1.0, other.startSec, 0.0001)
        assertEquals(15.0, other.lengthSec, 0.0001)
    }

    @Test fun waveformIsDeterministicBoundedAndVariesBySong() {
        val first = waveformFor("track-123")
        val again = waveformFor("track-123")
        val other = waveformFor("track-456")
        assertEquals(56, first.size)
        assertEquals(first, again)
        assertNotEquals(first, other)
        assertTrue(first.all { it in 0.12f..1f })
        assertTrue(first.any { it > 0.5f })
        assertTrue(waveformFor("track-123", 0).isEmpty())
    }
}
