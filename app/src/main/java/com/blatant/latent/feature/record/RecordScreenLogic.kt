package com.blatant.latent.feature.record

import android.content.pm.ActivityInfo
import androidx.compose.ui.unit.dp
import com.blatant.latent.record.ActiveSession
import com.blatant.latent.record.POMODORO_FOCUS_SEC
import com.blatant.latent.record.SessionMode
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/*
 * Pure decisions behind the Record screen: orientation, dimming, the clock and
 * the paused (15-minute resume window) state. No Compose and no views, so each
 * rule is unit tested in RecordScreenLogicTest.
 */

/** Length of the one-time "Dimming in N seconds" countdown. */
internal const val DIM_COUNTDOWN_SEC = 5

/** A touch this recent during the dim countdown cancels the dim entirely. */
internal const val DIM_CANCEL_TOUCH_MS = 400L

/** How often the idle wait re-checks the last touch. */
internal const val DIM_POLL_MS = 200L

/** Clock width as a share of the screen's short side: recording, and dimmed. */
internal const val CLOCK_ACTIVE_WIDTH = 0.27f
internal const val CLOCK_DIMMED_WIDTH = 0.50f

// ---- orientation -----------------------------------------------------------

/**
 * Snaps a raw OrientationEventListener reading (0..359) to the nearest quarter
 * turn: 0/90/180/270 clockwise from natural.
 */
internal fun snapDeviceOrientation(degrees: Int): Int = when (degrees) {
    in 45..134 -> 90
    in 135..224 -> 180
    in 225..314 -> 270
    else -> 0
}

/**
 * The Record screen (idle, actively recording, or priming a resume) follows
 * the sensor even with system auto-rotate off. Paused/resume, review and edit
 * stay portrait-locked.
 */
internal fun recordFollowsSensor(
    sessionActive: Boolean,
    running: Boolean,
    resumeWindowActive: Boolean,
    reviewOpen: Boolean,
    resumePriming: Boolean = false,
): Boolean = !reviewOpen && (resumePriming || (!resumeWindowActive && (!sessionActive || running)))

/** The orientation the UI follows: the sensor on Record, portrait while paused/review/edit. */
internal fun uiOrientationFor(followsSensor: Boolean, deviceOrientation: Int): Int =
    if (followsSensor) deviceOrientation else 0

/**
 * Upside down (180) is handled by turning the whole activity to reverse
 * portrait, so glyphs are not counter-rotated in that pose.
 */
internal fun glyphOrientationFor(uiOrientation: Int): Int =
    if (uiOrientation == 180) 0 else uiOrientation

/** Record is locked to portrait, flipping to reverse portrait only when upside down. */
internal fun requestedOrientationFor(uiOrientation: Int): Int =
    if (uiOrientation == 180) {
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
    } else {
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

internal fun isSideways(uiOrientation: Int): Boolean = uiOrientation == 90 || uiOrientation == 270

/** Gap between the user's top edge and the clock when the phone is sideways. */
internal val SIDEWAYS_CLOCK_TOP = 28.dp

/**
 * Which way (device x) the clock group slides to reach the user's top edge:
 * at 90 the user's top is the device's left edge, at 270 its right edge.
 */
internal fun sidewaysShiftSign(glyphOrientation: Int): Float = when (glyphOrientation) {
    90 -> -1f
    270 -> 1f
    else -> 0f
}

/**
 * Distance (device x, unsigned) from the screen centre to the clock group's
 * centre so that, turned sideways, the group's top edge as the user sees it
 * (including [clockGrowthPx], what the scaled clock pokes out above its box)
 * sits [topGapPx] below the user's top edge. Never negative.
 */
internal fun sidewaysRestOffsetPx(
    rootWidthPx: Float,
    groupHeightPx: Float,
    clockGrowthPx: Float,
    topGapPx: Float,
): Float = (rootWidthPx / 2f - topGapPx - clockGrowthPx - groupHeightPx / 2f).coerceAtLeast(0f)

/**
 * Sideways, the Locked In list drops below the pill as the user sees it: along
 * device +x at 90, device -x at 270. Returns the card's centre (device px,
 * root-relative) for a card whose height (user vertical) is [cardHeightPx],
 * and the room (px) left for it between the pill and the user's bottom edge.
 */
internal fun sidewaysListPlacement(
    uiOrientation: Int,
    pillLeft: Float,
    pillRight: Float,
    pillCenterY: Float,
    rootWidthPx: Float,
    gapPx: Float,
    marginPx: Float,
    cardHeightPx: Float,
): SidewaysListPlacement = if (uiOrientation == 270) {
    SidewaysListPlacement(
        centerX = pillLeft - gapPx - cardHeightPx / 2f,
        centerY = pillCenterY,
        roomPx = (pillLeft - gapPx - marginPx).coerceAtLeast(0f),
    )
} else {
    SidewaysListPlacement(
        centerX = pillRight + gapPx + cardHeightPx / 2f,
        centerY = pillCenterY,
        roomPx = (rootWidthPx - pillRight - gapPx - marginPx).coerceAtLeast(0f),
    )
}

/** Which bottom-row slot the sideways X (cancel) takes while recording. */
internal enum class CancelSlot { None, Library, Camera }

/**
 * At 90 the library slot (device left) is the user's top-left; at 270 the
 * camera slot (device right) is the user's top-right. Both corners sit by the
 * record controls and opposite the top icons. Portrait has no X here.
 */
internal fun sidewaysCancelSlot(uiOrientation: Int): CancelSlot = when (uiOrientation) {
    90 -> CancelSlot.Library
    270 -> CancelSlot.Camera
    else -> CancelSlot.None
}

internal data class SidewaysListPlacement(val centerX: Float, val centerY: Float, val roomPx: Float)

/**
 * Top icons sideways, in device-x order. At 90 device x runs down the user's
 * screen, so the portrait order reads top to bottom as is; at 270 it runs up,
 * so the row is reversed to keep sliders, lock, pencil, dot from the top.
 */
internal fun <T> sidewaysTopIconOrder(uiOrientation: Int, icons: List<T>): List<T> =
    if (uiOrientation == 270) icons.asReversed() else icons

// ---- dimming ---------------------------------------------------------------

/**
 * One idle-to-dim cycle. Waits until nothing has touched the screen for
 * [idleMs], then (only if [claimNotice] grants the one-time hint) counts down
 * [countdownSec] seconds through [onCountdown]. Returns true when the screen
 * should dim, false when a touch during the countdown cancelled it.
 *
 * Clock and sleeping are injected so the rules can be tested without time.
 */
internal suspend fun runDimCycle(
    idleMs: Long,
    lastTouchMs: () -> Long,
    nowMs: () -> Long,
    sleep: suspend (Long) -> Unit,
    claimNotice: suspend () -> Boolean,
    onCountdown: (Int?) -> Unit,
    countdownSec: Int = DIM_COUNTDOWN_SEC,
): Boolean {
    // wait until you stop touching it
    while (nowMs() - lastTouchMs() < idleMs) {
        sleep(DIM_POLL_MS)
    }
    // The "Dimming in N seconds" notice is only shown when [claimNotice] grants
    // it (once per recording session); otherwise the dim happens silently.
    if (claimNotice()) {
        for (i in countdownSec downTo 1) {
            onCountdown(i)
            sleep(1_000)
            // a touch during the countdown cancels the dim entirely
            if (nowMs() - lastTouchMs() < DIM_CANCEL_TOUCH_MS) {
                onCountdown(null)
                return false
            }
        }
        onCountdown(null)
    }
    return true
}

/** Auto-dim only runs while the clock runs, the pref is on, the pane is closed and dimming is possible. */
internal fun autoDimAllowed(running: Boolean, autoDim: Boolean, displayPaneOpen: Boolean, neverDims: Boolean): Boolean =
    running && autoDim && !displayPaneOpen && !neverDims

/**
 * Alpha of a layer that is fully lit at [progress] 0 and lands on [dimmedAlpha]
 * at [progress] 1.
 */
internal fun dimLayerAlpha(dimmedAlpha: Float, progress: Float): Float =
    1f + (dimmedAlpha - 1f) * progress

/** Alpha of the full-screen black layer that dims every non-clock pixel. */
internal fun blackLayerAlpha(nonClockAlpha: Float, progress: Float): Float =
    progress * (1f - nonClockAlpha).coerceIn(0f, 1f)

/**
 * Whether the hidden viewfinder should stop streaming: only for a real idle
 * dim (not the settings pane's live dim preview) whose fade has fully finished
 * and whose Video Brightness is 0, where the opaque black layer hides it.
 */
internal fun shouldSuspendPreview(
    dimmed: Boolean,
    dimProgress: Float,
    previewing: Boolean,
    videoBrightness: Float,
): Boolean = dimmed && !previewing && dimProgress >= 1f && videoBrightness <= 0f

/**
 * The window backlight while a dim fades in or out: null (no override) at
 * [progress] 0, otherwise linear from the phone's own [from] to [to].
 */
internal fun dimBacklight(from: Float, to: Float, progress: Float): Float? =
    if (progress <= 0f) null else from + (to - from) * progress

// ---- clock -----------------------------------------------------------------

/** What the big clock reads, before and during a session. */
internal fun clockSeconds(session: ActiveSession?, mode: SessionMode, timerSec: Long): Long =
    session?.displaySec ?: when (mode) {
        SessionMode.STOPWATCH -> 0L
        SessionMode.TIMER -> timerSec
        SessionMode.POMODORO -> POMODORO_FOCUS_SEC
    }

/** The caption under the clock: the pomodoro phase, or round 1 before a pomodoro starts. */
internal fun clockCaption(session: ActiveSession?, mode: SessionMode): String? =
    session?.phaseLabel
        ?: if (session == null && mode == SessionMode.POMODORO) "ROUND 1 · FOCUS" else null

internal data class ClockScaleTargets(val active: Float = 1f, val dim: Float = 1f)

/**
 * Scale targets for the current clock text. [measuredForKey] must be the width
 * captured for *this* text/style key; when a new key (longer text such as
 * 59:59 -> 1:00:00, or 9:59 -> 10:00) has not been measured yet, hold the
 * previous targets instead of scaling against the previous text's width.
 */
internal fun clockScaleTargets(
    measuredForKey: Int?,
    running: Boolean,
    shortSidePx: Float,
    previous: ClockScaleTargets,
): ClockScaleTargets {
    if (measuredForKey == null || measuredForKey <= 0) return previous
    val ref = measuredForKey.toFloat()
    val active = clockActiveScale(running, ref, shortSidePx)
    val dim = clockDimScale(ref, shortSidePx, active)
    return ClockScaleTargets(active, dim)
}

/** Clock scale while recording: about [CLOCK_ACTIVE_WIDTH] of the short side, never shrinking. */
internal fun clockActiveScale(running: Boolean, clockRefWidthPx: Float, shortSidePx: Float): Float =
    if (running && clockRefWidthPx > 0f && shortSidePx > 0f) {
        (CLOCK_ACTIVE_WIDTH * shortSidePx / clockRefWidthPx).coerceAtLeast(1f)
    } else 1f

/** Clock scale while dimmed: about [CLOCK_DIMMED_WIDTH] of the short side, never below [activeScale]. */
internal fun clockDimScale(clockRefWidthPx: Float, shortSidePx: Float, activeScale: Float): Float =
    if (clockRefWidthPx > 0f && shortSidePx > 0f) {
        (CLOCK_DIMMED_WIDTH * shortSidePx / clockRefWidthPx).coerceAtLeast(activeScale)
    } else activeScale

// ---- paused / resume window ------------------------------------------------

/**
 * A paused session always lives in the 15-minute resume window, so leaving the
 * app or a restored-after-kill session lands on the paused screen. True when the
 * window still has to be opened for [session].
 */
internal fun needsResumeWindow(session: ActiveSession?, saving: Boolean, windowActive: Boolean): Boolean =
    session != null && !session.running && session.pauseReason != null && !session.done &&
        !saving && !windowActive

/**
 * The paused screen shows while the window is open, unless review covers it or
 * Resume has sent the live Record page into its 3-2-1 priming countdown.
 */
internal fun showPausedScreen(
    windowActive: Boolean,
    reviewOpen: Boolean,
    resumePriming: Boolean = false,
): Boolean = windowActive && !reviewOpen && !resumePriming

/** Review only exists inside an open window. */
internal fun showReviewScreen(windowActive: Boolean, reviewOpen: Boolean): Boolean =
    reviewOpen && windowActive

/** Where the Locked In list hangs from: the paused screen's pill while the window is open. */
internal fun liveListAnchorPx(windowActive: Boolean, pausedPillBottomPx: Float?, pillBottomPx: Float): Float =
    if (windowActive) pausedPillBottomPx ?: pillBottomPx else pillBottomPx

/** Length of the 3-2-1 priming countdown before a recording starts or resumes. */
internal const val RECORD_COUNTDOWN_SEC = 3

/** Single-flight guard: one countdown per paused session, even on double taps. */
internal fun canStartResumeCountdown(priming: Boolean, jobActive: Boolean): Boolean =
    !priming && !jobActive

/**
 * Final gate before a completed countdown may resume the paused session. A
 * cancelled/backgrounded run, an open sheet/review/pane, or an expired window
 * must never resume or start capture.
 */
internal fun shouldConfirmResumeOnCountdownEnd(
    countdownActive: Boolean,
    blocked: Boolean,
    canConfirm: Boolean,
): Boolean = countdownActive && !blocked && canConfirm

/**
 * Reusable priming countdown for starting or resuming a recording. Reports each
 * whole second through [onCountdown] (3, 2, 1), clears it with null when the
 * countdown ends, and only calls [onFinished] after every second elapsed while
 * the coroutine is still active. Cancelling the coroutine (Cancel/review/open
 * pane, leaving the screen, app background) clears the display and never calls
 * [onFinished], so a paused recording is not resumed after cancellation.
 *
 * Clock and sleeping are injected so the rules can be tested without time, like
 * [runDimCycle].
 */
internal suspend fun runRecordCountdown(
    sleep: suspend (Long) -> Unit,
    onCountdown: (Int?) -> Unit,
    onFinished: () -> Unit,
    countdownSec: Int = RECORD_COUNTDOWN_SEC,
): Boolean {
    require(countdownSec > 0) { "countdownSec must be positive" }
    var completed = false
    try {
        for (i in countdownSec downTo 1) {
            onCountdown(i)
            sleep(1_000L)
        }
        currentCoroutineContext().ensureActive()
        completed = true
    } finally {
        onCountdown(null)
    }
    if (completed) onFinished()
    return completed
}

/**
 * Whether the resume countdown may still confirm: the SAME paused session must
 * still own the open resume window, with time left, not already running/done,
 * and not being saved. Anything else (window expired, session switched, save
 * started) cancels the resume instead of touching the recording.
 */
internal fun canConfirmResume(
    sessionId: String?,
    windowActive: Boolean,
    windowSessionId: String?,
    sessionRunning: Boolean,
    sessionDone: Boolean,
    saving: Boolean,
    remainingMs: Long,
): Boolean =
    sessionId != null &&
        windowActive &&
        windowSessionId == sessionId &&
        !sessionRunning &&
        !sessionDone &&
        !saving &&
        remainingMs > 0L

/** A ringing timer: a TIMER session that has reached its target. */
internal fun timerDone(session: ActiveSession?): Boolean =
    session?.let { it.done && it.mode == SessionMode.TIMER } == true
