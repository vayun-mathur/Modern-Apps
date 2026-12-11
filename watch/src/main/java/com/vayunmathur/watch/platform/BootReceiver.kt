package com.vayunmathur.watch.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.watch.service.ConduitService

internal fun isSupportedBootAction(action: String?): Boolean =
    action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED

/**
 * Restarts the conduit service after boot or app replacement. The
 * start is guarded in [ConduitService.start]: a background foreground
 * start denied at boot falls back to a plain start, whose service
 * keeps running and retries foreground promotion itself.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (!isSupportedBootAction(intent?.action)) return
        runCatching { ConduitService.start(context) }
            .onFailure { err ->
                Log.status(TAG, "conduit boot start failed: ${err.message}")
            }
    }

    /** Constants for [BootReceiver]. */
    companion object {
        private const val TAG = "WatchBootReceiver"
    }
}
