package com.blatant.latent

import android.app.Application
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
        val t0 = android.os.SystemClock.elapsedRealtime()
        super.onCreate()
        AppDatabase.instance = AppDatabase.get(this)
        Prefs.init(this)
        ThumbSizing.install(this)
        android.util.Log.i("StartupProf", "app.onCreate begin t=$t0 init=${android.os.SystemClock.elapsedRealtime()-t0}ms")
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
            val s = android.os.SystemClock.elapsedRealtime()
            runCatching { SessionRepository(AppDatabase.instance).purgeExpired() }
            android.util.Log.i("StartupProf", "purgeExpired ${android.os.SystemClock.elapsedRealtime()-s}ms")
        }
        // Catch-up sync: anything marked dirty (a caption or privacy changed, a
        // push that failed on the tube) goes up once the first screen has settled
        // rather than competing with the first feed load. Auth still starts right
        // away so the signed-in user is ready when the feed asks.
        scope.launch {
            val s = android.os.SystemClock.elapsedRealtime()
            runCatching {
                if (com.blatant.latent.data.remote.Supabase.userId.first() != null) {
                    android.util.Log.i("StartupProf", "sync start authWait ${android.os.SystemClock.elapsedRealtime()-s}ms")
                    delay(SYNC_DELAY_MS)
                    val s2 = android.os.SystemClock.elapsedRealtime()
                    val repo = SessionRepository(AppDatabase.instance)
                    repo.pushDirty()
                    android.util.Log.i("StartupProf", "pushDirty ${android.os.SystemClock.elapsedRealtime()-s2}ms")
                    // Backfill: upload any locally recorded clip the cloud doesn't
                    // have a media row for yet. One batched media query skips
                    // everything already registered, instead of one query per
                    // local session at launch.
                    val s3 = android.os.SystemClock.elapsedRealtime()
                    val clips = repo.sessions.first().filter { it.videoLocalPath != null }
                    if (clips.isNotEmpty()) {
                        val uploaded = MediaUploads.uploadedSessionIds(clips.map { it.id })
                        android.util.Log.i("StartupProf", "backfill sessions=${clips.size} uploaded=${clips.count { it.id in uploaded }} read=${android.os.SystemClock.elapsedRealtime()-s3}ms")
                        for (s in clips) {
                            if (s.id in uploaded) continue
                            val clip = s.videoLocalPath ?: continue
                            val su = android.os.SystemClock.elapsedRealtime()
                            val ok = MediaUploads.upload(
                                sessionId = s.id,
                                videoPath = clip,
                                thumbPath = s.thumbnailLocalPath,
                                durationSec = s.durationSec,
                                skipAlreadyCheck = true,
                            )
                            android.util.Log.i("StartupProf", "backfill upload ${s.id} ok=$ok ${android.os.SystemClock.elapsedRealtime()-su}ms")
                        }
                    }
                    android.util.Log.i("StartupProf", "backfill done ${android.os.SystemClock.elapsedRealtime()-s3}ms")
                }
            }
        }
        // Warm the CameraX provider at launch so the record screen doesn't pay
        // for ProcessCameraProvider discovery on its first composition. Idempotent.
        val tc = android.os.SystemClock.elapsedRealtime()
        CameraRecorder.init(this)
        android.util.Log.i("StartupProf", "CameraRecorder.init ${android.os.SystemClock.elapsedRealtime()-tc}ms")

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
        android.util.Log.i("StartupProf", "app.onCreate end total=${android.os.SystemClock.elapsedRealtime()-t0}ms")
    }

    companion object {
        /** Let the first frame, auth and feed request finish before catch-up sync. */
        private const val SYNC_DELAY_MS = 4_000L
    }
}
