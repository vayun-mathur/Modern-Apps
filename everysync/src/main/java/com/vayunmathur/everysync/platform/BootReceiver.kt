package com.vayunmathur.everysync.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.everysync.intents.EverySyncEntryIntents
import com.vayunmathur.everysync.sync.SnapshotWorker
import com.vayunmathur.everysync.sync.SyncScheduler
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Re-registers the periodic sync after a reboot or app update. WorkManager also
 * restores its own jobs across reboots, but this is a belt-and-suspenders
 * guarantee the schedule survives even if that ever fails.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (EverySyncEntryIntents.parseBootBroadcast(intent) == null) return
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        if (pendingResult == null) {
            // Direct unit-test invocation without an active broadcast pending result.
            try {
                SyncScheduler.schedulePeriodic(appContext)
                SnapshotWorker.scheduleDaily(appContext)
            } catch (expected: Exception) {
                Log.error(TAG, "Failed to schedule background sync on boot", expected)
            }
            return
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                SyncScheduler.schedulePeriodicAwait(appContext)
                SnapshotWorker.scheduleDaily(appContext)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (expected: Exception) {
                Log.error(TAG, "Failed to schedule background sync on boot", expected)
            } finally {
                pendingResult.finish()
                scope.cancel()
            }
        }
    }

    private companion object {
        private const val TAG = "BootReceiver"
    }
}
