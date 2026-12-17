package com.blatant.latent.record

import android.content.Context
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

/** How long a stopped session can be resumed before it saves itself. */
const val RESUME_WINDOW_MS = 15L * 60L * 1000L

/**
 * The 15-minute resume window after tapping stop/finish on a session. The
 * session id, deadline epoch ms, remaining seconds and unfinished clip info are
 * exposed so the UI can draw a countdown with Resume / Save actions.
 */
data class ResumeWindowState(
    val active: Boolean = false,
    val sessionId: String? = null,
    val deadlineMs: Long = 0L,
    val remainingSec: Long = 0L,
    /** The unfinished clip on disk, when one already exists. */
    val clipPath: String? = null,
    /**
     * Changes whenever the clip at [clipPath] is rewritten in place (each pause
     * stitches new footage into the same file), so players reload it.
     */
    val clipVersion: Long = 0L,
    /** Snapshot of the stopped session, used to save even if in-memory state is gone. */
    val durationSec: Long = 0L,
    val startedAtSec: Long = 0L,
    /** The moment recording actually stopped, kept even if the save happens later. */
    val endedAtSec: Long? = null,
) {
    /** Wall-clock milliseconds left before the automatic save. */
    fun remainingMs(nowMs: Long = System.currentTimeMillis()): Long =
        if (!active) 0L else (deadlineMs - nowMs).coerceAtLeast(0L)
}

/**
 * Owns the persisted resume-window state. Timers are driven from the deadline
 * epoch (wall clock), never from a coroutine delay alone, and an exact-deadline
 * WorkManager job backs up the in-process ticker so the save still happens
 * with the screen off, app backgrounded or process killed.
 */
object ResumeWindow {

    private const val TAG = "ResumeWindow"
    const val WORK_NAME = "latent-resume-window-autosave"
    private const val WORK_TAG = "latent-resume-window"

    private val _state = MutableStateFlow(ResumeWindowState())
    val state: StateFlow<ResumeWindowState> = _state.asStateFlow()

    /** Opens a window for [session], persisting it and scheduling the deadline save. */
    @Synchronized
    fun open(
        context: Context,
        session: ActiveSession,
        clipPath: String?,
        /** Wall-clock ms the session stopped (pause tap or leaving the app). */
        stoppedAtMs: Long = System.currentTimeMillis(),
    ): ResumeWindowState {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val deadline = deadlineFrom(stoppedAtMs, now)
        val left = (deadline - now).coerceAtLeast(0L)
        val stoppedAtSec = minOf(stoppedAtMs, now) / 1000L
        val state = ResumeWindowState(
            active = true,
            sessionId = session.id,
            deadlineMs = deadline,
            remainingSec = (left + 999L) / 1000L,
            clipPath = clipPath,
            clipVersion = clipVersionOf(clipPath),
            durationSec = session.accumulatedSec,
            startedAtSec = session.startedAtSec,
            endedAtSec = session.endedAtSec ?: session.pausedAtSec ?: stoppedAtSec,
        )
        ResumeWindowStore.save(app, state)
        _state.value = state
        scheduleAutoSave(app, deadline)
        return state
    }

    /**
     * The one 15-minute deadline, counted from the moment the session stopped.
     * A stop time in the future (clock skew) is clamped to now.
     */
    fun deadlineFrom(stoppedAtMs: Long, nowMs: Long = System.currentTimeMillis()): Long =
        minOf(stoppedAtMs, nowMs) + RESUME_WINDOW_MS

    private fun clipVersionOf(path: String?): Long =
        path?.let { runCatching { java.io.File(it).let { f -> f.lastModified() * 31 + f.length() } }.getOrNull() } ?: 0L

    /** Records the closed clip once the encoder has flushed (path known late). */
    @Synchronized
    fun updateClip(context: Context, sessionId: String, clipPath: String?) {
        if (clipPath == null) return
        val app = context.applicationContext
        val stored = ResumeWindowStore.load(app)
        if (stored?.sessionId == sessionId) ResumeWindowStore.save(app, stored.copy(clipPath = clipPath))
        val cur = _state.value
        if (cur.active && cur.sessionId == sessionId) {
            _state.value = cur.copy(clipPath = clipPath, clipVersion = clipVersionOf(clipPath))
        }
    }

    /** Restores a persisted window (active if the deadline has not passed). */
    @Synchronized
    fun restore(context: Context, nowMs: Long = System.currentTimeMillis()): ResumeWindowState? {
        val app = context.applicationContext
        val stored = ResumeWindowStore.load(app) ?: return null
        val left = stored.deadlineMs - nowMs
        val state = stored.copy(
            active = left > 0L,
            remainingSec = if (left > 0L) (left + 999L) / 1000L else 0L,
            clipVersion = clipVersionOf(stored.clipPath),
        )
        _state.value = state
        return state
    }

    /** Reads the persisted window without publishing it to [state]. */
    fun peekStored(context: Context): ResumeWindowState? =
        ResumeWindowStore.load(context.applicationContext)

    @Synchronized
    fun clear(context: Context) {
        val app = context.applicationContext
        ResumeWindowStore.clear(app)
        _state.value = ResumeWindowState()
        cancelAutoSave(app)
    }

    /** Refreshes [ResumeWindowState.remainingSec] from the deadline epoch. */
    fun updateRemaining(nowMs: Long = System.currentTimeMillis()): Long {
        val cur = _state.value
        if (!cur.active || cur.sessionId == null) return 0L
        val left = (cur.deadlineMs - nowMs).coerceAtLeast(0L)
        val sec = if (left > 0L) (left + 999L) / 1000L else 0L
        if (sec != cur.remainingSec) _state.value = cur.copy(remainingSec = sec)
        return sec
    }

    /** Enqueues/replaces the one exact-deadline auto-save job. */
    fun scheduleAutoSave(context: Context, deadlineMs: Long) {
        val app = context.applicationContext
        runCatching {
            val delayMs = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(0L)
            val request = OneTimeWorkRequestBuilder<ResumeWindowWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .addTag(WORK_TAG)
                .build()
            WorkManager.getInstance(app).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }.onFailure { Log.w(TAG, "resume auto-save scheduling failed", it) }
    }

    fun cancelAutoSave(context: Context) {
        runCatching {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
        }.onFailure { Log.w(TAG, "resume auto-save cancel failed", it) }
    }
}

/**
 * Small synchronous SharedPreferences mirror (same reasoning as
 * [LiveSessionStore]): a process kill right after stop must not lose the
 * window, and DataStore writes are async.
 */
internal object ResumeWindowStore {

    private const val FILE = "resume_window"
    private const val KEY_SESSION = "session_id"
    private const val KEY_DEADLINE = "deadline_ms"
    private const val KEY_CLIP = "clip_path"
    private const val KEY_DURATION = "duration_sec"
    private const val KEY_STARTED = "started_at_sec"
    private const val KEY_ENDED = "ended_at_sec"

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun save(context: Context, state: ResumeWindowState) {
        val editor = prefs(context).edit()
        editor.putString(KEY_SESSION, state.sessionId)
        editor.putLong(KEY_DEADLINE, state.deadlineMs)
        editor.putString(KEY_CLIP, state.clipPath)
        editor.putLong(KEY_DURATION, state.durationSec)
        editor.putLong(KEY_STARTED, state.startedAtSec)
        state.endedAtSec?.let { editor.putLong(KEY_ENDED, it) } ?: editor.remove(KEY_ENDED)
        editor.commit()
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().commit()
    }

    fun load(context: Context): ResumeWindowState? {
        val p = prefs(context)
        val id = p.getString(KEY_SESSION, null) ?: return null
        val deadline = p.getLong(KEY_DEADLINE, 0L)
        if (deadline <= 0L) {
            prefs(context).edit().clear().commit()
            return null
        }
        return ResumeWindowState(
            active = true,
            sessionId = id,
            deadlineMs = deadline,
            remainingSec = 0L,
            clipPath = p.getString(KEY_CLIP, null),
            durationSec = p.getLong(KEY_DURATION, 0L),
            startedAtSec = p.getLong(KEY_STARTED, 0L),
            endedAtSec = if (p.contains(KEY_ENDED)) p.getLong(KEY_ENDED, 0L).takeIf { it > 0L } else null,
        )
    }
}
