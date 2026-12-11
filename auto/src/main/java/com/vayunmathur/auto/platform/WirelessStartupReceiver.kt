package com.vayunmathur.auto.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.auto.intents.AutoEntryIntents
import com.vayunmathur.auto.service.ProjectionService
import com.vayunmathur.library.log.Log

/**
 * Wireless-startup broadcast receiver: enters the `BT_START` chain
 * ([CarStartupService]) when the platform announces a wireless head unit.
 * Guarded in the manifest by `START_PROJECTION_CHAIN`.
 */
class WirelessStartupReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (!AutoEntryIntents.isValidWirelessStartupBroadcast(intent)) return
        Log.status(TAG, "wireless startup announced; entering the BT_START chain")
        // CarStartupService is not a foreground service; never call startForegroundService
        // on it (that triggers ForegroundServiceDidNotStartInTimeException).
        runCatching {
            context.startService(
                Intent(context, CarStartupService::class.java)
                    .setAction(CarStartupService.ACTION_BT_START),
            )
        }.onFailure { Log.status(TAG, "could not start CarStartupService from background", it) }
        ProjectionService.start(context)
    }

    /** Wireless startup actions handled by [WirelessStartupReceiver]. */
    companion object {
        /** Platform announcement of a wireless head unit (MA-defined). */
        const val ACTION_WIRELESS_STARTUP = "com.vayunmathur.auto.WIRELESS_STARTUP"

        private const val TAG = "MaAuto.WirelessStartup"
    }
}
