package com.cardtrack.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.cardtrack.CardTrackApp

/** Bill-due reminders and budget checks, scheduled every 12 hours. */
class DailyCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = (applicationContext as CardTrackApp).container.repository
        try {
            repo.runDailyChecks()
        } catch (e: Exception) {
            repo.recordError("checking bills and limits", e)
        }
        return Result.success()
    }
}
