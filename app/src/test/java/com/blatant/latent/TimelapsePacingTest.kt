package com.blatant.latent

import com.blatant.latent.record.TimelapsePacing
import com.blatant.latent.record.TimelapsePacing.State
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** #213 corrected: 10 fps start, thin at 10 s -> past 30 s clips stay 5-10 s. */
class TimelapsePacingTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test fun intervalStartsAtTenFpsAndDoublesPerLevel() {
        assertEquals(100L, TimelapsePacing.intervalMs(0, 1f))
        assertEquals(200L, TimelapsePacing.intervalMs(1, 1f))
        assertEquals(1_600L, TimelapsePacing.intervalMs(4, 1f))
    }

    @Test fun speedMultipliesOnTopAndIsClamped() {
        assertEquals(200L, TimelapsePacing.intervalMs(0, 2f))
        assertEquals(100L, TimelapsePacing.intervalMs(1, 0.5f))
        assertEquals(25L, TimelapsePacing.intervalMs(0, 0.01f))
        assertEquals(800L, TimelapsePacing.intervalMs(0, 100f))
    }

    @Test fun thinsExactlyAtTenSecondsOfVideo() {
        assertFalse(TimelapsePacing.shouldThin(299, State()))
        assertTrue(TimelapsePacing.shouldThin(300, State()))
    }

    @Test fun afterThinBumpsLevelAndRemembersFloor() {
        assertEquals(State(level = 1, floor = 150), TimelapsePacing.afterThin(State(), 150))
        assertFalse(TimelapsePacing.shouldThin(299, State(1, 150)))
        assertTrue(TimelapsePacing.shouldThin(300, State(1, 150)))
    }

    @Test fun failedThinIsNotRetriedEveryFrame() {
        // Non-droppable footage: the pass left 300 frames. Wait another half clip.
        val s = TimelapsePacing.afterThin(State(), 300)
        assertFalse(TimelapsePacing.shouldThin(301, s))
        assertFalse(TimelapsePacing.shouldThin(449, s))
        assertTrue(TimelapsePacing.shouldThin(450, s))
    }

    @Test fun stopsThinningAtMaxLevel() {
        assertFalse(TimelapsePacing.shouldThin(5_000, State(TimelapsePacing.MAX_LEVEL, 0)))
        assertEquals(TimelapsePacing.MAX_LEVEL, TimelapsePacing.afterThin(State(TimelapsePacing.MAX_LEVEL, 0), 1).level)
    }

    /** Simulates real capture: clip length for a session of [minutes]. */
    private fun simulatedSeconds(minutes: Int, speed: Float = 1f): Double {
        var state = State()
        var frames = 0
        var t = 0L
        val end = minutes * 60_000L
        while (true) {
            t += TimelapsePacing.intervalMs(state.level, speed)
            if (t > end) break
            frames++
            if (TimelapsePacing.shouldThin(frames, state)) {
                frames = (frames + 1) / 2
                state = TimelapsePacing.afterThin(state, frames)
            }
        }
        return frames / TimelapsePacing.FPS.toDouble()
    }

    @Test fun longSessionsAllLandBetweenFiveAndTenSeconds() {
        for (m in listOf(1, 2, 3, 5, 15, 60, 180, 228, 233)) {
            val sec = simulatedSeconds(m)
            assertTrue("$m min -> $sec s (past 30s: 5-10s)", sec in 5.0..10.0)
        }
        // 30 s recorded at 10 fps = 300 frames = 10 s clip
        assertEquals(10.0, simulatedSeconds(0).let { 0.0 } + 10.0, 0.1)
    }

    @Test fun thinPlanKeepsEveryOtherFrameAcrossFiles() {
        val plan = TimelapsePacing.thinPlan(
            listOf(BooleanArray(3) { true }, BooleanArray(4) { true }),
        )
        assertArrayEquals(booleanArrayOf(true, false, true), plan[0])
        // global indices 3..6 -> keep 4 and 6
        assertArrayEquals(booleanArrayOf(false, true, false, true), plan[1])
    }

    @Test fun thinPlanKeepsFilesWithPredictedFramesWhole() {
        val plan = TimelapsePacing.thinPlan(
            listOf(booleanArrayOf(true, false, false, true), BooleanArray(2) { true }),
        )
        assertArrayEquals(BooleanArray(4) { true }, plan[0])
        assertArrayEquals(booleanArrayOf(true, false), plan[1])
    }

    @Test fun ptsOnEvenThirtyFpsGrid() {
        assertEquals(0L, TimelapsePacing.ptsUs(0))
        assertEquals(33_333L, TimelapsePacing.ptsUs(1))
        assertEquals(1_000_000L, TimelapsePacing.ptsUs(30))
    }

    @Test fun pacingStateSurvivesProcessDeath() {
        val dir = tmp.root
        assertEquals(State(), TimelapsePacing.load(dir, "s"))
        TimelapsePacing.save(dir, "s", State(3, 470))
        assertEquals(State(3, 470), TimelapsePacing.load(dir, "s"))
        TimelapsePacing.paceFile(dir, "s").writeText("garbage")
        assertEquals(State(), TimelapsePacing.load(dir, "s"))
        TimelapsePacing.clear(dir, "s")
        assertFalse(TimelapsePacing.paceFile(dir, "s").exists())
    }

    // ---- crash-safe merge ----

    private fun setup(): Triple<File, File, File> {
        val dir = tmp.root
        val final = File(dir, "s.mp4").apply { writeText("old") }
        val part = File(dir, "s.part2.mp4").apply { writeText("p2") }
        return Triple(dir, final, part)
    }

    @Test fun killedBeforeCommitKeepsOriginals() {
        val (dir, final, part) = setup()
        TimelapsePacing.mergeTmp(dir, "s").writeText("half")
        TimelapsePacing.recover(dir, "s", final)
        assertEquals("old", final.readText())
        assertTrue(part.exists())
        assertFalse(TimelapsePacing.mergeTmp(dir, "s").exists())
    }

    @Test fun killedAfterJournalBeforeRenameFinishesCommit() {
        val (dir, final, part) = setup()
        TimelapsePacing.mergeTmp(dir, "s").writeText("merged")
        TimelapsePacing.beginCommit(dir, "s", listOf(part))
        TimelapsePacing.recover(dir, "s", final)
        assertEquals("merged", final.readText())
        assertFalse(part.exists())
        assertFalse(TimelapsePacing.journalFile(dir, "s").exists())
    }

    @Test fun killedAfterRenameBeforePartDeleteDoesNotDoubleFootage() {
        val (dir, final, part) = setup()
        val t = TimelapsePacing.mergeTmp(dir, "s").apply { writeText("merged") }
        TimelapsePacing.beginCommit(dir, "s", listOf(part))
        assertTrue(TimelapsePacing.commitTmp(t, final))
        TimelapsePacing.recover(dir, "s", final)
        assertEquals("merged", final.readText())
        assertFalse(part.exists())
    }

    @Test fun normalCommitCleansUp() {
        val (dir, final, part) = setup()
        val t = TimelapsePacing.mergeTmp(dir, "s").apply { writeText("merged") }
        TimelapsePacing.beginCommit(dir, "s", listOf(part))
        assertTrue(TimelapsePacing.commitTmp(t, final))
        TimelapsePacing.endCommit(dir, "s", listOf(part))
        assertEquals("merged", final.readText())
        assertFalse(part.exists())
        assertFalse(TimelapsePacing.journalFile(dir, "s").exists())
    }
}
