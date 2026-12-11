package com.vayunmathur.home.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.home.HomeApplication
import com.vayunmathur.home.platform.AutomationHost

/**
 * Restarts phone-local automation detection after reboot.
 *
 * Receiving BOOT_COMPLETED already starts the process (and therefore
 * [HomeApplication]); this receiver re-asserts the runner on the application's
 * own scope so detection resumes without the user opening Home and without
 * leaking a separate coroutine scope. Inert on TVs via [AutomationHost].
 */
class AutomationBootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as? HomeApplication ?: return
        AutomationHost.ensureStarted(app, app.appScope)
    }
}
