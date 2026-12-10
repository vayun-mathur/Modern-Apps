package com.vayunmathur.home.platform

import android.app.Application
import com.vayunmathur.home.data.HomePrefs
import kotlinx.coroutines.CoroutineScope

/** Single-owner holder so Application and the boot receiver start the runner once. */
object AutomationHost {
    @Volatile private var runner: AutomationRunner? = null

    fun ensureStarted(
        application: Application,
        scope: CoroutineScope,
    ) {
        if (FormFactor.isTv(application)) return
        if (runner != null) return
        synchronized(this) {
            if (runner != null) return
            val created =
                AutomationRunner(
                    application.applicationContext,
                    HomePrefs(application),
                    WifiHomeDetector(application),
                )
            runner = created
            created.start(scope)
        }
    }
}
