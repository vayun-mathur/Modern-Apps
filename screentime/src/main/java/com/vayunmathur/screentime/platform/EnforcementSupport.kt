package com.vayunmathur.screentime.platform

import android.content.Context
import android.content.pm.PackageManager

/**
 * Which enforcement abilities this install actually holds.
 *
 * On MAOS the `SYSTEM_WELLBEING` role (pinned to this package by
 * `config_systemWellbeing`) grants the signature|privileged|role permissions
 * below at install time. Everywhere else they stay denied, and each consumer
 * degrades instead of failing: the launcher icon stays (see
 * `ScreenTimeApplication`), the Limits tab is hidden, the usage self-grant
 * falls back to the user's Settings toggle, and grayscale stays off.
 */
object EnforcementSupport {
    /** Pause apps and get threshold callbacks: the app-limits feature set. */
    fun limitsSupported(context: Context): Boolean =
        granted(context, PERMISSION_SUSPEND_APPS) && granted(context, PERMISSION_OBSERVE_APP_USAGE)

    /** Write the daltonizer Secure keys: the system-grayscale effect. */
    fun grayscaleSupported(context: Context): Boolean = granted(context, PERMISSION_WRITE_SECURE_SETTINGS)

    private fun granted(
        context: Context,
        permission: String,
    ): Boolean = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private const val PERMISSION_SUSPEND_APPS = "android.permission.SUSPEND_APPS"
    private const val PERMISSION_OBSERVE_APP_USAGE = "android.permission.OBSERVE_APP_USAGE"
    private const val PERMISSION_WRITE_SECURE_SETTINGS = "android.permission.WRITE_SECURE_SETTINGS"
}
