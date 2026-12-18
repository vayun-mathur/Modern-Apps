package com.vayunmathur.watch.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.watch.data.WatchPrefs
import com.vayunmathur.watch.service.ConduitService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal fun isSupportedBootAction(action: String?): Boolean =
    action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED

/**
 * Restarts the conduit service after boot or app replacement once initial
 * watch setup has completed. The start is guarded in [ConduitService.start]:
 * a background foreground start denied at boot falls back to a plain start,
 * whose service keeps running and retries foreground promotion itself.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (!isSupportedBootAction(intent?.action)) return
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runCatching {
                    if (WatchPrefs.isSetupCompleteAwait(appContext)) {
                        ConduitService.start(appContext)
                    }
                }.onFailure { err ->
                    Log.status(TAG, "conduit boot start failed: ${err.message}")
                }
            } finally {
                pending.finish()
            }
        }
    }

    /** Constants for [BootReceiver]. */
    companion object {
        private const val TAG = "WatchBootReceiver"
    }
}
