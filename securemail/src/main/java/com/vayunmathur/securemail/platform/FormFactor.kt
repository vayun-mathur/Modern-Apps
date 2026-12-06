package com.vayunmathur.securemail.platform

import android.content.Context
import android.content.pm.PackageManager

/** Runtime watch detection for the single merged SecureMail APK. */
object FormFactor {
    fun isWatch(context: Context): Boolean =
        isWatch(context.packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH))

    fun isWatch(hasWatchSystemFeature: Boolean): Boolean = hasWatchSystemFeature
}
