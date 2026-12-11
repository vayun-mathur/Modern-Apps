package com.vayunmathur.screentime.intents

import android.content.Intent
import com.vayunmathur.screentime.Route

/**
 * Validated IPC entry contract for Screen Time's exported activity and Settings
 * aliases (`DashboardActivity`, `WindDownActivity`, `AppDetailsActivity`).
 *
 * Every external intent is parsed and validated here before reaching navigation:
 * `package:` URIs must carry the `package` scheme, and package names must match
 * Android's package grammar and length cap so untrusted callers cannot inject
 * malformed, oversized, or control-character strings into routes or lookups.
 */
object ScreenTimeEntryIntent {
    const val EXTRA_DETAILS_PACKAGE = "com.vayunmathur.screentime.extra.DETAILS_PACKAGE"

    const val ACTION_DASHBOARD = "com.vayunmathur.screentime.action.DASHBOARD"
    const val ACTION_APP_DETAILS = "com.vayunmathur.screentime.action.APP_DETAILS"
    const val ACTION_BEDTIME_SETTINGS = "android.settings.BEDTIME_SETTINGS"

    // String literal, not Intent.ACTION_SHOW_SUSPENDED_APP_DETAILS: the constant is absent
    // from this SDK's Intent, and the action string is stable platform surface.
    const val ACTION_SHOW_SUSPENDED_APP_DETAILS =
        "android.intent.action.SHOW_SUSPENDED_APP_DETAILS"

    private const val MAX_PACKAGE_NAME_LENGTH = 255
    private const val PACKAGE_SCHEME = "package"
    private val PACKAGE_NAME_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    /** Resolves an incoming [intent] into a validated [Route]; defaults to [Route.Dashboard]. */
    fun parse(intent: Intent?): Route =
        when (intent?.action) {
            ACTION_BEDTIME_SETTINGS -> Route.WindDown
            ACTION_APP_DETAILS -> Route.AppDetails(validatedDetailsPackage(intent) ?: "")
            ACTION_SHOW_SUSPENDED_APP_DETAILS -> Route.AppDetails(validatedDetailsPackage(intent) ?: "")
            else -> validatedDetailsPackage(intent)?.let { Route.AppDetails(it) } ?: Route.Dashboard
        }

    /** True when [name] is a syntactically valid Android application package name. */
    fun isValidPackageName(name: String?): Boolean =
        name != null &&
            name.length <= MAX_PACKAGE_NAME_LENGTH &&
            PACKAGE_NAME_REGEX.matches(name)

    private fun validatedDetailsPackage(intent: Intent?): String? {
        intent ?: return null
        val raw =
            if (intent.action == ACTION_SHOW_SUSPENDED_APP_DETAILS) {
                val data = intent.data
                if (data?.scheme == PACKAGE_SCHEME) {
                    data.schemeSpecificPart?.removePrefix("$PACKAGE_SCHEME:")
                } else {
                    intent.getStringExtra(EXTRA_DETAILS_PACKAGE)
                }
            } else {
                intent.getStringExtra(EXTRA_DETAILS_PACKAGE)
            }
        return raw?.takeIf { isValidPackageName(it) }
    }
}
