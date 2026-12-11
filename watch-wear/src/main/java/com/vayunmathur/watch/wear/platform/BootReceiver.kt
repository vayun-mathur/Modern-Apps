package com.vayunmathur.watch.wear.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.watch.wear.intents.WatchWearEntryIntents
import com.vayunmathur.watch.wear.service.ConduitService

/**
 * Restarts the conduit service after boot or app replacement. The
 * start is guarded in [ConduitService.start]: a background foreground
 * start denied at boot falls back to a plain start, whose service
 * keeps listening and retries foreground promotion itself.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (!WatchWearEntryIntents.isBootOrReplaceIntent(intent)) return
        try {
            ConduitService.start(context)
        } catch (e: SecurityException) {
            Log.error(TAG, "Conduit boot start denied by platform", e)
        } catch (e: IllegalStateException) {
            Log.error(TAG, "Conduit boot start failed in background state", e)
        }
    }

    private companion object {
        const val TAG = "WatchBootReceiver"
    }
}
