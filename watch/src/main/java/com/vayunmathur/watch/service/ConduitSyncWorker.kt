package com.vayunmathur.watch.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

internal fun shouldRunPeriodicSync(linkState: String): Boolean = linkState == ConduitProtocol.STATUS_CONNECTED

/**
 * Periodic sync trigger (15 minutes, WorkManager's minimum period;
 * battery-friendly by construction, no user setting). Fires the
 * [com.vayunmathur.library.wearlink.conduit.ConduitSync.ACTION] intent
 * at every sync-capable app (package-manager discovery merged with
 * the persisted conduit registry) while the watch link is connected.
 */
class ConduitSyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!shouldRunPeriodicSync(ConduitRuntime.state.value.linkState)) {
            return Result.success()
        }
        withContext(Dispatchers.IO) {
            ConduitSyncScheduler.dispatchAll(applicationContext)
        }
        return Result.success()
    }

    /** Scheduling entry point for [ConduitSyncWorker]. */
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
