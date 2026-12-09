package com.vayunmathur.home.platform

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/** Which UI presentation this client uses. Both phone and TV are clients of the hardware Matter hub. */
enum class UiFormFactor { TV, PHONE }

/**
 * Form-factor detection for the single Home client APK: TV UI mode, or the
 * leanback feature without a touchscreen, renders D-pad TV screens; every
 * other device renders the phone screens.
 */
object FormFactor {
    fun current(context: Context): UiFormFactor = if (isTv(context)) UiFormFactor.TV else UiFormFactor.PHONE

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
