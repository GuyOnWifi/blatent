package com.blatant.latent.record

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * Exact-deadline backup for the 15-minute resume window. WorkManager persists
 * this job across app death and reboot; when it fires we either re-enqueue for
 * any remaining time (early dispatch) or finish/save the stopped session.
 */
class ResumeWindowWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = try {
        val app = applicationContext
        SessionManager.attach(app)
        val stored = ResumeWindow.peekStored(app)
        if (stored != null && stored.deadlineMs > System.currentTimeMillis()) {
            // Fired slightly early. Make sure the window state is live and re-arm.
            ResumeWindow.restore(app)
            RecordController.restorePendingResumeWindow(app)
            ResumeWindow.scheduleAutoSave(app, stored.deadlineMs)
            Result.success()
        } else {
            RecordController.finalizeResumeWindow(app)
            Result.success()
        }
    } catch (t: Throwable) {
        Log.w("ResumeWindowWorker", "resume auto-save failed", t)
        Result.success()
    }
}
