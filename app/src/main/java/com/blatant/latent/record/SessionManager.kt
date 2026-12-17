package com.blatant.latent.record

import com.blatant.latent.data.Session
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import java.util.UUID

enum class SessionMode { STOPWATCH, TIMER, POMODORO }

enum class PomodoroPhase { FOCUS, BREAK }

/** Why the clock is stopped: you walked away, or you pressed Pause yourself. */
enum class PauseReason { LEFT_APP, MANUAL }

/** Pomodoro rhythm: 25 minutes of focus, 5 minutes to breathe. */
const val POMODORO_FOCUS_SEC = 25L * 60
const val POMODORO_BREAK_SEC = 5L * 60

/** How long a paused session waits for you before it finishes on its own. */
const val LEFT_APP_GRACE_SEC = 15L * 60

data class ActiveSession(
    val id: String,
    val mode: SessionMode,
    val cameraOn: Boolean,
    val startedAtSec: Long,
    /**
     * Seconds of real work banked so far. Grows only while [running], and
     * never during a pomodoro break: a break is rest, not work.
     */
    val accumulatedSec: Long,
    val running: Boolean,
    /** Timer mode only: the goal you set before you started. */
    val targetSec: Long?,
    val phase: PomodoroPhase,
    val phaseRound: Int,
    /** Seconds spent in the current pomodoro phase. */
    val phaseElapsedSec: Long = 0,
    /** true while you are away: "You left Latent, session paused". */
    val leftApp: Boolean,
    /** Set whenever the clock stops; null while it runs. */
    val pauseReason: PauseReason? = null,
    /** Wall-clock second the clock stopped; drives the 15 minute grace. */
    val pausedAtSec: Long? = null,
    /** Wall-clock second recording actually stopped (cleared when resumed). */
    val endedAtSec: Long? = null,
    /**
     * Physical device orientation (0/90/180/270 clockwise) when recording
     * started. Locks the saved clip's orientation for the whole session: 90/270
     * -> landscape 1920x1080 upright clip, 0 -> portrait 1080x1920. Rotation
     * mid-session never changes it.
     */
    val startOrientationDegrees: Int = 0,
) {
    /**
     * What the big clock shows. A stopwatch counts up, a timer counts down to
     * its goal, a pomodoro counts down the current phase.
     */
    val displaySec: Long
        get() = when (mode) {
            SessionMode.STOPWATCH -> accumulatedSec
            SessionMode.TIMER -> ((targetSec ?: 0L) - accumulatedSec).coerceAtLeast(0)
            SessionMode.POMODORO -> (phaseLengthSec - phaseElapsedSec).coerceAtLeast(0)
        }

    val phaseLengthSec: Long
        get() = if (phase == PomodoroPhase.FOCUS) POMODORO_FOCUS_SEC else POMODORO_BREAK_SEC

    /** A timer that has reached its goal. Stopwatches and pomodoros never are. */
    val done: Boolean
        get() = mode == SessionMode.TIMER && targetSec != null && accumulatedSec >= targetSec

    /** Frames are only worth keeping while you are actually working. */
    val capturing: Boolean
        get() = running && cameraOn && !(mode == SessionMode.POMODORO && phase == PomodoroPhase.BREAK)

    /** "ROUND 2 · FOCUS" / "ROUND 2 · BREAK", or null outside pomodoro — iOS's style. */
    val phaseLabel: String?
        get() = if (mode != SessionMode.POMODORO) null else {
            val name = if (phase == PomodoroPhase.FOCUS) "FOCUS" else "BREAK"
            "ROUND $phaseRound · $name"
        }
}

/**
 * The clock that outlives the screen. Holds the one running session in memory,
 * ticks it, and lets the foreground service, the record screen and the
 * notification all read the same truth.
 *
 * It knows nothing about cameras or databases; [RecordController] wraps it
 * with the camera and the saving, so prefer that from UI code.
 */
object SessionManager {

    private val _state = MutableStateFlow<ActiveSession?>(null)
    val state: StateFlow<ActiveSession?> = _state.asStateFlow()

    /** Optional hook fired with the finished (media-less) session. */
    var onFinished: ((Session) -> Unit)? = null

    /** Needed to write the in-flight session to disk; set from Application. */
    private var appContext: android.content.Context? = null
    private var ticksSinceSave = 0

    fun attach(context: android.content.Context) {
        appContext = context.applicationContext
    }

    /** Writes the clock to disk so a process kill cannot erase the session. */
    private fun persist() {
        LiveSessionStore.save(appContext, _state.value)
    }

    /**
     * Brings back a session whose process died (battery saver, low memory, an
     * update). Returns true when something was restored, so the app can send you
     * to the record screen instead of Home.
     */
    fun restoreLeftover(): Boolean {
        if (_state.value != null) return false
        val ctx = appContext
        val restored = LiveSessionStore.load(ctx, nowSec())
        if (restored == null) {
            if (ctx != null) RecordController.onAppStarted(ctx)
            return false
        }
        _state.value = restored
        if (ctx != null) RecordController.onAppStarted(ctx)
        return true
    }

    /**
     * Used by the resume-window restore/worker path to reload the clock from
     * disk without re-entering [restoreLeftover] and its startup hook.
     */
    internal fun restoreFromDiskIfNeeded(): ActiveSession? {
        _state.value?.let { return it }
        val ctx = appContext ?: return null
        val restored = LiveSessionStore.load(ctx, nowSec()) ?: return null
        _state.value = restored
        return restored
    }

    private fun nowSec() = System.currentTimeMillis() / 1000

    fun start(
        mode: SessionMode = SessionMode.STOPWATCH,
        cameraOn: Boolean = true,
        targetSec: Long? = null,
        startOrientationDegrees: Int = 0,
    ): ActiveSession {
        if (_state.value != null) finish()
        val s = ActiveSession(
            id = UUID.randomUUID().toString(),
            mode = mode,
            cameraOn = cameraOn,
            startedAtSec = nowSec(),
            accumulatedSec = 0,
            running = true,
            targetSec = if (mode == SessionMode.TIMER) targetSec else null,
            phase = PomodoroPhase.FOCUS,
            phaseRound = 1,
            leftApp = false,
            startOrientationDegrees = ((startOrientationDegrees % 360) + 360) % 360,
        )
        _state.value = s
        persist()
        return s
    }

    /** Turns filming on or off for the running session; the clock is untouched. */
    fun setCameraOn(on: Boolean) = mutate {
        if (it.cameraOn == on) it else it.copy(cameraOn = on)
    }

    fun pause(atSec: Long? = null) = mutate {
        if (!it.running) it
        else {
            val at = atSec ?: nowSec()
            it.copy(
                running = false,
                pauseReason = PauseReason.MANUAL,
                pausedAtSec = at,
                endedAtSec = it.endedAtSec ?: at,
            )
        }
    }

    fun resume() = mutate {
        if (it.done) it
        else it.copy(
            running = true,
            leftApp = false,
            pauseReason = null,
            pausedAtSec = null,
            endedAtSec = null,
        )
    }

    /** Called when the app leaves the foreground: the clock stops, honestly. */
    fun onAppBackground() = mutate {
        val at = it.pausedAtSec ?: nowSec()
        it.copy(
            running = false,
            leftApp = true,
            // If you paused yourself, keep that reason; leaving only adds the grace clock.
            pauseReason = it.pauseReason ?: PauseReason.LEFT_APP,
            // keep the first moment you left if you were already paused
            pausedAtSec = at,
            endedAtSec = it.endedAtSec ?: at,
        )
    }

    /**
     * You came back. The clock stays stopped until you choose Resume on the
     * paused-recording screen (the resume window opened when you left).
     */
    fun onAppForeground() = mutate { it.copy(leftApp = false) }

    /** Seconds the session has been sitting paused, or 0 while it runs. */
    fun pausedForSec(): Long {
        val s = _state.value ?: return 0
        val at = s.pausedAtSec ?: return 0
        return (nowSec() - at).coerceAtLeast(0)
    }

    /** One second of time. Driven by the service's ticker. */
    fun tick() = _state.update { s ->
        if (s == null || !s.running) return@update s
        if (++ticksSinceSave >= 10) {
            ticksSinceSave = 0
            LiveSessionStore.save(appContext, s)
        }
        when (s.mode) {
            SessionMode.STOPWATCH -> s.copy(accumulatedSec = s.accumulatedSec + 1)
            SessionMode.TIMER -> {
                val next = s.copy(accumulatedSec = s.accumulatedSec + 1)
                if (next.done) {
                    val at = nowSec()
                    next.copy(running = false, pausedAtSec = at, endedAtSec = at)
                } else next
            }
            SessionMode.POMODORO -> {
                val worked = if (s.phase == PomodoroPhase.FOCUS) 1 else 0
                val next = s.copy(
                    accumulatedSec = s.accumulatedSec + worked,
                    phaseElapsedSec = s.phaseElapsedSec + 1,
                )
                when {
                    next.phaseElapsedSec < next.phaseLengthSec -> next
                    next.phase == PomodoroPhase.FOCUS ->
                        next.copy(phase = PomodoroPhase.BREAK, phaseElapsedSec = 0)
                    else -> next.copy(
                        phase = PomodoroPhase.FOCUS,
                        phaseRound = next.phaseRound + 1,
                        phaseElapsedSec = 0,
                    )
                }
            }
        }
    }

    /** Ends the session and hands back the finished piece of work. */
    fun finish(): Session? {
        // getAndUpdate makes finish race-safe: only one caller wins the session
        val s = _state.getAndUpdate { null } ?: return null
        LiveSessionStore.clear(appContext)
        val session = Session(
            id = s.id,
            startedAtSec = s.startedAtSec,
            durationSec = s.accumulatedSec,
            endedAtSec = s.endedAtSec ?: s.pausedAtSec ?: nowSec(),
            tag = null,
        )
        onFinished?.invoke(session)
        return session
    }

    fun cancel() {
        _state.value = null
        LiveSessionStore.clear(appContext)
    }

    private inline fun mutate(transform: (ActiveSession) -> ActiveSession) {
        _state.update { it?.let(transform) }
        persist()
    }
}
