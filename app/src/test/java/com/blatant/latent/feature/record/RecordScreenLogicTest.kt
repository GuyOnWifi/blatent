package com.blatant.latent.feature.record

import android.content.pm.ActivityInfo
import com.blatant.latent.record.ActiveSession
import com.blatant.latent.record.POMODORO_FOCUS_SEC
import com.blatant.latent.record.PauseReason
import com.blatant.latent.record.PomodoroPhase
import com.blatant.latent.record.SessionMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordScreenLogicTest {

    private fun session(
        mode: SessionMode = SessionMode.STOPWATCH,
        running: Boolean = true,
        accumulatedSec: Long = 0,
        targetSec: Long? = null,
        pauseReason: PauseReason? = null,
    ) = ActiveSession(
        id = "s",
        mode = mode,
        cameraOn = true,
        startedAtSec = 0,
        accumulatedSec = accumulatedSec,
        running = running,
        targetSec = targetSec,
        phase = PomodoroPhase.FOCUS,
        phaseRound = 1,
        leftApp = false,
        pauseReason = pauseReason,
    )

    // ---- orientation ----

    @Test
    fun snapsToNearestQuarterTurn() {
        assertEquals(0, snapDeviceOrientation(0))
        assertEquals(0, snapDeviceOrientation(44))
        assertEquals(90, snapDeviceOrientation(45))
        assertEquals(90, snapDeviceOrientation(134))
        assertEquals(180, snapDeviceOrientation(135))
        assertEquals(180, snapDeviceOrientation(224))
        assertEquals(270, snapDeviceOrientation(225))
        assertEquals(270, snapDeviceOrientation(314))
        assertEquals(0, snapDeviceOrientation(315))
        assertEquals(0, snapDeviceOrientation(359))
    }

    @Test
    fun onlyActiveRecordingFollowsTheSensor() {
        assertTrue(recordFollowsSensor(sessionActive = false, running = false, resumeWindowActive = false, reviewOpen = false)) // idle Record follows sensor
        assertTrue(recordFollowsSensor(sessionActive = true, running = true, resumeWindowActive = false, reviewOpen = false))
        assertFalse(recordFollowsSensor(sessionActive = true, running = false, resumeWindowActive = false, reviewOpen = false)) // paused
        assertFalse(recordFollowsSensor(sessionActive = true, running = true, resumeWindowActive = true, reviewOpen = false))
        assertFalse(recordFollowsSensor(sessionActive = true, running = true, resumeWindowActive = false, reviewOpen = true))
        assertEquals(270, uiOrientationFor(true, 270))
        assertEquals(0, uiOrientationFor(false, 270))
    }

    @Test
    fun upsideDownTurnsTheActivityNotTheGlyphs() {
        assertEquals(0, glyphOrientationFor(180))
        assertEquals(90, glyphOrientationFor(90))
        assertEquals(270, glyphOrientationFor(270))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT, requestedOrientationFor(180))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, requestedOrientationFor(0))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, requestedOrientationFor(90))
        assertTrue(isSideways(90))
        assertTrue(isSideways(270))
        assertFalse(isSideways(0))
        assertFalse(isSideways(180))
    }

    // ---- dimming ----

    private class FakeClock(var now: Long = 0L) {
        val sleeps = mutableListOf<Long>()
    }

    @Test
    fun dimWaitsForIdleThenDimsSilentlyWhenNoticeAlreadyShown() = runBlocking {
        val clock = FakeClock()
        val countdowns = mutableListOf<Int?>()
        val dim = runDimCycle(
            idleMs = 5_000,
            lastTouchMs = { 0L },
            nowMs = { clock.now },
            sleep = { clock.sleeps += it; clock.now += it },
            claimNotice = { false },
            onCountdown = { countdowns += it },
        )
        assertTrue(dim)
        assertTrue(clock.now >= 5_000)
        assertTrue(clock.sleeps.all { it == DIM_POLL_MS })
        assertTrue(countdowns.isEmpty())
    }

    @Test
    fun firstDimCountsDownFromFive() = runBlocking {
        val clock = FakeClock(now = 10_000)
        val countdowns = mutableListOf<Int?>()
        val dim = runDimCycle(
            idleMs = 1_000,
            lastTouchMs = { 0L },
            nowMs = { clock.now },
            sleep = { clock.now += it },
            claimNotice = { true },
            onCountdown = { countdowns += it },
        )
        assertTrue(dim)
        assertEquals(listOf(5, 4, 3, 2, 1, null), countdowns)
    }

    @Test
    fun touchDuringCountdownCancelsTheDim() = runBlocking {
        val clock = FakeClock(now = 10_000)
        var lastTouch = 0L
        val countdowns = mutableListOf<Int?>()
        val dim = runDimCycle(
            idleMs = 1_000,
            lastTouchMs = { lastTouch },
            nowMs = { clock.now },
            sleep = {
                clock.now += it
                // touch lands during the second countdown second
                if (countdowns.size == 2) lastTouch = clock.now - 100
            },
            claimNotice = { true },
            onCountdown = { countdowns += it },
        )
        assertFalse(dim)
        assertEquals(listOf(5, 4, null), countdowns)
    }

    @Test
    fun autoDimRules() {
        assertTrue(autoDimAllowed(running = true, autoDim = true, displayPaneOpen = false, neverDims = false))
        assertFalse(autoDimAllowed(running = false, autoDim = true, displayPaneOpen = false, neverDims = false))
        assertFalse(autoDimAllowed(running = true, autoDim = false, displayPaneOpen = false, neverDims = false))
        assertFalse(autoDimAllowed(running = true, autoDim = true, displayPaneOpen = true, neverDims = false))
        assertFalse(autoDimAllowed(running = true, autoDim = true, displayPaneOpen = false, neverDims = true))
    }

    @Test
    fun previewSuspendsOnlyAtFullDimWithZeroVideoBrightness() {
        assertTrue(
            shouldSuspendPreview(
                dimmed = true,
                dimProgress = 1f,
                previewing = false,
                videoBrightness = 0f,
            )
        )
        // Not before the fade has fully finished.
        assertFalse(
            shouldSuspendPreview(
                dimmed = true,
                dimProgress = 0.99f,
                previewing = false,
                videoBrightness = 0f,
            )
        )
        // Not while awake, or when the dim is only the settings preview.
        assertFalse(
            shouldSuspendPreview(
                dimmed = false,
                dimProgress = 1f,
                previewing = false,
                videoBrightness = 0f,
            )
        )
        assertFalse(
            shouldSuspendPreview(
                dimmed = true,
                dimProgress = 1f,
                previewing = true,
                videoBrightness = 0f,
            )
        )
        // Video Brightness above 0 keeps the viewfinder on.
        assertFalse(
            shouldSuspendPreview(
                dimmed = true,
                dimProgress = 1f,
                previewing = false,
                videoBrightness = 0.01f,
            )
        )
    }

    @Test
    fun dimAlphasAndBacklightInterpolate() {
        assertEquals(1f, dimLayerAlpha(0.2f, 0f), 1e-6f)
        assertEquals(0.2f, dimLayerAlpha(0.2f, 1f), 1e-6f)
        assertEquals(0.6f, dimLayerAlpha(0.2f, 0.5f), 1e-6f)
        assertEquals(0f, blackLayerAlpha(0.3f, 0f), 1e-6f)
        assertEquals(0.7f, blackLayerAlpha(0.3f, 1f), 1e-6f)
        assertEquals(1f, blackLayerAlpha(-1f, 1f), 1e-6f)
        assertNull(dimBacklight(0.8f, 0.1f, 0f))
        assertEquals(0.1f, dimBacklight(0.8f, 0.1f, 1f)!!, 1e-6f)
        assertEquals(0.45f, dimBacklight(0.8f, 0.1f, 0.5f)!!, 1e-6f)
    }

    // ---- resume countdown ----

    @Test
    fun resumeCountdownRunsThreeTwoOneThenFinishes() = runBlocking {
        val sleeps = mutableListOf<Long>()
        val states = mutableListOf<Int?>()
        var finished = false
        var stateAtFinish: Int? = 1
        val completed = runRecordCountdown(
            sleep = { sleeps += it },
            onCountdown = { states += it },
            onFinished = {
                finished = true
                stateAtFinish = states.last()
            },
        )
        assertTrue(completed)
        assertTrue(finished)
        assertNull(stateAtFinish)
        assertEquals(listOf(3, 2, 1, null), states)
        assertEquals(listOf(1_000L, 1_000L, 1_000L), sleeps)
    }

    @Test
    fun cancellingResumeCountdownNeverFinishes() = runBlocking {
        val states = mutableListOf<Int?>()
        var finished = false
        val secondTick = CompletableDeferred<Unit>()
        var sleeps = 0
        val job = launch {
            runRecordCountdown(
                sleep = {
                    sleeps++
                    if (sleeps == 2) {
                        secondTick.complete(Unit)
                        awaitCancellation()
                    }
                },
                onCountdown = { states += it },
                onFinished = { finished = true },
            )
        }
        secondTick.await()
        job.cancelAndJoin()
        assertFalse(finished)
        assertEquals(listOf(3, 2, null), states)
    }

    @Test
    fun resumePrimingShowsLivePageAndFollowsRecordingOrientation() {
        // Resume hands the live Record page back immediately, hiding the paused
        // overlay while the session/window are still paused and active.
        assertFalse(showPausedScreen(windowActive = true, reviewOpen = false, resumePriming = true))
        assertTrue(showPausedScreen(windowActive = true, reviewOpen = false, resumePriming = false))
        assertFalse(showPausedScreen(windowActive = false, reviewOpen = false, resumePriming = true))
        // Review still wins over the priming surface if ever both are set.
        assertFalse(showPausedScreen(windowActive = true, reviewOpen = true, resumePriming = false))

        // The countdown follows the sensor like the live recording page, even
        // though the resume window is still open and the session is paused.
        assertTrue(
            recordFollowsSensor(
                sessionActive = true,
                running = false,
                resumeWindowActive = true,
                reviewOpen = false,
                resumePriming = true,
            )
        )
        assertFalse(
            recordFollowsSensor(
                sessionActive = true,
                running = false,
                resumeWindowActive = true,
                reviewOpen = false,
                resumePriming = false,
            )
        )
        assertFalse(
            recordFollowsSensor(
                sessionActive = true,
                running = false,
                resumeWindowActive = true,
                reviewOpen = true,
                resumePriming = true,
            )
        )
        // Same sensor mapping as an active recording (90 -> 90, 270 -> 270).
        val follows = recordFollowsSensor(true, false, true, false, resumePriming = true)
        assertEquals(90, uiOrientationFor(follows, 90))
        assertEquals(270, uiOrientationFor(follows, 270))
    }

    @Test
    fun resumePrimingIsSingleFlightAndGatedAtCompletion() {
        // Double taps while priming or while the job is still active are ignored.
        assertTrue(canStartResumeCountdown(priming = false, jobActive = false))
        assertFalse(canStartResumeCountdown(priming = true, jobActive = false))
        assertFalse(canStartResumeCountdown(priming = false, jobActive = true))
        assertFalse(canStartResumeCountdown(priming = true, jobActive = true))

        // Only a still-active, unblocked countdown over a confirmable window
        // may call through to resume.
        assertTrue(
            shouldConfirmResumeOnCountdownEnd(
                countdownActive = true,
                blocked = false,
                canConfirm = true,
            )
        )
        assertFalse(
            shouldConfirmResumeOnCountdownEnd(
                countdownActive = false, // cancelled / backgrounded / stale generation
                blocked = false,
                canConfirm = true,
            )
        )
        assertFalse(
            shouldConfirmResumeOnCountdownEnd(
                countdownActive = true,
                blocked = true, // review / cancel sheet / display pane opened
                canConfirm = true,
            )
        )
        assertFalse(
            shouldConfirmResumeOnCountdownEnd(
                countdownActive = true,
                blocked = false,
                canConfirm = false, // window expired, saved, switched or already running
            )
        )
    }

    @Test
    fun resumeRingTicksDrainSmoothlyAcrossTheCountdown() {
        val count = IdleTickCount
        // Full ring: every tick lit; empty ring: none lit.
        for (i in 0 until count) {
            assertEquals(1f, recordRingTickAlpha(i, count, 1f), 0f)
            assertEquals(0f, recordRingTickAlpha(i, count, 0f), 0f)
        }
        // Halfway, exactly half the ticks are lit, with a fractional edge tick.
        assertEquals(1f, recordRingTickAlpha(0, count, 0.5f), 0f)
        assertEquals(1f, recordRingTickAlpha(count / 2 - 1, count, 0.5f), 0f)
        assertEquals(0f, recordRingTickAlpha(count / 2, count, 0.5f), 0f)
        val edge = recordRingTickAlpha(count / 2, count, 0.51f)
        assertTrue(edge > 0f && edge < 1f)
        // Progress is monotonic: as time advances the lit share never grows.
        var previous = count.toFloat()
        for (step in 0..100) {
            val p = 1f - step / 100f
            val lit = (0 until count).sumOf { recordRingTickAlpha(it, count, p).toDouble() }.toFloat()
            assertTrue("lit=$lit previous=$previous at p=$p", lit <= previous + 1e-4f)
            previous = lit
        }
        assertEquals(0f, previous, 0f)
        // Defensive clamps and invalid input.
        assertEquals(1f, recordRingTickAlpha(0, count, 2f), 0f)
        assertEquals(0f, recordRingTickAlpha(0, count, -1f), 0f)
        assertEquals(0f, recordRingTickAlpha(-1, count, 1f), 0f)
        assertEquals(0f, recordRingTickAlpha(count, count, 1f), 0f)
        assertEquals(0f, recordRingTickAlpha(0, 0, 1f), 0f)
    }

    @Test
    fun resumeConfirmsOnlyTheSameOpenPausedSession() {
        fun can(
            sessionId: String? = "s",
            windowActive: Boolean = true,
            windowSessionId: String? = "s",
            sessionRunning: Boolean = false,
            sessionDone: Boolean = false,
            saving: Boolean = false,
            remainingMs: Long = 60_000L,
        ) = canConfirmResume(
            sessionId = sessionId,
            windowActive = windowActive,
            windowSessionId = windowSessionId,
            sessionRunning = sessionRunning,
            sessionDone = sessionDone,
            saving = saving,
            remainingMs = remainingMs,
        )

        assertTrue(can())
        assertFalse(can(sessionId = null))
        assertFalse(can(windowActive = false))
        assertFalse(can(windowSessionId = null))
        assertFalse(can(windowSessionId = "other"))
        assertFalse(can(sessionRunning = true))
        assertFalse(can(sessionDone = true))
        assertFalse(can(saving = true))
        assertFalse(can(remainingMs = 0L))
        assertFalse(can(remainingMs = -1L))
    }

    // ---- clock ----

    @Test
    fun clockReadsModeDefaultsBeforeASession() {
        assertEquals(0L, clockSeconds(null, SessionMode.STOPWATCH, 600))
        assertEquals(600L, clockSeconds(null, SessionMode.TIMER, 600))
        assertEquals(POMODORO_FOCUS_SEC, clockSeconds(null, SessionMode.POMODORO, 600))
        assertEquals(42L, clockSeconds(session(accumulatedSec = 42), SessionMode.TIMER, 600))
    }

    @Test
    fun clockCaptionShowsPomodoroRound() {
        assertEquals("ROUND 1 · FOCUS", clockCaption(null, SessionMode.POMODORO))
        assertNull(clockCaption(null, SessionMode.STOPWATCH))
        assertNull(clockCaption(session(), SessionMode.POMODORO))
        assertEquals("ROUND 1 · FOCUS", clockCaption(session(mode = SessionMode.POMODORO), SessionMode.STOPWATCH))
    }

    @Test
    fun clockScaleHoldsPreviousUntilNewTextIsMeasured() {
        val previous = ClockScaleTargets(active = 2.7f, dim = 5f)
        // New text length has no measured width yet: keep previous targets.
        assertEquals(previous, clockScaleTargets(null, running = true, shortSidePx = 1000f, previous = previous))
        assertEquals(previous, clockScaleTargets(0, running = true, shortSidePx = 1000f, previous = previous))
        // Once measured, use only the new text's own width.
        val next = clockScaleTargets(200, running = true, shortSidePx = 1000f, previous = previous)
        assertEquals(1.35f, next.active, 1e-5f)
        assertEquals(2.5f, next.dim, 1e-5f)
        // Not running: no active growth, but dimmed size still from measured width.
        val idle = clockScaleTargets(200, running = false, shortSidePx = 1000f, previous = previous)
        assertEquals(1f, idle.active, 1e-6f)
        assertEquals(2.5f, idle.dim, 1e-5f)
    }

    @Test
    fun clockScalesNeverShrink() {
        assertEquals(1f, clockActiveScale(false, 100f, 1000f), 1e-6f)
        assertEquals(1f, clockActiveScale(true, 0f, 1000f), 1e-6f)
        assertEquals(2.7f, clockActiveScale(true, 100f, 1000f), 1e-5f)
        assertEquals(1f, clockActiveScale(true, 900f, 1000f), 1e-6f)
        assertEquals(5f, clockDimScale(100f, 1000f, 2.7f), 1e-5f)
        assertEquals(2.7f, clockDimScale(0f, 1000f, 2.7f), 1e-6f)
        assertEquals(3f, clockDimScale(100f, 100f, 3f), 1e-6f)
    }

    // ---- paused / 15-minute window ----

    @Test
    fun pausedSessionOpensTheResumeWindowOnce() {
        val paused = session(running = false, pauseReason = PauseReason.LEFT_APP)
        assertTrue(needsResumeWindow(paused, saving = false, windowActive = false))
        assertFalse(needsResumeWindow(paused, saving = false, windowActive = true))
        assertFalse(needsResumeWindow(paused, saving = true, windowActive = false))
        assertFalse(needsResumeWindow(null, saving = false, windowActive = false))
        assertFalse(needsResumeWindow(session(running = true), saving = false, windowActive = false))
        assertFalse(needsResumeWindow(session(running = false), saving = false, windowActive = false))
        val doneTimer = session(
            mode = SessionMode.TIMER, running = false, accumulatedSec = 60, targetSec = 60,
            pauseReason = PauseReason.MANUAL,
        )
        assertFalse(needsResumeWindow(doneTimer, saving = false, windowActive = false))
    }

    @Test
    fun reviewCoversThePausedScreen() {
        assertTrue(showPausedScreen(windowActive = true, reviewOpen = false))
        assertFalse(showPausedScreen(windowActive = true, reviewOpen = true))
        assertFalse(showPausedScreen(windowActive = false, reviewOpen = false))
        assertTrue(showReviewScreen(windowActive = true, reviewOpen = true))
        assertFalse(showReviewScreen(windowActive = false, reviewOpen = true))
        assertFalse(showReviewScreen(windowActive = true, reviewOpen = false))
    }

    @Test
    fun liveListHangsFromThePausedPillWhileTheWindowIsOpen() {
        assertEquals(300f, liveListAnchorPx(true, 300f, 100f), 0f)
        assertEquals(100f, liveListAnchorPx(true, null, 100f), 0f)
        assertEquals(100f, liveListAnchorPx(false, 300f, 100f), 0f)
    }

    @Test
    fun timerDoneOnlyForFinishedTimers() {
        assertTrue(timerDone(session(mode = SessionMode.TIMER, accumulatedSec = 60, targetSec = 60)))
        assertFalse(timerDone(session(mode = SessionMode.TIMER, accumulatedSec = 59, targetSec = 60)))
        assertFalse(timerDone(session(mode = SessionMode.STOPWATCH, accumulatedSec = 60)))
        assertFalse(timerDone(null))
    }

    @Test fun sidewaysTopIconsReadSlidersFirstFromTheUsersTop() {
        val icons = listOf("sliders", "lock", "pencil", "dot")
        assertEquals(icons, sidewaysTopIconOrder(90, icons))
        assertEquals(listOf("dot", "pencil", "lock", "sliders"), sidewaysTopIconOrder(270, icons))
        assertEquals(icons, sidewaysTopIconOrder(0, icons))
    }

    @Test fun sidewaysClockGroupHangsFromTheUsersTopEdge() {
        assertEquals(-1f, sidewaysShiftSign(90), 0f)
        assertEquals(1f, sidewaysShiftSign(270), 0f)
        assertEquals(0f, sidewaysShiftSign(0), 0f)
        // 1000px wide, 300px group, clock grown 20px, 50px gap: centre 280px off.
        assertEquals(280f, sidewaysRestOffsetPx(1000f, 300f, 20f, 50f), 0f)
        assertEquals(0f, sidewaysRestOffsetPx(100f, 300f, 20f, 50f), 0f)
    }

    @Test fun sidewaysListDropsBelowThePillAndFitsTheRoomLeft() {
        val at90 = sidewaysListPlacement(90, 200f, 260f, 900f, 1000f, 10f, 20f, 100f)
        assertEquals(320f, at90.centerX, 0f) // its top edge at 270, past the pill
        assertEquals(900f, at90.centerY, 0f)
        assertEquals(710f, at90.roomPx, 0f)
        val at270 = sidewaysListPlacement(270, 740f, 800f, 900f, 1000f, 10f, 20f, 100f)
        assertEquals(680f, at270.centerX, 0f) // its top edge at 730, past the pill
        assertEquals(710f, at270.roomPx, 0f)
    }

    @Test fun sidewaysCancelTakesTheFadedSlotByTheControls() {
        assertEquals(CancelSlot.Library, sidewaysCancelSlot(90))
        assertEquals(CancelSlot.Camera, sidewaysCancelSlot(270))
        assertEquals(CancelSlot.None, sidewaysCancelSlot(0))
        assertEquals(CancelSlot.None, sidewaysCancelSlot(180))
    }
}
