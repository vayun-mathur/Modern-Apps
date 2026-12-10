package com.vayunmathur.wallet.platform

import android.content.Context
import android.content.pm.PackageManager

/**
 * Runtime form-factor detection for the single merged Wallet APK.
 * One APK ships to phones and watches (same applicationId and signing,
 * as the WearLink handshake requires); the manifest deliberately declares
 * no `android.hardware.type.watch` uses-feature, so this runtime check
 * routes the experience.
 */
object FormFactor {
    /** True when this device reports the watch system feature. */
    fun isWatch(context: Context): Boolean =
        isWatch(context.packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH))

    /** Pure core of [isWatch], split out so unit tests need no Android runtime. */
    fun isWatch(hasWatchSystemFeature: Boolean): Boolean = hasWatchSystemFeature
}
