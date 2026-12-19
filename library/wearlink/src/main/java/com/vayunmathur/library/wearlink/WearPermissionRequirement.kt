package com.vayunmathur.library.wearlink

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.vayunmathur.library.log.Log

/**
 * One blocking permission requirement for the Wear OS initial permissions gate
 * ([WearPermissionsGate]).
 *
 * Each requirement checks itself synchronously via [isGranted], and platform-
 * gated permissions report granted on older API levels so watch apps declare
 * their requirements unconditionally. Ordering is significant: [WearPermissionsGate]
 * steps through missing requirements in list order, ensuring multi-step Android
 * sequences (such as foreground location before background location) are always
 * requested in the valid order.
 */
sealed interface WearPermissionRequirement {
    /** Synchronous check; true means this requirement is satisfied. */
    fun isGranted(context: Context): Boolean

    /** Ordinary Android runtime permissions, requested together in one step. */
    data class Runtime(
        val permissions: Array<String>,
    ) : WearPermissionRequirement {
        override fun isGranted(context: Context): Boolean =
            permissions.all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Runtime) return false
            return permissions.contentEquals(other.permissions)
        }

        override fun hashCode(): Int = permissions.contentHashCode()
    }

    /** Special access to install APKs from unknown sources (watch App Store). */
    data object InstallPackages : WearPermissionRequirement {
        override fun isGranted(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()
    }

    /** Special access to schedule exact alarms (watch Clock). */
    data object ExactAlarms : WearPermissionRequirement {
        override fun isGranted(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
            val manager = context.getSystemService(AlarmManager::class.java)
            return manager?.canScheduleExactAlarms() ?: false
        }
    }

    /** Full-screen intent permission for alarm alerts over the lock screen (API 34+). */
    data object FullScreenIntent : WearPermissionRequirement {
        override fun isGranted(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
            val manager = context.getSystemService(NotificationManager::class.java)
            return manager?.canUseFullScreenIntent() ?: false
        }
    }

    /** Factories for common Wear OS permission requirements. */
    companion object {
        /** API 36+ UWB/ranging runtime permission literal (safe across minSdk 31). */
        const val RANGING_PERMISSION: String = "android.permission.RANGING"

        /** Runtime `POST_NOTIFICATIONS` on API 33+, or empty (satisfied) below API 33. */
        fun notifications(): Runtime =
            Runtime(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    emptyArray()
                },
            )

        /** Runtime `BLUETOOTH_CONNECT` (for the Watch conduit app only). */
        fun bluetooth(): Runtime = Runtime(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))

        /** Foreground location: fine and coarse together (Android 12+ Precise/Approximate dialog). */
        fun foregroundLocation(): Runtime =
            Runtime(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )

        /** Background location, placed after [foregroundLocation] in the requirement list. */
        fun backgroundLocation(): Runtime = Runtime(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))

        /** Runtime microphone permission for watch voice and audio capture. */
        fun microphone(): Runtime = Runtime(arrayOf(Manifest.permission.RECORD_AUDIO))

        /** Runtime UWB/nearby ranging permission (gated by the caller on hardware/SDK support). */
        fun ranging(): Runtime = Runtime(arrayOf(RANGING_PERMISSION))

        /** Runtime `CALL_PHONE` permission for direct watch telephony calls. */
        fun callPhone(): Runtime = Runtime(arrayOf(Manifest.permission.CALL_PHONE))
    }
}

/** Settings intent helpers for Wear OS special permissions and permanent-denial fallback. */
internal object WearSpecialAccess {
    private const val TAG = "WearSpecialAccess"

    private fun packageUri(context: Context): Uri = Uri.fromParts("package", context.packageName, null)

    fun openAppSettings(context: Context) {
        launchSettingsIntent(
            context,
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context)),
            fallbackToAppSettings = false,
        )
    }

    fun requestInstallPackages(context: Context) {
        launchSettingsIntent(
            context,
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri(context)),
            fallbackToAppSettings = true,
        )
    }

    fun requestExactAlarms(context: Context) {
        launchSettingsIntent(
            context,
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri(context)),
            fallbackToAppSettings = true,
        )
    }

    fun requestFullScreenIntent(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            launchSettingsIntent(
                context,
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri(context)),
                fallbackToAppSettings = true,
            )
        } else {
            openAppSettings(context)
        }
    }

    private fun launchSettingsIntent(
        context: Context,
        intent: Intent,
        fallbackToAppSettings: Boolean,
    ) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.status(TAG, "Settings activity unavailable for ${intent.action}", e)
            if (fallbackToAppSettings) openAppSettings(context)
        } catch (e: SecurityException) {
            Log.status(TAG, "Settings launch denied for ${intent.action}", e)
            if (fallbackToAppSettings) openAppSettings(context)
        }
    }
}
