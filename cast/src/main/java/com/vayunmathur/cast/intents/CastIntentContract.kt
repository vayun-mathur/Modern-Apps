package com.vayunmathur.cast.intents

import android.content.Intent
import android.content.pm.PackageManager
import com.android.media.remotedisplay.RemoteDisplayProvider
import com.vayunmathur.library.log.Log

private const val TAG = "CastIntentContract"
private const val MAX_CALLER_LABEL_CHARS = 128

/**
 * Validated entry-point contracts for `:cast`'s exported components.
 *
 * Every exported activity and service validates its incoming intent or framework-established caller
 * identity here before passing values into the session layer.
 */
object CastIntentContract {
    /**
     * Resolves a validated display label for `CastPickerActivity`'s framework-supplied
     * [callingPackage], or empty when the caller is absent or unresolvable.
     */
    fun resolvePickerCallerLabel(
        packageManager: PackageManager,
        callingPackage: String?,
    ): String {
        val caller = callingPackage?.trim()?.takeIf { it.isNotEmpty() } ?: return ""
        return try {
            val info = packageManager.getApplicationInfo(caller, 0)
            packageManager.getApplicationLabel(info)
                .toString()
                .trim()
                .take(MAX_CALLER_LABEL_CHARS)
        } catch (e: PackageManager.NameNotFoundException) {
            Log.dev(TAG, "could not resolve picker caller '$caller': ${e.javaClass.simpleName}")
            ""
        } catch (e: SecurityException) {
            Log.dev(TAG, "could not resolve picker caller '$caller': ${e.javaClass.simpleName}")
            ""
        }
    }

    /** True only when [intent] carries the exact remote-display provider bind action. */
    fun isRemoteDisplayBind(intent: Intent?): Boolean =
        intent?.action == RemoteDisplayProvider.SERVICE_INTERFACE
}
