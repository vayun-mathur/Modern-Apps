package com.vayunmathur.email.platform

import android.content.Context
import android.content.pm.PackageManager

/** Runtime watch detection for the single merged Email APK (see contacts/notes pattern). */
object FormFactor {
    fun isWatch(context: Context): Boolean =
        isWatch(context.packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH))

    fun isWatch(hasWatchSystemFeature: Boolean): Boolean = hasWatchSystemFeature
}
