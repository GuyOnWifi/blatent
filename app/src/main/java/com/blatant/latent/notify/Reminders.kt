package com.blatant.latent.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.blatant.latent.MainActivity
import com.blatant.latent.R
import com.blatant.latent.data.Prefs
import com.blatant.latent.data.local.AppDatabase
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/**
 * The daily "you've been away" reminder, ported from the iPhone app's local
 * notifications. One WorkManager job checks the gap once a day and posts the
 * matching title from strings.xml. Tapping it opens Record.
 *
 * There is exactly one reminder job, so enqueuing is idempotent; the toggle in
 * Settings cancels it. WorkManager persists it across reboots.
 */
object Reminders {

    const val CHANNEL_ID = "latent-reminders"

    /** The recording foreground service owns id 1; reminders use their own id. */
    const val NOTIFICATION_ID = 2

    private const val WORK_NAME = "latent-daily-reminder"
    private const val TAG = "latent-reminder"

    /** Local hour the check lands on. Mid-morning: after the night, before the day. */
    private const val HOUR = 9

    /** A day-gap this long is the last one; the iPhone copy says it stops there. */
    private const val STOP_AFTER_DAYS = 14

    fun setEnabled(context: Context, enabled: Boolean) {
        val work = WorkManager.getInstance(context)
        if (!enabled) {
            work.cancelUniqueWork(WORK_NAME)
            return
        }
        ensureChannel(context)
        val now = ZonedDateTime.now()
        val next = now.toLocalDate().atTime(HOUR, 0).atZone(now.zone)
            .let { if (it.isAfter(now)) it else it.plusDays(1) }
        val request = PeriodicWorkRequestBuilder<ReminderWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(Duration.between(now, next))
            .addTag(TAG)
            .build()
        // UPDATE keeps an already-scheduled run's place; it only changes the spec.
        work.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.reminders_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply { description = context.getString(R.string.reminders_channel_desc) }
            )
        }
    }

    /** Android 13+ needs the runtime grant; the user can also mute the app in Settings. */
    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /**
     * Posts at most one reminder for today. Called by [ReminderWorker]; the
     * switch, the permission, and the gap are all re-checked here, so a stale
     * enqueue can never wake the phone with a notification the user turned off.
     */
    suspend fun postIfDue(context: Context) {
        if (!Prefs.notificationsOn.first()) return
        if (!canPost(context)) return

        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val dao = AppDatabase.instance.sessionDao()

        var last = Prefs.lastSessionSec.first()
        if (last <= 0L) {
            // First run after the update: learn the gap from Room, then keep it here.
            val rows = dao.observeAll().first()
            val newest = rows.maxByOrNull { it.startedAtSec }
            if (newest == null) {
                // No session ever. The onboarding nudge, once, then silence.
                if (Prefs.remindersStopped.first()) return
                post(context, context.getString(R.string.notif_first_session_waiting))
                Prefs.setRemindersStopped(true)
                return
            }
            last = newest.startedAtSec
            Prefs.bumpLastSessionSec(last)
        }

        val lastDay = Instant.ofEpochSecond(last).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(lastDay, today).toInt()
        when {
            // Recorded today: nothing to nudge.
            days <= 0 -> return

            // Yesterday: lead with what you actually did.
            days == 1 -> {
                val yesterday = today.minusDays(1)
                val from = yesterday.atStartOfDay(zone).toEpochSecond()
                val to = today.atStartOfDay(zone).toEpochSecond()
                val minutes = dao.observeAll().first()
                    .filter { it.startedAtSec in from until to }
                    .sumOf { it.durationSec } / 60
                if (minutes > 0) {
                    post(context, context.getString(R.string.notif_min_yesterday, minutes.toString()))
                } else {
                    post(context, context.getString(R.string.notif_desk_misses_you))
                }
            }

            days == 2 -> post(context, context.getString(R.string.notif_desk_misses_you))

            days < STOP_AFTER_DAYS ->
                post(context, context.getString(R.string.notif_its_been_days, days.toString()))

            // Two weeks away: say goodbye for now, exactly once, until a new session.
            else -> {
                if (Prefs.remindersStopped.first()) return
                post(context, context.getString(R.string.notif_stop_for_now))
                Prefs.setRemindersStopped(true)
            }
        }
    }

    private fun post(context: Context, title: String) {
        ensureChannel(context)
        val openRecord = PendingIntent.getActivity(
            context,
            10,
            Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse("latent://record")
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.notif_tap_to_record))
            .setContentIntent(openRecord)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }
}
