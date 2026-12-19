package com.vayunmathur.watch.platform

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.vayunmathur.library.log.Log
import com.vayunmathur.watch.R

/**
 * Fallback delivery for watch "Open on phone" requests when the Watch app
 * does not hold `SYSTEM_ALERT_WINDOW` (`Settings.canDrawOverlays == false`):
 * posts an auto-cancel high-importance notification whose tap opens the target
 * app directly under `BAL_ALLOW_NOTIFICATION_TOKEN`.
 */
object OpenOnPhoneNotifier {
    private const val TAG = "OpenOnPhoneNotifier"
    internal const val CHANNEL_ID = "watch_open_on_phone"
    private const val NOTIFICATION_ID_BASE = 0x5760

    fun post(
        context: Context,
        targetPackage: String,
        entityId: String,
        launchIntent: Intent,
    ): Boolean {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannel(context, manager)
        val appLabel = resolveAppLabel(context, targetPackage)
        val requestCode = (targetPackage.hashCode() * 31) xor entityId.hashCode()
        val pendingIntent =
            PendingIntent.getActivity(
                context,
                requestCode,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.open_on_phone_notification_title, appLabel))
                .setContentText(context.getString(R.string.open_on_phone_notification_text))
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
        return try {
            manager.notify(notificationIdFor(targetPackage), notification)
            true
        } catch (expected: SecurityException) {
            Log.status(TAG, "open-on-phone fallback notification denied for $targetPackage", expected)
            false
        }
    }

    internal fun notificationIdFor(targetPackage: String): Int =
        NOTIFICATION_ID_BASE + (targetPackage.hashCode() and 0x0FFF)

    internal fun resolveAppLabel(
        context: Context,
        targetPackage: String,
    ): String {
        val pm = context.packageManager
        val resolved =
            runCatching {
                val info = pm.getApplicationInfo(targetPackage, 0)
                pm.getApplicationLabel(info).toString().trim()
            }.getOrNull()
        if (!resolved.isNullOrEmpty()) return resolved
        return fallbackAppLabel(targetPackage)
    }

    internal fun fallbackAppLabel(targetPackage: String): String =
        targetPackage.substringAfterLast('.').replaceFirstChar { it.uppercase() }

    private fun ensureChannel(
        context: Context,
        manager: NotificationManager,
    ) {
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.open_on_phone_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
    }
}
