package com.vayunmathur.appstore.data.installer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.priority
import com.vayunmathur.appstore.data.AppStoreDatabaseRepository
import com.vayunmathur.appstore.data.CatalogRepository
import com.vayunmathur.appstore.data.SettingsRepository
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.accrescent.AccrescentRepository
import com.vayunmathur.appstore.data.play.PlayRepository
import com.vayunmathur.appstore.data.security.ApkCertificates
import com.vayunmathur.appstore.domain.UnarchiveRequest
import com.vayunmathur.appstore.platform.AppArchiving
import com.vayunmathur.appstore.platform.FormFactor
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Handles the system's `ACTION_UNARCHIVE_PACKAGE` broadcast: a user tapped
 * an archived app whose installer of record is this store.
 *
 * The receiver is exported because the system (another uid) must be able
 * to deliver to it. Export alone is not trust: a spoofed broadcast can
 * arrive from any app, so the request is only acted on when the pure
 * provenance check ([UnarchiveRequest.shouldRestore]) passes — the
 * package is still archived and the OS installer record names this store.
 * Anything else is answered with `UNARCHIVAL_GENERIC_ERROR` (or ignored
 * when there is no id to answer against) and never downloaded.
 *
 * On a valid request the store reports `UNARCHIVAL_OK` before the longer
 * re-download starts, then reinstalls through the ordinary verified
 * pipeline ([InstallCoordinator.install] with the unarchive id, which
 * `SessionInstaller` stamps via `SessionParams.setUnarchiveId`); the
 * system restores the archived user data when that session commits. The
 * platform supplies no APK: resolution mirrors the detail page — local
 * catalogue first, then Accrescent's signed allowlist, then Play, each
 * only when that source is enabled.
 */
class UnarchiveReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // Watch experience has no archiving flow; its installer verdicts
        // belong to InstallResultReceiver.
        if (FormFactor.isWatch(context)) return
        if (!AppArchiving.isSupported()) return
        val request = UnarchiveRequest.parse(
            action = intent.action,
            packageName = intent.getStringExtra(UnarchiveRequest.EXTRA_PACKAGE_NAME),
            unarchiveId = intent.getIntExtra(UnarchiveRequest.EXTRA_UNARCHIVE_ID, -1),
            allUsers = intent.getBooleanExtra(UnarchiveRequest.EXTRA_ALL_USERS, false),
        ) ?: return

        val sourceInfo = runCatching {
            context.packageManager.getInstallSourceInfo(request.packageName)
        }.getOrNull()
        val installerPackage = sourceInfo?.installingPackageName
        val updateOwnerPackage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { sourceInfo?.updateOwnerPackageName }.getOrNull()
        } else {
            null
        }
        val restore = UnarchiveRequest.shouldRestore(
            isArchived = AppArchiving.isArchived(context, request.packageName),
            installerPackage = installerPackage,
            updateOwnerPackage = updateOwnerPackage,
            ownPackage = context.packageName,
        )
        if (!restore) {
            Log.status(TAG, "Ignoring unarchive request for ${request.packageName}: not ours or not archived")
            AppArchiving.reportUnarchivalStatus(
                context, request.unarchiveId, PackageInstaller.UNARCHIVAL_GENERIC_ERROR,
            )
            return
        }

        val pending = goAsync()
        val appContext = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                restore(appContext, request)
            } finally {
                pending.finish()
                scope.cancel()
            }
        }
    }

    private suspend fun restore(context: Context, request: UnarchiveRequest) {
        // A cold-started receiver process has no TLS stack yet (same
        // cold-start the update worker handles).
        NetworkClient.init(context, TrustBundle.STANDARD)
        val scope = CoroutineScope(SupervisorJob())
        val db = AppStoreDatabaseRepository.get(context).database
        val catalog = CatalogRepository(context, db, scope)
        val accrescent = AccrescentRepository(context, db)
        val play = PlayRepository(context)
        try {
            val enabled = SettingsRepository(context, scope).readEnabledSources()
            val app = resolveApp(catalog, accrescent, play, enabled, request.packageName)
            if (app == null) {
                Log.status(TAG, "No enabled source offers ${request.packageName} to restore")
                AppArchiving.reportUnarchivalStatus(
                    context, request.unarchiveId, PackageInstaller.UNARCHIVAL_GENERIC_ERROR,
                )
                return
            }
            // UNARCHIVAL_OK before the longer download, as the contract
            // requires; it means "will commence", not "has finished".
            AppArchiving.reportUnarchivalStatus(
                context, request.unarchiveId, PackageInstaller.UNARCHIVAL_OK,
            )
            val coordinator = InstallCoordinator(context, db, play, accrescent, scope) {
                ApkCertificates.selfSigners(context)
            }
            val outcome = coordinator.install(app, unarchiveId = request.unarchiveId)
            if (!outcome.started) {
                Log.status(TAG, "Restore of ${request.packageName} did not start: ${outcome.verification}")
                AppArchiving.reportUnarchivalStatus(
                    context, request.unarchiveId, PackageInstaller.UNARCHIVAL_GENERIC_ERROR,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            // A restore must fail as a reported status, never as a crashed
            // receiver: IOException, gRPC and Room failures all land here.
            Log.error(TAG, "Restore of ${request.packageName} failed", expected)
            AppArchiving.reportUnarchivalStatus(
                context, request.unarchiveId, PackageInstaller.UNARCHIVAL_GENERIC_ERROR,
            )
        } finally {
            scope.cancel()
            accrescent.shutdown()
        }
    }

    /** Detail-page resolution order, restricted to enabled sources. */
    private suspend fun resolveApp(
        catalog: CatalogRepository,
        accrescent: AccrescentRepository,
        play: PlayRepository,
        enabled: Set<AppSource>,
        packageName: String,
    ): UnifiedApp? {
        val cached = catalog.byPackage(packageName)?.takeIf { it.source in enabled }
        if (cached != null && cached.source.priority < AppSource.ACCRESCENT.priority) {
            return cached
        }
        if (AppSource.ACCRESCENT in enabled && accrescent.entryFor(packageName) != null) {
            return accrescent.details(packageName) ?: UnifiedApp(
                packageName = packageName,
                source = AppSource.ACCRESCENT,
                name = packageName.substringAfterLast('.'),
            )
        }
        if (cached != null) return cached
        if (AppSource.PLAYSTORE in enabled) {
            play.details(packageName)?.let { return it }
        }
        return null
    }

    private companion object {
        const val TAG = "UnarchiveReceiver"
    }
}

/**
 * Receives the verdicts of this store's own `requestArchive` /
 * `requestUnarchive` calls (see [AppArchiving]).
 *
 * For unarchive requests the system sends `EXTRA_UNARCHIVE_STATUS`; when
 * it is not `UNARCHIVAL_OK` it also sets `Intent.EXTRA_INTENT` with the
 * follow-up the user must take (a confirmation, a storage dialog, a
 * failure dialog). That intent is the system's UI, not ours, so it is
 * started as-is. Archive requests report through the generic
 * `EXTRA_STATUS` instead and need no follow-up here: the archived state
 * is re-read from PackageManager wherever it is shown.
 */
class UnarchiveStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (FormFactor.isWatch(context)) return
        val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME)
            ?: intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME)
        if (intent.hasExtra(PackageInstaller.EXTRA_UNARCHIVE_STATUS)) {
            val status = intent.getIntExtra(
                PackageInstaller.EXTRA_UNARCHIVE_STATUS,
                PackageInstaller.UNARCHIVAL_GENERIC_ERROR,
            )
            Log.status(TAG, "Unarchive status for $pkg: $status")
            if (status == PackageInstaller.UNARCHIVAL_OK) return
            val followUp = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            } ?: return
            followUp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(followUp) }
                .onFailure { Log.status(TAG, "Failed to start unarchive follow-up for $pkg", it) }
            return
        }
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS)
        Log.status(TAG, "Archive status for $pkg: $status")
    }

    /** Holds broadcast action and extra constants for unarchive status callbacks. */
    companion object {
        const val ACTION_UNARCHIVE_STATUS = "com.vayunmathur.appstore.UNARCHIVE_STATUS"
        const val EXTRA_PACKAGE_NAME = "com.vayunmathur.appstore.extra.UNARCHIVE_PACKAGE"
        private const val TAG = "UnarchiveStatusReceiver"
    }
}
