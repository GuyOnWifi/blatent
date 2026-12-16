package com.blatant.latent.record

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.blatant.latent.data.Prefs
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.local.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The one place a session begins and ends. Wraps [SessionManager] (the clock)
 * with everything around it: the camera, the foreground service, quiet
 * notifications, and saving the finished work to Room and then the cloud.
 *
 * The record screen, the notification's Finish button and the service's
 * auto-finish all come through here, so a session is saved exactly once.
 *
 * Stopping a running session opens a 15-minute [ResumeWindow] instead of
 * saving immediately: the same session stays alive (paused) and can be resumed
 * with its clock, clip and timelapse intact, or saved at any time / when the
 * deadline passes.
 */
object RecordController {

    private const val TAG = "RecordController"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _finishedId = MutableStateFlow<String?>(null)
    /**
     * The id of a session that just finished and was saved, waiting for the
     * record screen to open the editor. Call [consumeFinished] once you have.
     */
    val finishedId: StateFlow<String?> = _finishedId.asStateFlow()

    private val _saving = MutableStateFlow(false)
    /** true while the timelapse is being closed and the session written. */
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    private val _notificationsSilenced = MutableStateFlow(false)
    /** true while we hold Do Not Disturb on your behalf. */
    val notificationsSilenced: StateFlow<Boolean> = _notificationsSilenced.asStateFlow()

    private val _stopping = MutableStateFlow(false)
    /**
     * true between Stop/Pause and the resume window opening (the clock is already
     * paused while the timelapse segment closes). The UI must not flash the old
     * paused card, or offer its Finish button, in that gap.
     */
    val stopping: StateFlow<Boolean> = _stopping.asStateFlow()

    /** The 15-minute resume window state for the UI (countdown + actions). */
    val resumeWindow: StateFlow<ResumeWindowState> = ResumeWindow.state

    private var priorInterruptionFilter: Int? = null
    private var resumeTickerJob: Job? = null
    private val finalizeMutex = Mutex()

    fun consumeFinished() {
        _finishedId.value = null
    }

    /**
     * Starts the clock, the camera (if it is on and allowed) and the
     * foreground service. Call from the foreground; Android only lets a
     * camera service start while you are looking at the app.
     */
    fun start(
        context: Context,
        mode: SessionMode,
        targetSec: Long?,
        cameraOn: Boolean,
        startOrientationDegrees: Int = 0,
    ) {
        val app = context.applicationContext
        CameraRecorder.init(app)
        val withCamera = cameraOn && CameraRecorder.hasPermission(app)
        val session = SessionManager.start(
            mode = mode,
            cameraOn = withCamera,
            targetSec = targetSec,
            startOrientationDegrees = startOrientationDegrees,
        )
        if (withCamera) CameraRecorder.beginSession(session.id)
        silenceNotifications(app)
        ContextCompat.startForegroundService(app, Intent(app, SessionService::class.java))
        goLive(session.id)
    }

    private var presenceJob: Job? = null

    /**
     * Shows you in friends' "locked in" strip while a session runs: start, then a
     * heartbeat every 30s, then clear once the clock is gone (finished or thrown away).
     */
    private fun goLive(sessionId: String) {
        presenceJob?.cancel()
        presenceJob = scope.launch(Dispatchers.IO) {
            val social = SocialRepository.shared
            social.startPresence(sessionId)
            try {
                coroutineScope {
                    val beats = launch { while (true) { delay(30_000); social.heartbeatPresence() } }
                    SessionManager.state.first { it?.id != sessionId }
                    beats.cancel()
                }
            } finally {
                withContext(NonCancellable) { social.clearPresence() }
            }
        }
    }

    /**
     * Turns filming on or off for the running session only: the clock keeps
     * running, the global camera preference is untouched. Turning off closes
     * the current timelapse segment; turning back on starts a new one.
     */
    fun setCameraOn(context: Context, on: Boolean) {
        val app = context.applicationContext
        val s = SessionManager.state.value ?: return
        CameraRecorder.init(app)
        val withCamera = on && CameraRecorder.hasPermission(app)
        if (s.cameraOn == withCamera) return
        SessionManager.setCameraOn(withCamera)
        if (withCamera) CameraRecorder.beginSession(s.id, resetZoom = false)
        else CameraRecorder.pauseSession(s.id)
        // keep the foreground service type (camera vs data sync) accurate
        ContextCompat.startForegroundService(app, Intent(app, SessionService::class.java))
    }

    /**
     * Resume after a pause — including after the process died and the session was
     * restored from disk, when neither the camera nor the ticker is running yet.
     * If the session is sitting in its 15-minute resume window this also closes
     * the window and continues the same session/clip.
     */
    fun resume(context: Context) {
        val app = context.applicationContext
        val s = SessionManager.state.value ?: return
        val published = ResumeWindow.state.value
        val stored = ResumeWindow.peekStored(app)
        val inWindow = (published.active && published.sessionId == s.id) ||
            stored?.sessionId == s.id
        if (inWindow) {
            resumeStoppedSessionInternal(app, s)
            return
        }
        SessionManager.resume()
        CameraRecorder.init(app)
        if (s.cameraOn && CameraRecorder.hasPermission(app)) {
            CameraRecorder.beginSession(s.id, resetZoom = false)
        }
        ContextCompat.startForegroundService(app, Intent(app, SessionService::class.java))
    }

    /**
     * The record screen's stop/finish path. The first tap on a running session
     * opens the 15-minute resume window (clock paused, camera segment closed but
     * session + clip preserved) instead of saving straight away. A tap while
     * already in the window is Save/Done and finishes immediately.
     */
    fun finish(context: Context) {
        val app = context.applicationContext
        scope.launch {
            val s = SessionManager.state.value ?: return@launch
            val published = ResumeWindow.state.value
            val stored = ResumeWindow.peekStored(app)
            val alreadyStopped = (published.active && published.sessionId == s.id) ||
                stored?.sessionId == s.id
            if (s.done || alreadyStopped) {
                finalizeResumeWindow(app)
            } else {
                // A second tap while the segment is still closing must not
                // open the window twice (or be taken as Save once it is open).
                if (_stopping.value) return@launch
                _stopping.value = true
                try {
                    openResumeWindow(app)
                } finally {
                    _stopping.value = false
                }
            }
        }
    }

    /**
     * Resume the stopped session from the resume window: clears the countdown,
     * cancels the auto-save, continues the SAME session (clock, accumulated
     * duration, clip and timelapse all carry on) and restarts the foreground
     * service/camera.
     */
    fun resumeStoppedSession(context: Context) {
        val app = context.applicationContext
        val s = SessionManager.state.value ?: run {
            SessionManager.attach(app)
            SessionManager.restoreFromDiskIfNeeded()
        }
        if (s == null) {
            // The live clock is gone, so there is nothing to continue: keep the
            // work as a draft instead of leaving the paused screen stuck.
            if (ResumeWindow.state.value.active || ResumeWindow.peekStored(app) != null) {
                scope.launch { finalizeResumeWindow(app) }
            }
            return
        }
        resumeStoppedSessionInternal(app, s)
    }

    private fun resumeStoppedSessionInternal(app: Context, s: ActiveSession) {
        clearResumeWindow(app)
        SessionManager.resume()
        val resumed = SessionManager.state.value
        if (resumed == null) return
        if (!resumed.running) {
            // e.g. a timer that was already done: nothing to resume, save it.
            if (resumed.done) scope.launch { finalizeResumeWindow(app) }
            return
        }
        CameraRecorder.init(app)
        if (resumed.cameraOn && CameraRecorder.hasPermission(app)) {
            CameraRecorder.beginSession(resumed.id, resetZoom = false)
        }
        silenceNotifications(app)
        ContextCompat.startForegroundService(app, Intent(app, SessionService::class.java))
    }

    /** Save/Done from the resume window: finish and save right away. */
    fun saveStoppedSession(context: Context) {
        val app = context.applicationContext
        scope.launch { finalizeResumeWindow(app) }
    }

    /** Suspending variant of [saveStoppedSession] returning the saved session id. */
    suspend fun saveStoppedSessionNow(context: Context): String? =
        finalizeResumeWindow(context.applicationContext)

    /**
     * Restores a persisted resume window when the Record screen appears (or on
     * app start via SessionManager.restoreLeftover): future deadline -> live
     * countdown + auto-save re-armed; past deadline -> finish/save as a draft.
     */
    fun restorePendingResumeWindow(context: Context) {
        val app = context.applicationContext
        scope.launch { restorePendingResumeWindowNow(app) }
    }

    internal fun onAppStarted(context: Context) = restorePendingResumeWindow(context)

    /**
     * The whole app went to the background (Home, app switch; NOT screen off,
     * the service filters that). Leaving pauses exactly like the Pause button:
     * the clock stops, the camera segment closes and the 15-minute resume window
     * opens with its deadline counted from this moment, so coming back lands on
     * the paused-recording screen. Persisted synchronously so a process kill
     * while away still restores the same window.
     */
    fun onAppBackground(context: Context) {
        val app = context.applicationContext
        val s = SessionManager.state.value ?: return
        val published = ResumeWindow.state.value
        val stored = ResumeWindow.peekStored(app)
        val inWindow = (published.active && published.sessionId == s.id) ||
            stored?.sessionId == s.id
        val leftAtMs = System.currentTimeMillis()
        // Marks leftApp; keeps an earlier pausedAtSec if already paused.
        SessionManager.onAppBackground()
        // Already stopped (manual pause): same single window, deadline unchanged.
        // A finished timer is saved by the service's tick loop.
        if (inWindow || s.done) return
        val paused = SessionManager.state.value ?: return
        val stoppedAtMs = if (s.running) leftAtMs else (s.pausedAtSec?.times(1000L) ?: leftAtMs)
        CameraRecorder.init(app)
        val existingClip = runCatching { CameraRecorder.clipFor(paused.id)?.absolutePath }.getOrNull()
        ResumeWindow.open(app, paused, existingClip, stoppedAtMs)
        startResumeTicker(app)
        if (paused.cameraOn) {
            scope.launch {
                val clip = runCatching { CameraRecorder.pauseSessionAndClip(paused.id) }.getOrNull()
                ResumeWindow.updateClip(app, paused.id, clip ?: CameraRecorder.clipFor(paused.id)?.absolutePath)
            }
        }
    }

    /**
     * Safety net: a session that is paused but has no resume window (restored
     * after a process kill, or paused from the notification) gets the same
     * window, seeded from when it stopped. Never replaces a stored window.
     */
    fun ensureResumeWindow(context: Context) {
        val app = context.applicationContext
        scope.launch { finalizeMutex.withLock { adoptPausedSessionLocked(app) } }
    }

    private suspend fun adoptPausedSessionLocked(app: Context) {
        val s = SessionManager.state.value ?: return
        if (s.running || s.done || s.pauseReason == null) return
        val published = ResumeWindow.state.value
        if (published.active && published.sessionId == s.id) return
        if (ResumeWindow.peekStored(app) != null) return // restore path owns it
        val stoppedAtMs = s.pausedAtSec?.times(1000L) ?: System.currentTimeMillis()
        if (ResumeWindow.deadlineFrom(stoppedAtMs) <= System.currentTimeMillis()) {
            finishAndSave(app)
            return
        }
        CameraRecorder.init(app)
        val clip = if (s.cameraOn) {
            runCatching { CameraRecorder.pauseSessionAndClip(s.id) }.getOrNull()
        } else null
        val resolved = clip ?: runCatching { CameraRecorder.clipFor(s.id)?.absolutePath }.getOrNull()
        ResumeWindow.open(app, s, resolved, stoppedAtMs)
        startResumeTicker(app)
    }

    private suspend fun restorePendingResumeWindowNow(app: Context): ResumeWindowState? =
        finalizeMutex.withLock {
            val stored = ResumeWindow.restore(app) ?: run {
                // No window on disk: a session restored after a kill comes back
                // paused; give it the same pause screen + window.
                adoptPausedSessionLocked(app)
                return@withLock null
            }
            val id = stored.sessionId ?: run {
                clearResumeWindow(app)
                return@withLock null
            }
            val now = System.currentTimeMillis()
            if (stored.deadlineMs > now) {
                if (SessionManager.state.value == null) {
                    SessionManager.attach(app)
                    SessionManager.restoreFromDiskIfNeeded()
                }
                val cur = SessionManager.state.value
                if (cur == null || cur.id != id) {
                    // The live clock is missing/different: keep the work as a draft.
                    saveDraftFromStore(app, stored)
                    clearResumeWindow(app)
                    return@withLock null
                }
                if (cur.running) SessionManager.pause()
                startResumeTicker(app)
                ResumeWindow.scheduleAutoSave(app, stored.deadlineMs)
                stored.copy(
                    active = true,
                    remainingSec = (stored.deadlineMs - now + 999L) / 1000L,
                )
            } else {
                // Deadline passed while the process was dead/backgrounded: save a draft.
                if (SessionManager.state.value == null) {
                    SessionManager.attach(app)
                    SessionManager.restoreFromDiskIfNeeded()
                }
                finalizeResumeWindowLocked(app)
                null
            }
        }

    /** Opens the resume window: pause the clock, stop capture, keep the clip. */
    private suspend fun openResumeWindow(app: Context) {
        val s = SessionManager.state.value ?: return
        if (s.done) {
            finishAndSave(app)
            return
        }
        val published = ResumeWindow.state.value
        if (published.active && published.sessionId == s.id) {
            finalizeResumeWindow(app)
            return
        }
        SessionManager.pause()
        val paused = SessionManager.state.value ?: s
        CameraRecorder.init(app)
        val clip = if (paused.cameraOn) {
            CameraRecorder.pauseSessionAndClip(paused.id)
        } else {
            CameraRecorder.clipFor(paused.id)?.absolutePath
        }
        val resolvedClip = clip ?: CameraRecorder.clipFor(paused.id)?.absolutePath
        ResumeWindow.open(app, paused, resolvedClip)
        startResumeTicker(app)
    }

    /**
     * Deadline-driven countdown ticker. Reads the wall-clock deadline each tick
     * and auto-saves when it passes; WorkManager is the process-death backup.
     */
    private fun startResumeTicker(app: Context) {
        resumeTickerJob?.cancel()
        resumeTickerJob = scope.launch {
            while (isActive) {
                val st = ResumeWindow.state.value
                if (!st.active || st.sessionId == null) break
                val now = System.currentTimeMillis()
                val left = st.deadlineMs - now
                ResumeWindow.updateRemaining(now)
                if (left <= 0L) {
                    finalizeResumeWindow(app)
                    break
                }
                delay(minOf(left, 1000L).coerceAtLeast(50L))
            }
        }
    }

    internal suspend fun finalizeResumeWindow(context: Context): String? =
        finalizeMutex.withLock { finalizeResumeWindowLocked(context.applicationContext) }

    private suspend fun finalizeResumeWindowLocked(app: Context): String? {
        val published = ResumeWindow.state.value
        val stored = ResumeWindow.peekStored(app)
        val pendingId = stored?.sessionId ?: published.sessionId?.takeIf { published.active }
        if (pendingId == null) return finishAndSave(app)
        if (SessionManager.state.value == null) {
            SessionManager.attach(app)
            SessionManager.restoreFromDiskIfNeeded()
        }
        val current = SessionManager.state.value
        if (current == null || current.id != pendingId) {
            // The live clock is gone (or belongs to another session). Persist a
            // draft from the stored window metadata so the work isn't lost.
            val meta = stored ?: published
            val saved = saveDraftFromStore(app, meta)
            clearResumeWindow(app)
            return saved
        }
        return finishAndSave(app)
    }

    /** Last-resort save when only the persisted resume-window metadata remains. */
    private suspend fun saveDraftFromStore(app: Context, meta: ResumeWindowState): String? {
        val id = meta.sessionId ?: return null
        CameraRecorder.init(app)
        val clip = runCatching { CameraRecorder.clipFor(id)?.absolutePath }.getOrNull()
            ?: meta.clipPath?.takeIf { File(it).exists() && File(it).length() > 0 }
        val thumb = File(File(app.filesDir, "sessions"), "$id.jpg")
            .takeIf { it.exists() && it.length() > 0 }?.absolutePath
        if (meta.durationSec < 1 && clip == null) return null
        return withContext(NonCancellable) {
            _saving.value = true
            try {
                restoreNotifications(app)
                val tag = runCatching { Prefs.tags.first().firstOrNull() }.getOrNull()
                val privacy = runCatching { Prefs.defaultPrivacy.first() }.getOrNull()
                val base = Session(
                    id = id,
                    startedAtSec = meta.startedAtSec,
                    durationSec = meta.durationSec,
                    videoLocalPath = clip,
                    thumbnailLocalPath = thumb,
                )
                val full = base.copy(tag = tag, privacy = privacy ?: base.privacy)
                val repo = SessionRepository(AppDatabase.instance)
                withContext(Dispatchers.IO) { repo.save(full) }
                _finishedId.value = full.id
                scope.launch(Dispatchers.IO) {
                    runCatching { repo.pushDirty() }.onFailure { Log.w(TAG, "cloud push failed", it) }
                    runCatching {
                        com.blatant.latent.data.remote.MediaUploads.upload(
                            sessionId = full.id,
                            videoPath = full.videoLocalPath,
                            thumbPath = full.thumbnailLocalPath,
                            durationSec = full.durationSec,
                        )
                    }.onFailure { Log.w(TAG, "media upload failed", it) }
                }
                full.id
            } finally {
                _saving.value = false
            }
        }
    }

    private fun clearResumeWindow(app: Context) {
        runCatching { ResumeWindow.clear(app) }
    }

    /**
     * Ends the running session, closes the timelapse, and writes the session
     * to Room (cloud push follows on its own). Returns the saved id, or null
     * if there was nothing worth keeping.
     */
    suspend fun finishAndSave(context: Context): String? = withContext(NonCancellable) {
        val app = context.applicationContext
        val session = SessionManager.finish() ?: return@withContext null
        clearResumeWindow(app)
        _saving.value = true
        try {
            restoreNotifications(app)
            // A session restored after a process kill has no encoder in this
            // process; whatever the previous one wrote is still on disk.
            val live = CameraRecorder.endSession(session.id)
            val media = if (live.videoPath == null) {
                val orphan = CameraRecorder.clipFor(session.id)
                if (orphan != null) live.copy(videoPath = orphan.absolutePath) else live
            } else live

            // a tap-and-untap is not a session; nothing to edit, nothing to save
            if (session.durationSec < 1 && media.videoPath == null) {
                media.thumbnailPath?.let { File(it).delete() }
                return@withContext null
            }

            val tag = runCatching { Prefs.tags.first().firstOrNull() }.getOrNull()
            val privacy = runCatching { Prefs.defaultPrivacy.first() }.getOrNull()
            val full = session.copy(
                tag = tag,
                privacy = privacy ?: session.privacy,
                videoLocalPath = media.videoPath,
                thumbnailLocalPath = media.thumbnailPath,
            )
            val repo = SessionRepository(AppDatabase.instance)
            withContext(Dispatchers.IO) { repo.save(full) }
            _finishedId.value = full.id
            scope.launch(Dispatchers.IO) {
                runCatching { repo.pushDirty() }.onFailure { Log.w(TAG, "cloud push failed", it) }
                // Then put the clip in R2 and register its media row so friends
                // can actually watch it (and this phone can re-fetch its poster).
                runCatching {
                    com.blatant.latent.data.remote.MediaUploads.upload(
                        sessionId = full.id,
                        videoPath = full.videoLocalPath,
                        thumbPath = full.thumbnailLocalPath,
                        durationSec = full.durationSec,
                    )
                }.onFailure { Log.w(TAG, "media upload failed", it) }
            }
            full.id
        } finally {
            _saving.value = false
        }
    }

    /** Throws the session away: no save, no video, no editor. */
    fun discard(context: Context) {
        val app = context.applicationContext
        // Always close the window: with no live clock (e.g. restored metadata
        // only) an early return left the paused screen up with Discard dead.
        clearResumeWindow(app)
        if (SessionManager.state.value == null) return
        SessionManager.cancel()
        CameraRecorder.abandonSession()
        restoreNotifications(app)
    }

    /**
     * Turns on Do Not Disturb (priority only) for the length of the session,
     * if you've granted Latent that access in system settings. Without the
     * grant this quietly does nothing; leaving the app still stops the clock
     * (and opens the resume window), which is the real enforcement.
     */
    private fun silenceNotifications(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (!nm.isNotificationPolicyAccessGranted) return
        runCatching {
            val current = nm.currentInterruptionFilter
            if (current == NotificationManager.INTERRUPTION_FILTER_ALL) {
                priorInterruptionFilter = current
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            }
            _notificationsSilenced.value = true
        }
    }

    private fun restoreNotifications(context: Context) {
        val prior = priorInterruptionFilter
        priorInterruptionFilter = null
        _notificationsSilenced.value = false
        if (prior == null) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            // only undo our own change; if you changed it meanwhile, yours wins
            if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
                nm.setInterruptionFilter(prior)
            }
        }
    }
}
