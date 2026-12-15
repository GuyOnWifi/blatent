package com.blatant.latent.record

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.blatant.latent.data.Prefs
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.local.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The one place a session begins and ends. Wraps [SessionManager] (the clock)
 * with everything around it: the camera, the foreground service, quiet
 * notifications, and saving the finished work to Room and then the cloud.
 *
 * The record screen, the notification's Finish button and the service's
 * auto-finish all come through here, so a session is saved exactly once.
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

    private var priorInterruptionFilter: Int? = null

    fun consumeFinished() {
        _finishedId.value = null
    }

    /**
     * Starts the clock, the camera (if it is on and allowed) and the
     * foreground service. Call from the foreground; Android only lets a
     * camera service start while you are looking at the app.
     */
    fun start(context: Context, mode: SessionMode, targetSec: Long?, cameraOn: Boolean) {
        val app = context.applicationContext
        CameraRecorder.init(app)
        val withCamera = cameraOn && CameraRecorder.hasPermission(app)
        val session = SessionManager.start(mode = mode, cameraOn = withCamera, targetSec = targetSec)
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

    /** Finishes and saves in the background; watch [finishedId] for the result. */
    /**
     * Resume after a pause — including after the process died and the session was
     * restored from disk, when neither the camera nor the ticker is running yet.
     */
    fun resume(context: Context) {
        val app = context.applicationContext
        val s = SessionManager.state.value ?: return
        SessionManager.resume()
        CameraRecorder.init(app)
        if (s.cameraOn && CameraRecorder.hasPermission(app)) {
            CameraRecorder.beginSession(s.id, resetZoom = false)
        }
        ContextCompat.startForegroundService(app, Intent(app, SessionService::class.java))
    }

    fun finish(context: Context) {
        val app = context.applicationContext
        scope.launch { finishAndSave(app) }
    }

    /**
     * Ends the running session, closes the timelapse, and writes the session
     * to Room (cloud push follows on its own). Returns the saved id, or null
     * if there was nothing worth keeping.
     */
    suspend fun finishAndSave(context: Context): String? = withContext(NonCancellable) {
        val app = context.applicationContext
        val session = SessionManager.finish() ?: return@withContext null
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
                media.thumbnailPath?.let { java.io.File(it).delete() }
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
        if (SessionManager.state.value == null) return
        SessionManager.cancel()
        CameraRecorder.abandonSession()
        restoreNotifications(app)
    }

    /**
     * Turns on Do Not Disturb (priority only) for the length of the session,
     * if you've granted Latent that access in system settings. Without the
     * grant this quietly does nothing; leaving the app still stops the clock,
     * which is the real enforcement.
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
