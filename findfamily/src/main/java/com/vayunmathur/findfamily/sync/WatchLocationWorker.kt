package com.vayunmathur.findfamily.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.vayunmathur.findfamily.platform.FormFactor
import java.util.concurrent.TimeUnit

/** Periodic watch-companion location publish (15 min floor, WorkManager's minimum). Watch form factor only. */
class WatchLocationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!FormFactor.isWatch(applicationContext)) return Result.success()
        WatchLocationPublisher.publishNowSuspend(applicationContext)
        return Result.success()
    }

    companion object {
        private const val UNIQUE_NAME = "findfamily-watch-location"

        fun enqueue(context: Context) {
            if (!FormFactor.isWatch(context)) return
            val request = PeriodicWorkRequestBuilder<WatchLocationWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
