package com.vayunmathur.home.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.home.platform.AutomationHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Restarts phone-local automation detection after reboot.
 *
 * Receiving BOOT_COMPLETED already starts the process (and therefore
 * [com.vayunmathur.home.HomeApplication]); this receiver re-asserts the
 * runner so detection resumes without the user opening Home. It does no
 * work itself and is inert on TVs via [AutomationHost].
 */
class AutomationBootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as? android.app.Application ?: return
        AutomationHost.ensureStarted(app, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }
}
