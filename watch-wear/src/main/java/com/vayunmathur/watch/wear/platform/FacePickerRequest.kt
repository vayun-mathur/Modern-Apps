package com.vayunmathur.watch.wear.platform

import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import com.vayunmathur.library.log.Log
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.ui.FacePickerActivity

/**
 * Background-safe delivery of a phone-requested face-picker open.
 *
 * A plain `startActivity` from the conduit callback is refused by the
 * platform background-activity-launch rules (the calling process is a
 * foreground service with no visible window), and on Android 14+ a
 * background `PendingIntent.send()` aborts silently without throwing.
 * This requester therefore checks process foreground visibility first:
 * when the app is not foreground it posts a tappable notification whose
 * content intent opens the trampoline; when foreground it sends the
 * [PendingIntent] (with the API 34+ opt-ins) and falls back to the same
 * notification if `send()` fails.
 */
object FacePickerRequest {
    private const val TAG = "FacePickerRequest"
    private const val CHANNEL_ID = "face_picker"
    private const val NOTIFICATION_ID = 0x4650
    private const val REQUEST_CODE = 0x4650

    /** Ask for the picker for [component] (empty: plain picker) from a background callback. */
    fun request(
        context: Context,
        component: String,
        label: String,
    ) {
        val appContext = context.applicationContext
        val pending = pendingIntent(appContext, component)
        if (!isProcessForeground()) {
            notify(appContext, pending, label)
            return
        }
        val sent =
            try {
                pending.send(
                    appContext,
                    0,
                    null,
                    null,
                    null,
                    null,
                    senderOptions(),
                )
                true
            } catch (e: PendingIntent.CanceledException) {
                Log.status(TAG, "Face picker PendingIntent canceled; falling back to notification", e)
                false
            } catch (e: SecurityException) {
                Log.status(TAG, "Face picker PendingIntent send denied; falling back to notification", e)
                false
            }
        if (!sent) notify(appContext, pending, label)
    }

    private fun isProcessForeground(): Boolean =
        try {
            val info = ActivityManager.RunningAppProcessInfo()
            ActivityManager.getMyMemoryState(info)
            info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        } catch (e: SecurityException) {
            Log.debug(TAG, "Process foreground check denied; treating as background", e)
            false
        }

    private fun pendingIntent(
        context: Context,
        component: String,
    ): PendingIntent {
        val intent =
            Intent(context, FacePickerActivity::class.java)
                .putExtra(FacePickerActivity.EXTRA_COMPONENT, component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            creatorOptions(),
        )
    }

    /** Creator opt-in bundle for [PendingIntent.getActivity] (API 34+); null below. */
    private fun creatorOptions(): Bundle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return ActivityOptions
            .makeBasic()
            .setPendingIntentCreatorBackgroundActivityStartMode(backgroundActivityStartMode())
            .toBundle()
    }

    /** Sender opt-in bundle for [PendingIntent.send] (API 34+); null below. */
    private fun senderOptions(): Bundle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return ActivityOptions
            .makeBasic()
            .setPendingIntentBackgroundActivityStartMode(backgroundActivityStartMode())
            .toBundle()
    }

    private fun backgroundActivityStartMode(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
        } else {
            @Suppress("DEPRECATION")
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }

    private fun notify(
        context: Context,
        pending: PendingIntent,
        label: String,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        try {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.face_picker_channel),
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
            val text =
                if (label.isNotEmpty()) {
                    context.getString(R.string.face_picker_notification_text_named, label)
                } else {
                    context.getString(R.string.face_picker_notification_text)
                }
            val notification =
                NotificationCompat
                    .Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle(context.getString(R.string.face_picker_notification_title))
                    .setContentText(text)
                    .setContentIntent(pending)
                    .setAutoCancel(true)
                    .setCategory(NotificationCompat.CATEGORY_REMINDER)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .build()
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.status(TAG, "Face picker notification denied", e)
        }
    }
}
