package com.blatant.latent.record

import android.content.Context

/**
 * The in-flight session, on disk.
 *
 * The clock used to live only in memory, so anything that killed the process —
 * the battery saver, a low-memory kill, an app update — took the session with it.
 * This writes the clock to a tiny SharedPreferences file on every state change
 * (and every few ticks), which is synchronous and therefore survives a kill at
 * any moment; DataStore is async and would lose the tail.
 *
 * Only the clock is stored. The clip's path is derived from the session id by
 * [CameraRecorder], so a restored session can still find whatever the encoder
 * managed to write.
 */
object LiveSessionStore {

    private const val FILE = "live_session"
    private const val KEY = "active"

    /** Nothing older than this is worth resuming: it is last week's ghost. */
    private const val MAX_AGE_SEC = 24L * 60 * 60

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun save(context: Context?, session: ActiveSession?) {
        val c = context ?: return
        val editor = prefs(c).edit()
        if (session == null) {
            editor.remove(KEY).commit()
            return
        }
        val fields = listOf(
            session.id,
            session.mode.name,
            if (session.cameraOn) "1" else "0",
            session.startedAtSec.toString(),
            session.accumulatedSec.toString(),
            session.targetSec?.toString() ?: "",
            session.phase.name,
            session.phaseRound.toString(),
            session.phaseElapsedSec.toString(),
            if (session.running) "1" else "0",
            session.pauseReason?.name ?: "",
            session.pausedAtSec?.toString() ?: "",
            session.startOrientationDegrees.toString(),
            session.endedAtSec?.toString() ?: "",
        )
        editor.putString(KEY, fields.joinToString("|")).commit()
    }

    fun clear(context: Context?) {
        val c = context ?: return
        prefs(c).edit().remove(KEY).apply()
    }

    /**
     * A session left behind by a process that died. It always comes back paused:
     * the clock was running, but the camera was not, and pretending otherwise
     * would silently bank time nobody spent.
     */
    fun load(context: Context?, nowSec: Long): ActiveSession? {
        val c = context ?: return null
        val raw = prefs(c).getString(KEY, null) ?: return null
        val f = raw.split("|")
        if (f.size < 12) { clear(c); return null }
        return runCatching {
            val started = f[3].toLong()
            if (nowSec - started > MAX_AGE_SEC) { clear(c); return null }
            val accumulated = f[4].toLong()
            if (accumulated <= 0 && f[9] == "0" && f[7] == "0") { clear(c); return null }
            ActiveSession(
                id = f[0],
                mode = SessionMode.valueOf(f[1]),
                cameraOn = f[2] == "1",
                startedAtSec = started,
                accumulatedSec = accumulated,
                running = false,
                targetSec = f[5].toLongOrNull(),
                phase = runCatching { PomodoroPhase.valueOf(f[6]) }.getOrDefault(PomodoroPhase.FOCUS),
                phaseRound = f[7].toIntOrNull() ?: 1,
                phaseElapsedSec = f[8].toLongOrNull() ?: 0L,
                leftApp = true,
                pauseReason = PauseReason.LEFT_APP,
                // The 15 minute grace starts when you next open the app, not when
                // the process was killed — otherwise a night of battery saving
                // would silently finish the session for you.
                pausedAtSec = nowSec,
                endedAtSec = f.getOrNull(13)?.toLongOrNull() ?: f.getOrNull(11)?.toLongOrNull(),
                startOrientationDegrees = f.getOrNull(12)?.toIntOrNull() ?: 0,
            )
        }.getOrNull()
    }
}
