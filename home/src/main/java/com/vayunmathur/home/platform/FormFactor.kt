package com.vayunmathur.home.platform

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/** Which role this device plays for :home. */
enum class HomeRole { TV_HUB, PHONE }

/**
 * TV detection for the single Home APK (the launcher technique): TV UI mode,
 * or the leanback feature without a touchscreen. A TV runs the hub; every
 * other device runs the phone client against it.
 */
object FormFactor {
    fun role(context: Context): HomeRole = if (isTv(context)) HomeRole.TV_HUB else HomeRole.PHONE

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
