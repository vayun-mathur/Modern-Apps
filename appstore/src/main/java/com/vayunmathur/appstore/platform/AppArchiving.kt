package com.vayunmathur.appstore.platform

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.vayunmathur.appstore.data.installer.UnarchiveStatusReceiver
import com.vayunmathur.library.log.Log

/**
 * The store's only seam onto the Android 15 (API 35) app-archiving APIs.
 *
 * Every archiving API — `PackageInstaller.requestArchive` /
 * `requestUnarchive` / `reportUnarchivalStatus`,
 * `PackageManager.getArchivedPackage` / `isAppArchivable`,
 * `SessionParams.setUnarchiveId`, `Intent.ACTION_UNARCHIVE_PACKAGE` — was
 * added in API 35 (verified in the compileSdk 37 SDK stubs:
 * `data/api-versions.xml` marks each `since="35"`). This module compiles
 * against SDK 37 but still runs on older devices, so every call site here
 * is gated on [isSupported] before any API-35 class member is touched; on
 * older devices each method is an inert no-op / false. No reflection.
 *
 * Restore flow, end to end:
 *  1. The user archives an app (system Settings, or [requestArchive]
 *     below): the APK is removed, user data and a launcher placeholder
 *     stay.
 *  2. The user taps the placeholder (or Restore on the detail page, which
 *     calls [requestUnarchive]): the system addresses
 *     `ACTION_UNARCHIVE_PACKAGE` to this store when it is the installer
 *     of record, handled by `data.installer.UnarchiveReceiver`.
 *  3. The receiver reports `UNARCHIVAL_OK` via [reportUnarchivalStatus],
 *     re-downloads the app through the ordinary verified install pipeline
 *     with the session carrying the unarchive id (see
 *     `SessionInstaller`), and the system restores the archived data.
 *     The platform never supplies the APK bytes itself.
 */
object AppArchiving {

    private const val TAG = "AppArchiving"

    /** API 35 (`VanillaIceCream`) is where every archiving API landed. */
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

    /** True when [packageName] is currently in the archived state. */
    fun isArchived(context: Context, packageName: String): Boolean {
        if (!isSupported()) return false
        return runCatching {
            context.packageManager.getArchivedPackage(packageName) != null
        }.getOrDefault(false)
    }

    /** True when the system says [packageName] may be archived at all. */
    fun isArchivable(context: Context, packageName: String): Boolean {
        if (!isSupported()) return false
        return runCatching {
            context.packageManager.isAppArchivable(packageName)
        }.getOrDefault(false)
    }

    /**
     * Answer a system unarchive request. [status] is one of the
     * `PackageInstaller.UNARCHIVAL_*` codes; `UNARCHIVAL_OK` must be sent
     * before any longer asynchronous work (e.g. the re-download) starts.
     * Failures to report (unknown id, older device) are logged, not thrown:
     * the receiver must never crash on a broadcast it cannot answer.
     */
    fun reportUnarchivalStatus(context: Context, unarchiveId: Int, status: Int) {
        if (!isSupported()) return
        runCatching {
            context.packageManager.packageInstaller
                .reportUnarchivalStatus(unarchiveId, status, 0L, null)
        }.onFailure { Log.status(TAG, "report status $status for $unarchiveId", it) }
    }

    /**
     * Ask the system to archive [packageName] (APK removed, data kept).
     * Requires the `REQUEST_DELETE_PACKAGES` permission this store already
     * declares. The verdict arrives at the status sender below (generic
     * install-status extras); callers observe the resulting state via
     * [isArchived] rather than that callback.
     */
    fun requestArchive(context: Context, packageName: String): Boolean {
        if (!isSupported()) return false
        return runCatching {
            context.packageManager.packageInstaller
                .requestArchive(packageName, statusSender(context, packageName))
            true
        }.onFailure { Log.status(TAG, "requestArchive $packageName", it) }
            .getOrDefault(false)
    }

    /**
     * Ask the responsible installer (this store, for apps it installed) to
     * restore an archived [packageName]. This is the caller side of the
     * contract: the system forwards the request, shows any confirmation
     * the launcher opted into, and reports acceptance through
     * `EXTRA_UNARCHIVE_STATUS` to [UnarchiveStatusReceiver]; the actual
     * reinstall then runs through [requestArchive]'s counterpart receiver
     * flow and completion is observable as the package returning.
     * Requires `REQUEST_INSTALL_PACKAGES`, already declared.
     */
    fun requestUnarchive(context: Context, packageName: String): Boolean {
        if (!isSupported()) return false
        return runCatching {
            context.packageManager.packageInstaller
                .requestUnarchive(packageName, statusSender(context, packageName))
            true
        }.onFailure { Log.status(TAG, "requestUnarchive $packageName", it) }
            .getOrDefault(false)
    }

    private fun statusSender(context: Context, packageName: String): android.content.IntentSender {
        val intent = Intent(context, UnarchiveStatusReceiver::class.java).apply {
            action = UnarchiveStatusReceiver.ACTION_UNARCHIVE_STATUS
            putExtra(UnarchiveStatusReceiver.EXTRA_PACKAGE_NAME, packageName)
        }
        return PendingIntent.getBroadcast(
            context,
            packageName.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        ).intentSender
    }
}
