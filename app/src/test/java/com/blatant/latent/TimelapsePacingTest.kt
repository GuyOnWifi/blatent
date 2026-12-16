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

/** #213: clip length stays ~15-30 s however long the session runs. */
class TimelapsePacingTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test fun intervalStartsAtHalfSecondAndDoublesPerLevel() {
        assertEquals(500L, TimelapsePacing.intervalMs(0, 1f))
        assertEquals(1_000L, TimelapsePacing.intervalMs(1, 1f))
        assertEquals(8_000L, TimelapsePacing.intervalMs(4, 1f))
    }

    @Test fun speedMultipliesOnTopAndIsClamped() {
        assertEquals(1_000L, TimelapsePacing.intervalMs(0, 2f))
        assertEquals(500L, TimelapsePacing.intervalMs(1, 0.5f))
        assertEquals(125L, TimelapsePacing.intervalMs(0, 0.01f))
        assertEquals(4_000L, TimelapsePacing.intervalMs(0, 100f))
    }

    @Test fun thinsExactlyAtThirtySecondsOfVideo() {
        assertFalse(TimelapsePacing.shouldThin(899, State()))
        assertTrue(TimelapsePacing.shouldThin(900, State()))
    }

    @Test fun afterThinBumpsLevelAndRemembersFloor() {
        assertEquals(State(level = 1, floor = 450), TimelapsePacing.afterThin(State(), 450))
        assertFalse(TimelapsePacing.shouldThin(899, State(1, 450)))
        assertTrue(TimelapsePacing.shouldThin(900, State(1, 450)))
    }

    @Test fun failedThinIsNotRetriedEveryFrame() {
        // Non-droppable footage: the pass left 900 frames. Wait another half clip.
        val s = TimelapsePacing.afterThin(State(), 900)
        assertFalse(TimelapsePacing.shouldThin(901, s))
        assertFalse(TimelapsePacing.shouldThin(1_349, s))
        assertTrue(TimelapsePacing.shouldThin(1_350, s))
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

    @Test fun longSessionsAllLandBetween15And30Seconds() {
        for (m in listOf(8, 15, 30, 60, 90, 180, 360)) {
            val sec = simulatedSeconds(m)
            assertTrue("$m min -> $sec s", sec in 15.0..30.0)
        }
        // short sessions still get the fast start: 5 min = 600 frames = 20 s
        assertEquals(20.0, simulatedSeconds(5), 0.1)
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
