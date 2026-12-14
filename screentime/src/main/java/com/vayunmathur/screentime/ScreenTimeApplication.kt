package com.vayunmathur.screentime

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import com.vayunmathur.library.log.Log
import com.vayunmathur.screentime.platform.EnforcementSupport

/**
 * Hides the launcher icon when this app is the privileged system wellbeing
 * provider — i.e. only on MAOS, where the OS itself surfaces Screen Time
 * (Settings rows, the suspended-app treatment) and the app is reached that
 * way, exactly like Cast hides its icon when it is the system cast provider.
 * An ordinary install (e.g. from F-Droid) is never granted `SUSPEND_APPS`,
 * so the icon stays and the app opens from the launcher as usual.
 *
 * The APK is byte-for-byte identical everywhere: the alias is flipped at
 * runtime from [Application.onCreate] — any process start, including the
 * system binding a receiver with no UI involved — rather than baked into
 * the manifest.
 */
class ScreenTimeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (!EnforcementSupport.limitsSupported(this)) return
        val alias = ComponentName(this, LAUNCHER_ALIAS)
        // Idempotent: only the first launch on MAOS actually flips it; the setting then persists.
        if (packageManager.getComponentEnabledSetting(alias) ==
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        ) {
            return
        }
        runCatching {
            packageManager.setComponentEnabledSetting(
                alias,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }.onFailure { Log.error(TAG, "could not hide the launcher icon", it) }
    }

    private companion object {
        const val TAG = "ScreenTimeApplication"

        /** The launcher entry, an `<activity-alias>` so it can be hidden without touching MainActivity. */
        const val LAUNCHER_ALIAS = "com.vayunmathur.screentime.LauncherAlias"
    }
}
