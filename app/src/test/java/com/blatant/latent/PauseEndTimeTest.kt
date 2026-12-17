package com.blatant.latent

import com.blatant.latent.core.formatDuration
import com.blatant.latent.data.Session
import com.blatant.latent.feature.home.timeRange
import com.blatant.latent.record.SessionManager
import com.blatant.latent.record.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Real wall-clock end vs active duration: pauses widen end - start, not duration. */
class PauseEndTimeTest {

    @Before
    fun reset() {
        SessionManager.cancel()
    }

    @Test
    fun pauseExampleShowsRealRangeAndActiveDuration() {
        val zone = ZoneId.systemDefault()
        val start = LocalDate.of(2026, 1, 1).atTime(9, 30).atZone(zone).toEpochSecond()
        val end = start + 30 * 60
        val session = Session(
            id = "paused",
            startedAtSec = start,
            durationSec = 20 * 60,
            endedAtSec = end,
        )
        assertEquals("9:30 AM – 10:00 AM", timeRange(session.startedAtSec, session.endedAtOrFallbackSec))
        assertEquals("20m 0s", formatDuration(session.durationSec))
    }

    @Test
    fun legacySessionFallsBackToStartPlusDuration() {
        val start = 1_000_000L
        val legacy = Session(id = "legacy", startedAtSec = start, durationSec = 20 * 60)
        assertNull(legacy.endedAtSec)
        assertEquals(start + 20 * 60, legacy.endedAtOrFallbackSec)
        val realEnd = legacy.copy(endedAtSec = start + 30 * 60)
        assertEquals(start + 30 * 60, realEnd.endedAtOrFallbackSec)
    }

    @Test
    fun finishUsesThePauseMomentNotTheLaterSaveTime() {
        val started = SessionManager.start(mode = SessionMode.STOPWATCH, cameraOn = false)
        repeat(2) { SessionManager.tick() }
        SessionManager.pause()
        val paused = SessionManager.state.value!!
        val pauseMoment = paused.endedAtSec
        assertNotNull(pauseMoment)
        assertEquals(paused.pausedAtSec, pauseMoment)

        Thread.sleep(1_100L)
        val savedAtSec = System.currentTimeMillis() / 1000
        val done = SessionManager.finish()!!
        assertEquals(2L, done.durationSec)
        assertEquals(started.startedAtSec, done.startedAtSec)
        assertEquals(pauseMoment, done.endedAtSec)
        assertTrue(done.endedAtSec!! < savedAtSec)
    }

    @Test
    fun resumeClearsTheEndAndNextPauseCapturesANewOne() {
        SessionManager.start(mode = SessionMode.STOPWATCH, cameraOn = false)
        SessionManager.tick()
        SessionManager.pause()
        val firstEnd = SessionManager.state.value!!.endedAtSec
        assertNotNull(firstEnd)

        SessionManager.resume()
        val resumed = SessionManager.state.value!!
        assertNull(resumed.endedAtSec)
        assertNull(resumed.pausedAtSec)

        Thread.sleep(1_100L)
        SessionManager.tick()
        SessionManager.pause()
        val secondEnd = SessionManager.state.value!!.endedAtSec
        assertNotNull(secondEnd)
        assertTrue(secondEnd!! > firstEnd!!)
    }

    @Test
    fun leavingTheAppKeepsTheOriginalPauseMoment() {
        SessionManager.start(mode = SessionMode.STOPWATCH, cameraOn = false)
        SessionManager.tick()
        SessionManager.pause()
        val paused = SessionManager.state.value!!
        SessionManager.onAppBackground()
        val left = SessionManager.state.value!!
        assertEquals(paused.endedAtSec, left.endedAtSec)
        assertEquals(paused.pausedAtSec, left.pausedAtSec)
    }
}
