package com.vayunmathur.everysync

import android.app.Application
import com.vayunmathur.everysync.data.VaultStore
import com.vayunmathur.everysync.sync.SnapshotWorker
import com.vayunmathur.everysync.sync.SyncScheduler
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Ensures the periodic background sync is scheduled whenever the process starts —
 * including when WorkManager spins the app up in the background — so syncing
 * keeps running without the user reopening the UI.
 */
class EverySyncApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // FIRST_PARTY covers the relay host (same bundle the office twin uses).
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)
        SnapshotWorker.scheduleDaily(this)
        // Await DataStore hydration before scheduling periodic sync so cold starts
        // honor the user's persisted interval and Wi-Fi-only preference, and run
        // the idempotent one-time Keystore key migration off the main thread.
        appScope.launch {
            try {
                SyncScheduler.schedulePeriodicAwait(this@EverySyncApplication)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (expected: Exception) {
                Log.error(TAG, "Failed to schedule periodic sync on startup", expected)
            }
            try {
                VaultStore.migrateKeysToKeystore(this@EverySyncApplication)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (expected: Exception) {
                Log.error(TAG, "Failed to migrate vault keys to Keystore", expected)
            }
        }
    }

    private companion object {
        private const val TAG = "EverySyncApplication"
    }
}
