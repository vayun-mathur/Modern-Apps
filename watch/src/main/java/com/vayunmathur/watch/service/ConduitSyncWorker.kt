package com.vayunmathur.watch.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.concurrent.TimeUnit

/**
 * Periodic sync trigger (15 minutes, WorkManager's minimum period;
 * battery-friendly by construction, no user setting). Fires the
 * [com.vayunmathur.library.wearlink.conduit.ConduitSync.ACTION] intent
 * at every sync-capable app (package-manager discovery merged with
 * the persisted conduit registry).
 */
class ConduitSyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        ConduitSyncScheduler(applicationContext, CoroutineScope(SupervisorJob() + Dispatchers.IO)).dispatchAll()
        return Result.success()
    }

    companion object {
        private const val UNIQUE_NAME = "conduit_sync_trigger"

        /** Enqueue the periodic trigger once (kept across updates). */
        fun schedule(context: Context) {
            val request =
                PeriodicWorkRequestBuilder<ConduitSyncWorker>(15, TimeUnit.MINUTES).build()
            WorkManager
                .getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
