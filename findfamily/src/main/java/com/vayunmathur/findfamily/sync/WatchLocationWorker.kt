package com.vayunmathur.findfamily.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.vayunmathur.findfamily.platform.FormFactor
import java.util.concurrent.TimeUnit

/**
 * Periodic (15 min floor, WorkManager's minimum) and on-demand watch-companion
 * location publish. Watch form factor only — runs in the background even when
 * FindFamily is closed on the watch.
 */
class WatchLocationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!FormFactor.isWatch(applicationContext)) return Result.success()
        val force = inputData.getBoolean(KEY_FORCE, false)
        WatchLocationPublisher.publishNowSuspend(applicationContext, force = force)
        return Result.success()
    }

    companion object {
        private const val UNIQUE_NAME = "findfamily-watch-location"
        private const val UNIQUE_IMMEDIATE_NAME = "findfamily-watch-location-now"
        private const val KEY_FORCE = "force"

        fun enqueue(context: Context) {
            if (!FormFactor.isWatch(context)) return
            val request = PeriodicWorkRequestBuilder<WatchLocationWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** One-shot background publish fallback when an urgent wake needs more time for a GPS fix. */
        fun enqueueImmediate(context: Context) {
            if (!FormFactor.isWatch(context)) return
            val request = OneTimeWorkRequestBuilder<WatchLocationWorker>()
                .setInputData(workDataOf(KEY_FORCE to true))
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_IMMEDIATE_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
