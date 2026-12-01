package com.cardtrack.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.cardtrack.CardTrackApp

/**
 * Reads any SMS the live receiver missed (some phones stop apps in the background), so the
 * dashboard is up to date even without opening the app. Scheduled every 15 minutes.
 */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as CardTrackApp).container.repository.refresh()
        return Result.success()
    }
}
