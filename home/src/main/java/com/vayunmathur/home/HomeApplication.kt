package com.vayunmathur.home

import android.app.Application
import com.vayunmathur.home.platform.AutomationHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Process owner for phone-local automations.
 *
 * Home had no Application class; this minimal one exists so arrive/leave
 * detection can run without the UI. On phones (never TVs, via the form-factor check)
 * it starts one [AutomationRunner], which registers its Wi-Fi callback only
 * while automations are enabled in HomePrefs. The callback costs no polling
 * or wake locks; when the process dies, the boot receiver brings it back.
 */
class HomeApplication : Application() {
    internal val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        AutomationHost.ensureStarted(this, appScope)
    }
}
