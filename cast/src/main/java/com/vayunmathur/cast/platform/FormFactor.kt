package com.vayunmathur.cast.platform

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/**
 * Form-factor detection for the single Cast APK: TV UI mode, or the leanback
 * feature without a touchscreen, runs the TV receiver; every other device runs
 * the phone sender.
 */
object FormFactor {
    fun isTv(context: Context): Boolean {
        val uiMode =
            (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)
                ?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        if (uiMode) return true
        val pm = context.packageManager
        return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) &&
            !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    }
}
