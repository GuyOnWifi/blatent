package com.blatant.latent.record

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.blatant.latent.MainActivity
import com.blatant.latent.R
import com.blatant.latent.core.formatClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps a session alive past the screen: foreground service with a live
 * notification, ticking the clock once a second. Lock the phone and the timer
 * keeps going; leave the app and it waits (15 minutes), then finishes for you.
 *
 * It also listens for the whole app going to the background, because
 * switching apps stops the clock: every minute you record is a minute you
 * actually worked. Turning the screen off does not count as leaving.
 */
class SessionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var ticker: Job? = null
    private var inForeground = false
    private var finishing = false
    private var wakeLock: PowerManager.WakeLock? = null

    private val appLifecycle = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) {
            // ProcessLifecycleOwner reports ON_STOP ~700ms late, so by now a
            // power-button press has already made the screen non-interactive.
            val power = getSystemService(PowerManager::class.java)
            if (power?.isInteractive != false) {
                RecordController.onAppBackground(this@SessionService)
            }
        }

        override fun onStart(owner: LifecycleOwner) {
            SessionManager.onAppForeground()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        CameraRecorder.init(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(appLifecycle)

        scope.launch {
            SessionManager.state.collect { s ->
                if (s == null) {
                    shutDown()
                } else if (inForeground) {
                    updateNotification()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // must promote within seconds of startForegroundService, even if we're about to stop
        promote()

        when (intent?.action) {
            // same as the in-app Pause: stop into the 15-minute resume window
            ACTION_PAUSE -> if (SessionManager.state.value?.running == true) {
                RecordController.finish(this)
            }
            ACTION_RESUME -> {
                val rw = RecordController.resumeWindow.value
                if (rw.active) {
                    RecordController.resumeStoppedSession(this)
                } else if (SessionManager.state.value?.leftApp == false) {
                    SessionManager.resume()
                }
            }
            ACTION_FINISH -> finishSession()
        }

        if (SessionManager.state.value == null && !finishing) {
            shutDown()
            return START_NOT_STICKY
        }

        if (ticker == null) ticker = scope.launch { tickLoop() }
        // a restarted service has no session to resume (it lived in memory), so don't come back
        return START_NOT_STICKY
    }

    /**
     * Ticks on the elapsed-realtime clock, not on delay() alone: if the CPU
     * naps with the screen off, the next wake catches up every missed second,
     * so the clock never drifts and never loses work.
     */
    private suspend fun tickLoop() {
        var next = SystemClock.elapsedRealtime() + 1000
        while (scope.isActive) {
            delay((next - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            val now = SystemClock.elapsedRealtime()
            // Catch up after doze/screen-off, but bounded: 8h asleep must not mean
            // 28,800 ticks + 2,880 pref writes on the main thread in one frame.
            var caughtUp = 0
            while (next <= now && caughtUp < 600) {
                SessionManager.tick()
                next += 1000
                caughtUp++
            }
            if (next <= now) next = now + 1000
            val s = SessionManager.state.value ?: continue
            val rw = RecordController.resumeWindow.value
            when {
                // a timer that reached its goal finishes itself and opens the editor
                s.done -> finishSession()
                // the 15-minute resume window deadline passed: save it
                rw.active && rw.sessionId == s.id && System.currentTimeMillis() >= rw.deadlineMs -> finishSession()
                // "your session waits 15 minutes for you to come back": the grace
                // applies to a manual Pause just as much as leaving the app. The
                // stop/resume window has its own persisted deadline above.
                !rw.active && (s.leftApp || s.pauseReason == PauseReason.MANUAL) &&
                    SessionManager.pausedForSec() >= LEFT_APP_GRACE_SEC -> finishSession()
            }
        }
    }

    private fun finishSession() {
        if (finishing) return
        finishing = true
        scope.launch {
            try {
                RecordController.finishAndSave(this@SessionService)
            } finally {
                finishing = false
                if (SessionManager.state.value == null) shutDown()
            }
        }
    }

    private fun promote() {
        val s = SessionManager.state.value
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (s?.cameraOn == true && CameraRecorder.hasPermission(this)) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
        } else 0
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
            inForeground = true
        }
        acquireWakeLock()
    }

    /**
     * Keep the CPU up with the screen off so tickLoop stays on the honest clock
     * (and the 15-minute "you left" grace still fires) instead of resuming late
     * after Doze. Released in shutDown/onDestroy; the system releases it if we die.
     */
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "latent:session").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun shutDown() {
        if (finishing) return // let the save finish; we'll come back here after
        ticker?.cancel()
        ticker = null
        releaseWakeLock()
        if (inForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            inForeground = false
        }
        getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 caps dataSync services; save the work rather than lose it
        finishSession()
    }

    override fun onDestroy() {
        ProcessLifecycleOwner.get().lifecycle.removeObserver(appLifecycle)
        ticker?.cancel()
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.session_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { description = getString(R.string.session_channel_desc) }
            )
        }
    }

    // The notification is rebuilt every second while recording and these never
    // change, so ask the system for each one once instead of three times a second.
    private val openApp: PendingIntent by lazy {
        PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
    private val pauseIntent: PendingIntent by lazy { action(1, ACTION_PAUSE) }
    private val resumeIntent: PendingIntent by lazy { action(1, ACTION_RESUME) }
    private val finishIntent: PendingIntent by lazy { action(2, ACTION_FINISH) }

    private fun action(code: Int, action: String) = PendingIntent.getService(
        this, code,
        Intent(this, SessionService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun buildNotification(): Notification {
        val s = SessionManager.state.value
        val title = s?.let {
            val mode = when (it.mode) {
                SessionMode.STOPWATCH -> "Stopwatch"
                SessionMode.TIMER -> "Timer"
                SessionMode.POMODORO -> it.phaseLabel ?: "Pomodoro"
            }
            "REC ${formatClock(it.displaySec)} · $mode"
        } ?: "Latent"

        val rw = RecordController.resumeWindow.value.takeIf { it.active && it.sessionId == s?.id }
        val text = when {
            s == null -> "Saving your session"
            rw != null -> "Stopped. Resume or save within 15 minutes."
            s.leftApp -> "You left Latent. The clock waits 15 minutes for you."
            !s.running -> "Paused. The clock waits for you."
            else -> "Recording · ${formatClock(s.accumulatedSec)} worked"
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        if (s != null && !s.leftApp) {
            // no Resume from the shade while you're away: come back to resume
            val paused = !s.running
            builder
                .addAction(
                    0,
                    if (paused) "Resume" else "Pause",
                    if (paused) resumeIntent else pauseIntent,
                )
        }
        if (s != null) {
            val finishLabel = if (rw != null) "Save" else "Finish"
            builder.addAction(0, finishLabel, finishIntent)
        }
        return builder.build()
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java)
            ?.notify(NOTIFICATION_ID, buildNotification())
    }

    companion object {
        const val CHANNEL_ID = "latent-session"
        const val NOTIFICATION_ID = 1
        const val ACTION_PAUSE = "com.blatant.latent.PAUSE"
        const val ACTION_RESUME = "com.blatant.latent.RESUME"
        const val ACTION_FINISH = "com.blatant.latent.FINISH"
    }
}
