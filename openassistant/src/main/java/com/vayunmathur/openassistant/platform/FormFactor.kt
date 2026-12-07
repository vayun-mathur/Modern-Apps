package com.vayunmathur.openassistant.platform

import android.content.Context
import android.content.pm.PackageManager

/**
 * Runtime form-factor detection for the single merged OpenAssistant APK.
 *
 * One APK ships to phones and watches (same applicationId and signing, as
 * the WearLink handshake requires). [PackageManager.FEATURE_WATCH] is the
 * canonical signal: Wear OS devices report the `android.hardware.type.watch`
 * system feature, phones and tablets do not. The manifest deliberately
 * declares no such uses-feature (required=true would block phones,
 * required=false is disallowed for this feature), so the same APK
 * installs on both; this runtime check is what routes the experience.
 */
object FormFactor {
    /** True when this device reports the watch system feature. */
    fun isWatch(context: Context): Boolean =
        isWatch(context.packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH))

    /** Pure core of [isWatch], split out so unit tests need no Android runtime. */
    fun isWatch(hasWatchSystemFeature: Boolean): Boolean = hasWatchSystemFeature
}
