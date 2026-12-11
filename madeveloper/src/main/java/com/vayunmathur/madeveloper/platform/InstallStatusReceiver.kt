package com.vayunmathur.madeveloper.platform

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages

/** Receives PackageInstaller session results for pushed installs. */
class InstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != ACTION) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME) ?: ""
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm != null) {
                    try {
                        context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: ActivityNotFoundException) {
                        Log.error(TAG, "No installer UI available for $pkg", e)
                        AppMessages.show("No installer available for $pkg")
                    } catch (e: SecurityException) {
                        Log.error(TAG, "Could not launch installer confirmation for $pkg", e)
                        AppMessages.show("Could not launch installer for $pkg")
                    }
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                Log.status(TAG, "Installed $pkg")
                if (pkg.isNotBlank()) AppMessages.show("Installed $pkg")
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                Log.status(TAG, "Install cancelled for $pkg")
            }

            else -> {
                Log.error(TAG, "Install failed for $pkg status=$status")
                if (pkg.isNotBlank()) AppMessages.show("Install failed for $pkg")
            }
        }
    }

    /** Logging tag and intent action for install results. */
    companion object {
        private const val TAG = "MaDevInstall"
        const val ACTION = "com.vayunmathur.madeveloper.INSTALL_STATUS"
    }
}
