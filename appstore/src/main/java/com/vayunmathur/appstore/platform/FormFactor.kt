package com.vayunmathur.appstore.platform

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/**
 * Runtime form-factor detection for the single merged App Store APK.
 *
 * One APK ships to phones, TVs and watches (same applicationId and signing, as
 * the WearLink handshake requires). [PackageManager.FEATURE_WATCH] is the
 * canonical watch signal: Wear OS devices report the `android.hardware.type.watch`
 * system feature, phones and TVs do not. The manifest deliberately
 * declares no such uses-feature (required=true would block phones,
 * required=false is disallowed for this feature), so the same APK
 * installs on all three; this runtime check is what routes the experience.
 */
object FormFactor {

    /** True when this device reports the watch system feature. */
    fun isWatch(context: Context): Boolean =
        isWatch(context.packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH))

    /** Pure core of [isWatch], split out so unit tests need no Android runtime. */
    fun isWatch(hasWatchSystemFeature: Boolean): Boolean = hasWatchSystemFeature

    /**
     * True on Android TV / Google TV: either [PackageManager.FEATURE_LEANBACK]
     * or [Configuration.UI_MODE_TYPE_TELEVISION] is present (including TV
     * devices and emulators that also report [PackageManager.FEATURE_TOUCHSCREEN]).
     */
    fun isTv(context: Context): Boolean = try {
        val pm = context.packageManager
        val uiModeType = context.resources?.configuration?.uiMode
            ?.and(Configuration.UI_MODE_TYPE_MASK)
        pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            uiModeType == Configuration.UI_MODE_TYPE_TELEVISION
    } catch (_: Exception) {
        false
    }
}
