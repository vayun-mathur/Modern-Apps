package com.vayunmathur.launcher.platform

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * Resolution for the TV's system settings — the only settings destination
 * the TV launcher offers. Google TV's settings app is tried first by its
 * explicit component, then the generic settings action.
 */
object TvSystemSettings {

    /**
     * The system-settings intent to open: the Google TV component when it
     * resolves, otherwise the generic settings action.
     */
    fun intent(pm: PackageManager): Intent {
        val googleTv = Intent().setComponent(
            ComponentName("com.android.tv.settings", "com.android.tv.settings.MainSettings"),
        )
        if (pm.resolveActivity(googleTv, 0) != null) return googleTv
        return Intent(Settings.ACTION_SETTINGS)
    }

    /** True when a system settings activity can be opened on this device. */
    fun canOpen(pm: PackageManager): Boolean {
        val googleTv = Intent().setComponent(
            ComponentName("com.android.tv.settings", "com.android.tv.settings.MainSettings"),
        )
        if (pm.resolveActivity(googleTv, 0) != null) return true
        return pm.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0) != null
    }
}
