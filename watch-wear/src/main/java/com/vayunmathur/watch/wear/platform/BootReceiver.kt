package com.vayunmathur.watch.wear.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.watch.wear.service.ConduitService

/**
 * Restarts the conduit service after boot or app replacement. The
 * start is guarded in [ConduitService.start]: a background foreground
 * start denied at boot falls back to a plain start, whose service
 * keeps listening and retries foreground promotion itself.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> runCatching { ConduitService.start(context) }
        }
    }
}
