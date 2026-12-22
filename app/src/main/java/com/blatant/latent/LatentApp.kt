package com.blatant.latent

import android.app.Application
import com.blatant.latent.data.DraftRules
import com.blatant.latent.data.Prefs
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.ThumbSizing
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.remote.ApiHttp
import com.blatant.latent.data.remote.MediaUploads
import com.blatant.latent.notify.Reminders
import com.blatant.latent.record.CameraRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
        com.blatant.latent.analytics.Analytics.init(this)
        com.blatant.latent.analytics.CrashReporter.install(this)
        ThumbSizing.install(this)
        // Open the HTTP/TLS connection for signed media URLs and kudos queries in
        // the background while the first screen is still composing, so the first
        // media request doesn't pay its handshake on the critical path.
        scope.launch {
            runCatching { ApiHttp.prewarm() }
        }
        // Recently deleted items are promised gone after 30 days, not "after you
        // next open Settings". Sweep at launch (and on a cold start after a
        // long break) and take their videos and posters with them.
        scope.launch {
            runCatching { SessionRepository(AppDatabase.instance).purgeExpired() }
        }
        // Catch-up sync: anything marked dirty (a caption or privacy changed, a
        // push that failed on the tube) goes up once the first screen has settled
        // rather than competing with the first feed load. Auth still starts right
        // away so the signed-in user is ready when the feed asks.
        scope.launch {
            runCatching {
                if (com.blatant.latent.data.remote.Supabase.userId.first() != null) {
                    delay(SYNC_DELAY_MS)
                    val repo = SessionRepository(AppDatabase.instance)
                    repo.pushDirty()
                    // Cloud -> device: bring back sessions this install never had.
                    repo.syncOwnHistory()
                    // Backfill: upload any posted local clip and/or attached photos
                    // the cloud doesn't have media rows for yet. Drafts are never
                    // uploaded here. One batched media query skips everything already
                    // registered, instead of one query per local session at launch.
                    val pending = DraftRules.backfillClips(repo.sessions.first())
                    if (pending.isNotEmpty()) {
                        val uploaded = MediaUploads.uploadedSessionIds(pending.map { it.id })
                        for (s in pending) {
                            if (s.id in uploaded) continue
                            MediaUploads.upload(
                                sessionId = s.id,
                                videoPath = s.videoLocalPath?.takeIf { it.isNotBlank() },
                                thumbPath = s.thumbnailLocalPath,
                                durationSec = s.durationSec,
                                skipAlreadyCheck = true,
                            )
                        }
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

    companion object {
        /** Let the first frame, auth and feed request finish before catch-up sync. */
        private const val SYNC_DELAY_MS = 4_000L
    }
}
