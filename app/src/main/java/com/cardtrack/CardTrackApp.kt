package com.cardtrack

import android.app.Application
import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.cardtrack.data.AppDatabase
import com.cardtrack.data.CRASH_FILE
import com.cardtrack.data.Repository
import com.cardtrack.data.SettingsStore
import com.cardtrack.notify.DailyCheckWorker
import com.cardtrack.notify.RefreshWorker
import com.cardtrack.notify.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {
    /** For work that must finish even if the screen that started it goes away (e.g. a refresh). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val notifier = Notifier(context)
    val settings = SettingsStore(context)
    val repository = Repository(context, AppDatabase.get(context), settings, notifier)
}

class CardTrackApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Save any crash to a file so it can be shown (and copied) in Notifications on the next start.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                File(filesDir, CRASH_FILE).writeText("${System.currentTimeMillis()}\n${thread.name}\n${e.stackTraceToString()}")
            }
            previous?.uncaughtException(thread, e)
        }
        container = AppContainer(this)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { container.repository.importCrashReport() }
        container.notifier.createChannels()
        val work = WorkManager.getInstance(this)
        work.enqueueUniquePeriodicWork(
            "daily_checks",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DailyCheckWorker>(12, TimeUnit.HOURS).build(),
        )
        work.enqueueUniquePeriodicWork(
            "sms_refresh",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).build(),
        )
    }
}
