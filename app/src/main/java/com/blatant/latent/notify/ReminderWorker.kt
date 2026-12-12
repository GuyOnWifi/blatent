package com.blatant.latent.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.blatant.latent.data.Prefs
import kotlinx.coroutines.flow.first

/**
 * One daily check. Does nothing unless reminders are on and the gap has grown;
 * [Reminders.postIfDue] owns the copy and the permission checks.
 */
class ReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = try {
        if (Prefs.notificationsOn.first()) Reminders.postIfDue(applicationContext)
        Result.success()
    } catch (_: Throwable) {
        // DataStore or Room can be briefly unavailable (direct boot, restore in
        // progress); a retry tomorrow is enough for a reminder.
        Result.success()
    }
}
