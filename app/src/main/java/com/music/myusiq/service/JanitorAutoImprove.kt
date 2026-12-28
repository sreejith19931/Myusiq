package com.music.myusiq.service

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.music.myusiq.utils.MyusiqPrefs
import java.util.concurrent.TimeUnit

/**
 * One owner for the background Janitor setting: the settings switch, the
 * worker and application start all agree on the same keys and work name.
 */
object JanitorAutoImprove {

    const val WORK_NAME = "JanitorBackgroundScan"

    fun isEnabled(context: Context): Boolean =
        MyusiqPrefs.isAutoImproveEnabled(context)

    /** Enqueues the daily pass when the setting is on, updating its schedule. */
    fun ensureScheduled(context: Context) {
        if (!isEnabled(context)) return
        val appContext = context.applicationContext
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .setRequiresCharging(true)
            .build()
        val request = PeriodicWorkRequestBuilder<JanitorBackgroundWorker>(
            24,
            TimeUnit.HOURS,
            6,
            TimeUnit.HOURS,
        )
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
    }
}
