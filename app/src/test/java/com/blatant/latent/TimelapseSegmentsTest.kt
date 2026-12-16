package com.blatant.latent

import com.blatant.latent.record.TimelapseSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Pause/resume must never point a new encoder stretch at a file that already
 * holds footage, or the saved clip loses everything but the last stretch.
 */
class TimelapseSegmentsTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun ledger() = TimelapseSegments { tmp.root }

    /** Stands in for an encoder that wrote [tag] into [f] and finished. */
    private fun record(f: File, tag: String) = f.writeText(tag)

    @Test fun firstStretchOwnsFinalPath() {
        val s = ledger()
        assertEquals(s.finalFile("a"), s.nextTarget("a"))
    }

    @Test fun pauseResumeKeepsEveryStretchInOrder() {
        val s = ledger()
        val first = s.nextTarget("a")
        record(first, "hour-1")
        // resume after a plain pause: the open stretch is closed, not abandoned
        s.closed("a", first, hasVideo = true)
        val second = s.nextTarget("a")
        assertNotEquals(first, second)
        record(second, "minutes-51")
        s.closed("a", second, hasVideo = true)
        val third = s.nextTarget("a")
        assertFalse(third == first || third == second)
        record(third, "tail")
        s.closed("a", third, hasVideo = true)

        val parts = s.drain()
        assertEquals(listOf(first, second, third), parts)
        assertEquals(listOf("hour-1", "minutes-51", "tail"), parts.map { it.readText() })
        assertEquals(null, s.trackedSessionId)
    }

    @Test fun emptyPartIsDroppedButFinalIsNot() {
        val s = ledger()
        val first = s.nextTarget("a")
        s.closed("a", first, hasVideo = false)
        // nothing recorded yet, so the next stretch may still own the final path
        assertEquals(first, s.nextTarget("a"))
        record(first, "x")
        s.closed("a", first, hasVideo = true)
        val part = s.nextTarget("a")
        part.writeText("partial")
        s.closed("a", part, hasVideo = false)
        assertFalse(part.exists())
        assertEquals(listOf(first), s.drain())
    }

    @Test fun processDeathRecoversFinalAndPartsFromDisk() {
        val final = File(tmp.root, "a.mp4").apply { writeText("1") }
        val p2 = File(tmp.root, "a.part2.mp4").apply { writeText("2") }
        val p10 = File(tmp.root, "a.part10.mp4").apply { writeText("10") }
        File(tmp.root, "b.part3.mp4").writeText("other session")

        val s = ledger()
        val target = s.nextTarget("a")
        assertTrue(target !in listOf(final, p2, p10))
        assertEquals(File(tmp.root, "a.part11.mp4"), target)
        record(target, "11")
        s.closed("a", target, hasVideo = true)
        assertEquals(listOf("1", "2", "10", "11"), s.drain().map { it.readText() })
    }

    @Test fun repeatedClosesDoNotDuplicateAStretch() {
        val s = ledger()
        val first = s.nextTarget("a")
        record(first, "x")
        s.closed("a", first, hasVideo = true)
        s.closed("a", first, hasVideo = true)
        assertEquals(listOf(first), s.drain())
    }

    /** Stands in for concatMp4: the final file now holds every merged stretch. */
    private fun mergeInto(final: File, parts: List<File>) =
        final.writeText(parts.joinToString("+") { it.readText() })

    @Test fun pauseResumePauseMergesSoEveryPauseSeesEverything() {
        val s = ledger()
        val first = s.nextTarget("a")
        record(first, "1")
        s.closed("a", first, hasVideo = true)
        // first pause: only the final file, nothing to stitch
        assertFalse(s.needsMerge("a"))

        val second = s.nextTarget("a")
        record(second, "2")
        s.closed("a", second, hasVideo = true)
        // second pause: the new stretch is a part, so it must be stitched now
        assertTrue(s.needsMerge("a"))
        val pending = s.pending()
        assertEquals(listOf(first, second), pending)
        mergeInto(s.finalFile("a"), pending)
        s.collapsed("a", pending)
        assertFalse(second.exists())
        assertFalse(s.needsMerge("a"))
        assertEquals("1+2", s.finalFile("a").readText())

        // resume again: the next stretch is a new part, never the final file
        val third = s.nextTarget("a")
        assertNotEquals(s.finalFile("a"), third)
        record(third, "3")
        s.closed("a", third, hasVideo = true)
        assertTrue(s.needsMerge("a"))
        val again = s.pending()
        mergeInto(s.finalFile("a"), again)
        s.collapsed("a", again)
        assertEquals("1+2+3", s.finalFile("a").readText())

        // saving drains just the one, already complete, file
        assertEquals(listOf(s.finalFile("a")), s.drain())
    }

    @Test fun collapseKeepsStretchesClosedAfterTheMergeStarted() {
        val s = ledger()
        val first = s.nextTarget("a"); record(first, "1"); s.closed("a", first, true)
        val second = s.nextTarget("a"); record(second, "2"); s.closed("a", second, true)
        val snapshot = s.pending()
        val third = s.nextTarget("a"); record(third, "3"); s.closed("a", third, true)
        s.collapsed("a", snapshot)
        assertEquals(listOf(first, third), s.drain())
        assertTrue(third.exists())
    }
}
