package com.vayunmathur.logviewer.intents

import android.content.Intent
import android.os.BadParcelableException
import com.vayunmathur.library.log.Log

/**
 * The intent contract this app shares with the platform.
 *
 * **These strings are the wire format and must match
 * `frameworks/base/core/java/android/ext/LogViewerApp.java` exactly.** The framework is the
 * producer: `SystemErrorNotification`, `TombstoneHandler` and `DropBoxMonitor` all build their
 * intents through `LogViewerApp.createBaseErrorReportIntent()`, which sets the action and calls
 * `setPackage(PACKAGE_NAME)`. If a name here disagrees with the one there, nothing errors - the
 * activity opens and the report is simply empty.
 *
 * The three actions are derived from the package name and so changed with the rename, which is why
 * `LogViewerApp.PACKAGE_NAME` is patched to `com.vayunmathur.logviewer` in
 * `vendor/modern-apps/patches/frameworks_base.patch`. The extras are **bare short strings** and did
 * not change - do not "correct" them to package-qualified names.
 */
object LogViewerIntents {
    private const val TAG = "LogViewerIntents"
    private const val MAX_PACKAGE_NAME_LENGTH = 256
    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)*$")

    const val PACKAGE_NAME = "com.vayunmathur.logviewer"

    const val ACTION_ERROR_REPORT = "$PACKAGE_NAME.ERROR_REPORT"
    const val ACTION_LOGCAT = "$PACKAGE_NAME.LOGCAT"
    const val ACTION_PKG_LOGCAT = "$PACKAGE_NAME.PKG_LOGCAT"

    const val EXTRA_ERROR_TYPE = "type"
    const val EXTRA_GZIPPED_MESSAGE = "gzipped_msg"
    const val EXTRA_SOURCE_APP_INFO = "source_app_info"
    const val EXTRA_SHOW_REPORT_BUTTON = "show_report_button"
    const val EXTRA_TEXT_TOMBSTONE_FILE_PATH = "text_tombstone_file_path"
    const val EXTRA_TEXT_TOMBSTONE_LAST_MODIFIED_TIME = "text_tombstone_last_modified"
    const val EXTRA_PREFER_TEXT_TOMBSTONE = "prefer_text_tombstone"

    /** Validated launch payload for [LogcatActivity]. */
    data class LogcatLaunchRequest(
        val targetPackage: String?,
    )

    /**
     * Validates an incoming [LogcatActivity] intent.
     *
     * Accepts [ACTION_LOGCAT], [ACTION_PKG_LOGCAT], or an explicit internal launch with no action.
     * Rejects unknown actions, malformed package names, or [ACTION_PKG_LOGCAT] without a package.
     */
    fun parseLogcatIntent(intent: Intent?): LogcatLaunchRequest? {
        val action = intent?.action
        val validAction = intent != null && (action == null || action == ACTION_LOGCAT || action == ACTION_PKG_LOGCAT)
        if (!validAction) {
            Log.error(TAG, "unexpected logcat action: $action")
            return null
        }
        val rawPackage =
            try {
                intent.getStringExtra(Intent.EXTRA_PACKAGE_NAME)
            } catch (e: BadParcelableException) {
                Log.error(TAG, "malformed logcat intent extras", e)
                return null
            }
        val trimmed = rawPackage?.trim()
        val missingRequiredPackage = action == ACTION_PKG_LOGCAT && trimmed.isNullOrEmpty()
        val invalidPackage = trimmed != null && !isValidPackageName(trimmed)
        if (missingRequiredPackage || invalidPackage) {
            Log.error(TAG, "invalid or missing logcat target package for action=$action")
            return null
        }
        return LogcatLaunchRequest(targetPackage = trimmed)
    }

    /**
     * Validates that an incoming [ErrorReportActivity] intent carries a supported action
     * and readable extras.
     */
    fun isValidErrorReportIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        val action = intent.action
        if (action != ACTION_ERROR_REPORT && action != Intent.ACTION_APP_ERROR) {
            Log.error(TAG, "unexpected error report action: $action")
            return false
        }
        return try {
            intent.extras != null
        } catch (e: BadParcelableException) {
            Log.error(TAG, "malformed error report intent extras", e)
            false
        }
    }

    internal fun isValidPackageName(packageName: String): Boolean =
        packageName.length in 1..MAX_PACKAGE_NAME_LENGTH && PACKAGE_NAME_REGEX.matches(packageName)
}
