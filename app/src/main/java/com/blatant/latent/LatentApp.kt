package com.blatant.latent

import android.app.Application
import com.blatant.latent.data.Prefs
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.notify.Reminders
import com.blatant.latent.record.CameraRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class LatentApp : Application() {

    /** Application-wide background work: nothing here is tied to a screen. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        AppDatabase.instance = AppDatabase.get(this)
        Prefs.init(this)
        // Recently deleted items are promised gone after 30 days, not "after you
        // next open Settings". Sweep at launch (and on a cold start after a
        // long break) and take their videos and posters with them.
        scope.launch {
            runCatching { SessionRepository(AppDatabase.instance).purgeExpired() }
        }
        // Catch-up sync: anything marked dirty (a caption or privacy changed, a
        // push that failed on the tube) goes up on the next launch rather than
        // waiting for another recording to finish.
        scope.launch {
            runCatching {
                if (com.blatant.latent.data.remote.Supabase.userId.first() != null) {
                    SessionRepository(AppDatabase.instance).pushDirty()
                    // Backfill: upload any locally recorded clip the cloud doesn't
                    // have a media row for yet. Runs once per launch; sessions already
                    // registered are skipped by MediaUploads' idempotency check.
                    val repo = SessionRepository(AppDatabase.instance)
                    val mine = repo.sessions.first()
                    for (s in mine) {
                        val clip = s.videoLocalPath ?: continue
                        com.blatant.latent.data.remote.MediaUploads.upload(
                            sessionId = s.id,
                            videoPath = clip,
                            thumbPath = s.thumbnailLocalPath,
                            durationSec = s.durationSec,
                        )
                    }
                }
            }
        }
        // Warm the CameraX provider at launch so the record screen doesn't pay
        // for ProcessCameraProvider discovery on its first composition. Idempotent.
        CameraRecorder.init(this)

        // A session whose process was killed (battery saver, low memory, an app
        // update) is restored paused, and the app opens on the record screen so you
        // can resume or finish it instead of silently losing the time.
        com.blatant.latent.record.SessionManager.attach(this)
        if (com.blatant.latent.record.SessionManager.restoreLeftover()) {
            com.blatant.latent.ui.DeepLinks.submit("latent://record")
        }
        // One daily reminder job, kept in step with the Settings switch.
        scope.launch {
            Prefs.notificationsOn.collect { Reminders.setEnabled(this@LatentApp, it) }
        }
    }
}
