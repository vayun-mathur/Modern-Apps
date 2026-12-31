package com.vayunmathur.appstore.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.PlayStoreLinks
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.installer.SessionInstaller
import com.vayunmathur.appstore.data.security.VerificationResult
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---- Actions ----
// Moved from AppStoreViewModel.kt (FileLength split); behavior identical.

private const val ACTION_TAG = "AppStoreActionOps"

/**
 * Formats the user-facing status message for a completed [InstallCoordinator.install] outcome.
 *
 * Transient transport/dispenser failures use `install_failed_reason` ("Couldn't install X: …")
 * so users never see a rate-limit or 5xx error mislabelled as "was blocked".
 */
internal fun formatInstallOutcomeMessage(
    context: Context,
    app: UnifiedApp,
    outcome: SessionInstaller.Outcome,
): String {
    val displayName = app.name.takeIf { it.isNotBlank() } ?: app.packageName
    return when (val v = outcome.verification) {
        is VerificationResult.Rejected ->
            if (outcome.transientFailure) {
                context.getString(R.string.install_failed_reason, displayName, v.reason)
            } else {
                context.getString(R.string.install_blocked, displayName, v.reason)
            }
        is VerificationResult.Unverified ->
            if (outcome.started) {
                context.getString(R.string.install_started_unverified, displayName)
            } else {
                context.getString(R.string.install_failed, displayName)
            }
        is VerificationResult.Verified ->
            if (outcome.started) {
                context.getString(R.string.install_started, displayName)
            } else {
                context.getString(R.string.install_failed, displayName)
            }
    }
}

internal fun AppStoreViewModel.installImpl(app: UnifiedApp) {
    // A watch face's Install is the wear send: it can never install on
    // this device, so route the tap there instead of the phone installer.
    if (app.source == com.vayunmathur.appstore.data.AppSource.WATCH_FACES) {
        wearSync.sendToWatch(app)
        return
    }
    viewModelScope.launch {
        val outcome = installer.install(app)
        AppMessages.show(formatInstallOutcomeMessage(context, app, outcome))
        if (outcome.started) {
            // PackageInstaller commits asynchronously; give it a moment before the
            // installed list is re-read, or the row still shows the old version.
            delay(AppStoreViewModel.INSTALL_SETTLE_MS)
            installedRepo.refresh()
        }
    }
}

internal fun AppStoreViewModel.restoreAppImpl(packageName: String) {
    // The system drives any confirmation and the reinstall itself
    // (through UnarchiveReceiver); the installed sweep is re-read so
    // the page settles once the package returns.
    AppArchiving.requestUnarchive(context, packageName)
    viewModelScope.launch {
        delay(AppStoreViewModel.INSTALL_SETTLE_MS)
        installedRepo.refresh()
    }
}

internal fun AppStoreViewModel.archiveAppImpl(packageName: String) {
    AppArchiving.requestArchive(context, packageName)
    viewModelScope.launch {
        delay(AppStoreViewModel.INSTALL_SETTLE_MS)
        installedRepo.refresh()
    }
}

internal fun AppStoreViewModel.openAppImpl(packageName: String) {
    val launchIntent =
        runCatching {
            context.packageManager.getLaunchIntentForPackage(packageName)
        }.getOrNull()
    if (launchIntent == null) {
        openInPlayStoreImpl(packageName)
        return
    }
    launchExternal(launchIntent)
}

internal fun AppStoreViewModel.uninstallAppImpl(packageName: String) {
    launchExternal(
        intent =
            Intent(Intent.ACTION_DELETE, "package:$packageName".toUri())
                .putExtra(Intent.EXTRA_RETURN_RESULT, true),
        failureMessage = context.getString(R.string.uninstaller_unavailable),
    )
}

internal fun AppStoreViewModel.openInPlayStoreImpl(packageName: String) {
    val marketIntent = Intent(Intent.ACTION_VIEW, "market://details?id=$packageName".toUri())
    if (launchExternal(marketIntent, reportFailure = false)) return
    launchExternal(Intent(Intent.ACTION_VIEW, PlayStoreLinks.playStoreUrl(packageName).toUri()))
}

internal fun AppStoreViewModel.openInBrowserImpl(url: String) {
    val trimmed = url.trim()
    if (trimmed.isBlank()) return
    val uri = trimmed.toUri()
    val scheme = uri.scheme?.lowercase()
    if (scheme != "https" && scheme != "http") return
    launchExternal(Intent(Intent.ACTION_VIEW, uri))
}

internal fun AppStoreViewModel.shareAppImpl(app: UnifiedApp) {
    val link = app.website ?: PlayStoreLinks.playStoreUrl(app.packageName)
    val share =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, context.getString(R.string.share_app_text, app.name, link))
        }
    launchExternal(Intent.createChooser(share, null))
}

internal fun AppStoreViewModel.launchExternal(
    intent: Intent,
    failureMessage: String? = null,
    reportFailure: Boolean = true,
): Boolean =
    if (reportFailure) {
        try {
            ExternalIntents.launch(context, intent, failureMessage)
        } catch (expected: SecurityException) {
            Log.status(ACTION_TAG, "Refused to launch ${intent.action}: ${expected.message}")
            AppMessages.show(
                failureMessage ?: context.getString(R.string.no_app_found),
            )
            false
        }
    } else {
        try {
            context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (expected: ActivityNotFoundException) {
            Log.dev(ACTION_TAG, "No handler for ${intent.action}: ${expected.message}")
            false
        } catch (expected: SecurityException) {
            Log.status(ACTION_TAG, "Refused to launch ${intent.action}: ${expected.message}")
            false
        }
    }
