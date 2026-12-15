package com.blatant.latent

import com.blatant.latent.record.PauseReason
import com.blatant.latent.record.PomodoroPhase
import com.blatant.latent.record.POMODORO_BREAK_SEC
import com.blatant.latent.record.POMODORO_FOCUS_SEC
import com.blatant.latent.record.SessionManager
import com.blatant.latent.record.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The clock that outlives the screen: start, tick, pause, resume, finish. */
class SessionManagerTest {

    @Before
    fun reset() {
        SessionManager.cancel()
    }

    @Test
    fun stopwatchCountsUpAndFinishesWithItsTime() {
        val started = SessionManager.start(mode = SessionMode.STOPWATCH, cameraOn = false)
        assertTrue(started.running)
        assertEquals(0, started.accumulatedSec)
        repeat(5) { SessionManager.tick() }
        val running = SessionManager.state.value
        assertNotNull(running)
        assertEquals(5, running!!.accumulatedSec)

        val done = SessionManager.finish()
        assertNotNull(done)
        assertEquals(started.id, done!!.id)
        assertEquals(5, done.durationSec)
        assertNull(SessionManager.state.value)
        // finishing twice is harmless
        assertNull(SessionManager.finish())
    }

    @Test
    fun pauseHoldsTheClockAndResumeContinues() {
        SessionManager.start(mode = SessionMode.STOPWATCH, cameraOn = false)
        repeat(3) { SessionManager.tick() }
        SessionManager.pause()
        val paused = SessionManager.state.value!!
        assertFalse(paused.running)
        assertEquals(PauseReason.MANUAL, paused.pauseReason)
        assertEquals(3, paused.accumulatedSec)
        repeat(4) { SessionManager.tick() } // paused: must not move
        assertEquals(3, SessionManager.state.value!!.accumulatedSec)

        SessionManager.resume()
        assertTrue(SessionManager.state.value!!.running)
        assertNull(SessionManager.state.value!!.pauseReason)
        SessionManager.tick()
        assertEquals(4, SessionManager.state.value!!.accumulatedSec)
    }

    @Test
    fun timerStopsItselfAtItsGoal() {
        SessionManager.start(mode = SessionMode.TIMER, cameraOn = false, targetSec = 3)
        repeat(3) { SessionManager.tick() }
        val s = SessionManager.state.value!!
        assertTrue(s.done)
        assertFalse(s.running)
        // done sessions never resume
        SessionManager.resume()
        assertFalse(SessionManager.state.value!!.running)
    }

    @Test
    fun pomodoroMovesFromFocusToBreakToNextRound() {
        val started = SessionManager.start(mode = SessionMode.POMODORO, cameraOn = false)
        assertEquals(PomodoroPhase.FOCUS, started.phase)
        assertEquals(1, started.phaseRound)
        assertEquals("ROUND 1 · FOCUS", started.phaseLabel)

        repeat(POMODORO_FOCUS_SEC.toInt()) { SessionManager.tick() }
        val brk = SessionManager.state.value!!
        assertEquals(PomodoroPhase.BREAK, brk.phase)
        assertEquals("ROUND 1 · BREAK", brk.phaseLabel)
        // break time is rest, not work
        assertEquals(POMODORO_FOCUS_SEC, brk.accumulatedSec)
        repeat(POMODORO_BREAK_SEC.toInt()) { SessionManager.tick() }
        val round2 = SessionManager.state.value!!
        assertEquals(PomodoroPhase.FOCUS, round2.phase)
        assertEquals(2, round2.phaseRound)
        assertEquals("ROUND 2 · FOCUS", round2.phaseLabel)
        assertEquals(POMODORO_FOCUS_SEC, round2.accumulatedSec)
    }

    @Test
    fun leavingTheAppStopsTheClockWithReasons() {
        SessionManager.start(mode = SessionMode.STOPWATCH, cameraOn = false)
        repeat(2) { SessionManager.tick() }
        SessionManager.onAppBackground()
        val s = SessionManager.state.value!!
        assertFalse(s.running)
        assertEquals(PauseReason.LEFT_APP, s.pauseReason)
        assertTrue(s.leftApp)
        assertNotNull(s.pausedAtSec)
        // returning to the app does not auto-resume; Resume is explicit
        SessionManager.resume()
        assertTrue(SessionManager.state.value!!.running)
    }

    @Test
    fun startingASecondSessionClosesTheFirst() {
        SessionManager.start(mode = SessionMode.STOPWATCH, cameraOn = false)
        repeat(2) { SessionManager.tick() }
        val second = SessionManager.start(mode = SessionMode.STOPWATCH, cameraOn = false)
        assertEquals(second.id, SessionManager.state.value!!.id)
        assertEquals(0, SessionManager.state.value!!.accumulatedSec)
    }
}
