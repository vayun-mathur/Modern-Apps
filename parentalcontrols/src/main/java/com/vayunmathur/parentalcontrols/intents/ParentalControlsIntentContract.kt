package com.vayunmathur.parentalcontrols.intents

import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.parentalcontrols.Route

private const val TAG = "ParentalControlsIntent"

/** Validated command parsed from a parental-controls broadcast receiver intent. */
sealed interface ReceiverIntentCommand {
    /** Reconcile enforcement after boot, package replacement, or wall-clock/timezone change. */
    data object Reconcile : ReceiverIntentCommand

    /** Enforce a per-app daily usage limit trip for a validated [packageName]. */
    data class LimitReached(
        val packageName: String,
    ) : ReceiverIntentCommand

    /** Process a window boundary alarm (or periodic device-limit check when [periodic] is true). */
    data class WindowAlarm(
        val periodic: Boolean,
    ) : ReceiverIntentCommand
}

/**
 * Validated IPC contract for every exported activity and broadcast receiver entry point in
 * Parental Controls.
 *
 * Entry points consume only values produced here so malformed actions, oversized/control-character
 * package names, or unexpected extras cannot reach navigation or enforcement.
 */
object ParentalControlsIntentContract {
    const val ACTION_DASHBOARD = "com.vayunmathur.parentalcontrols.action.DASHBOARD"
    const val ACTION_BEDTIME = "com.vayunmathur.parentalcontrols.action.BEDTIME"
    const val ACTION_APP_LIMITS = "com.vayunmathur.parentalcontrols.action.APP_LIMITS"
    const val ACTION_DOWNTIME = "com.vayunmathur.parentalcontrols.action.DOWNTIME"
    const val ACTION_SCHOOL_TIME = "com.vayunmathur.parentalcontrols.action.SCHOOL_TIME"
    const val ACTION_DAILY_LIMIT = "com.vayunmathur.parentalcontrols.action.DAILY_LIMIT"
    const val ACTION_INTERSTITIAL_SCREEN = "android.app.supervision.action.INTERSTITIAL_SCREEN"
    const val ACTION_MANAGE_SUPERVISION_APP_SETTINGS =
        "android.settings.MANAGE_SUPERVISION_APP_SETTINGS"
    const val ACTION_INSTALL_SUPERVISION_APP =
        "android.app.supervision.action.INSTALL_SUPERVISION_APP"
    const val ACTION_ENABLE_SUPERVISION = "android.app.supervision.action.ENABLE_SUPERVISION"

    const val EXTRA_PIN_SETUP = "com.vayunmathur.parentalcontrols.extra.PIN_SETUP"
    const val EXTRA_PACKAGE_NAME = "com.vayunmathur.parentalcontrols.extra.PACKAGE_NAME"
    const val EXTRA_PERIODIC_CHECK = "com.vayunmathur.parentalcontrols.extra.PERIODIC_CHECK"
    const val EXTRA_BLOCKED_PACKAGE = "com.vayunmathur.parentalcontrols.extra.BLOCKED_PACKAGE"

    private const val MIN_PACKAGE_NAME_LENGTH = 3
    private const val MAX_PACKAGE_NAME_LENGTH = 255
    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
    private val TIME_CHANGE_ACTIONS =
        setOf(
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_DATE_CHANGED,
        )

    /** Validates an incoming [com.vayunmathur.parentalcontrols.MainActivity] intent into a [Route]. */
    fun parseHostIntent(intent: Intent?): Route {
        if (intent == null) return Route.Dashboard
        return when (val action = intent.action) {
            ACTION_BEDTIME, ACTION_MANAGE_SUPERVISION_APP_SETTINGS -> Route.Bedtime
            ACTION_APP_LIMITS -> Route.AppLimits
            ACTION_DOWNTIME -> Route.Downtime
            ACTION_SCHOOL_TIME -> Route.SchoolTime
            ACTION_DAILY_LIMIT -> Route.DailyLimit
            ACTION_DASHBOARD, ACTION_INTERSTITIAL_SCREEN, Intent.ACTION_MAIN, null ->
                if (readBooleanExtra(intent, EXTRA_PIN_SETUP)) Route.PinSetup else Route.Dashboard
            else -> {
                Log.status(TAG, "ignoring unrecognized host action: $action")
                Route.Dashboard
            }
        }
    }

    /** Validates an incoming [com.vayunmathur.parentalcontrols.ui.SetupActivity] intent. */
    fun isValidSetupIntent(intent: Intent?): Boolean {
        val action = intent?.action ?: return true
        if (action == ACTION_INSTALL_SUPERVISION_APP || action == Intent.ACTION_MAIN) return true
        Log.status(TAG, "ignoring unexpected setup action: $action")
        return false
    }

    /** Validates a `BOOT_COMPLETED` receiver intent. */
    fun parseBootIntent(intent: Intent?): ReceiverIntentCommand.Reconcile? =
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) ReceiverIntentCommand.Reconcile else null

    /** Validates a `MY_PACKAGE_REPLACED` receiver intent. */
    fun parsePackageReplacedIntent(intent: Intent?): ReceiverIntentCommand.Reconcile? =
        if (intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            ReceiverIntentCommand.Reconcile
        } else {
            null
        }

    /** Validates a clock/date/timezone change receiver intent. */
    fun parseTimeChangedIntent(intent: Intent?): ReceiverIntentCommand.Reconcile? =
        if (intent?.action in TIME_CHANGE_ACTIONS) ReceiverIntentCommand.Reconcile else null

    /** Validates a per-app limit-reached callback intent. */
    fun parseLimitReachedIntent(intent: Intent?): ReceiverIntentCommand.LimitReached? {
        val raw = readStringExtra(intent, EXTRA_PACKAGE_NAME) ?: return null
        if (!isValidPackageName(raw)) {
            Log.status(TAG, "rejecting malformed limit-reached package extra")
            return null
        }
        return ReceiverIntentCommand.LimitReached(raw)
    }

    /** Validates a window-boundary or periodic budget-check alarm intent. */
    fun parseWindowAlarmIntent(intent: Intent?): ReceiverIntentCommand.WindowAlarm =
        ReceiverIntentCommand.WindowAlarm(periodic = readBooleanExtra(intent, EXTRA_PERIODIC_CHECK))

    /** Validates the optional blocked package extra passed to lock-screen activities. */
    fun parseBlockedPackage(intent: Intent?): String? {
        val raw = readStringExtra(intent, EXTRA_BLOCKED_PACKAGE) ?: return null
        return raw.takeIf(::isValidPackageName)
    }

    /** True when [packageName] matches Android's package identifier syntax with no control characters. */
    fun isValidPackageName(packageName: String): Boolean =
        packageName.length in MIN_PACKAGE_NAME_LENGTH..MAX_PACKAGE_NAME_LENGTH &&
            packageName.none(Char::isISOControl) &&
            PACKAGE_NAME_REGEX.matches(packageName)

    private fun readBooleanExtra(
        intent: Intent?,
        key: String,
    ): Boolean = runCatching { intent?.getBooleanExtra(key, false) == true }.getOrDefault(false)

    private fun readStringExtra(
        intent: Intent?,
        key: String,
    ): String? = runCatching { intent?.getStringExtra(key) }.getOrNull()?.takeIf { it.isNotBlank() }
}
