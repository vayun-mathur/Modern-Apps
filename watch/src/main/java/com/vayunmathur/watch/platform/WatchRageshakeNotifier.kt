package com.vayunmathur.watch.platform

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.vayunmathur.library.log.Log
import com.vayunmathur.watch.MainActivity
import com.vayunmathur.watch.R

/**
 * Posts a tappable phone notification when the paired watch sends a bug report
 * over the WearLink conduit, opening [MainActivity] directly into the rageshake
 * report dialog (which automatically embeds the received `watch_rageshake.zip`).
 */
object WatchRageshakeNotifier {
    const val EXTRA_OPEN_RAGESHAKE = "com.vayunmathur.watch.extra.OPEN_RAGESHAKE"
    private const val TAG = "WatchRageshakeNotifier"
    private const val CHANNEL_ID = "watch_rageshake"
    private const val NOTIFICATION_ID = 0x5752

    fun post(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.watch_rageshake_channel),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
            val intent =
                Intent(context, MainActivity::class.java)
                    .putExtra(EXTRA_OPEN_RAGESHAKE, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pending =
                PendingIntent.getActivity(
                    context,
                    NOTIFICATION_ID,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            val notification =
                NotificationCompat
                    .Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                    .setContentTitle(context.getString(R.string.watch_rageshake_notification_title))
                    .setContentText(context.getString(R.string.watch_rageshake_notification_text))
                    .setContentIntent(pending)
                    .setAutoCancel(true)
                    .build()
            manager.notify(NOTIFICATION_ID, notification)
        }.onFailure { e ->
            Log.status(TAG, "Failed to post watch rageshake notification", e)
        }
    }
}
