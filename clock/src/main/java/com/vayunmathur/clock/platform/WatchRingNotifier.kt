package com.vayunmathur.clock.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import com.vayunmathur.clock.R
import com.vayunmathur.clock.service.WearRingService
import com.vayunmathur.clock.ui.WearRingActivity
import com.vayunmathur.library.log.Log

/** What is ringing on the watch. */
enum class RingKind { ALARM, TIMER }

/**
 * Posts the ringing surface for a fired watch alarm/timer:
 * 1. Posts a high-priority `FLAG_INSISTENT` full-screen notification on a
 *    `USAGE_ALARM` channel as a system-side backstop (survives BAL blocking and
 *    FGS denial).
 * 2. Starts [WearRingService] (foreground service) to play alarm audio and
 *    vibration reliably even when backgrounded on Wear OS 4+; falls back cleanly
 *    to the insistent notification if FGS start is denied.
 * 3. Attempts a direct [WearRingActivity] launch for when the watch is already
 *    interactive.
 */
object WatchRingNotifier {
    private const val TAG = "WatchRingNotifier"
    private const val LEGACY_CHANNEL_ID = "wear_clock_ringing"
    const val CHANNEL_ID = "wear_clock_ringing_v2"
    const val CHANNEL_NO_VIBRATE_ID = "wear_clock_ringing_no_vibrate_v2"
    const val SERVICE_CHANNEL_ID = "wear_clock_ring_service"
    const val RING_NOTIFICATION_ID = 200_002
    private const val DISMISS_REQUEST_CODE = 200_004
    const val RING_TIMEOUT_MS = 10 * 60 * 1000L

    const val EXTRA_KIND = "ring_kind"
    const val EXTRA_ID = "ring_id"
    const val EXTRA_LABEL = "ring_label"
    const val EXTRA_VIBRATE = "ring_vibrate"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.deleteNotificationChannel(LEGACY_CHANNEL_ID) }

        val alarmSound =
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val alarmAttributes =
            AudioAttributes
                .Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Ringing", NotificationManager.IMPORTANCE_HIGH)
                    .apply {
                        description = "Watch alarms and timers"
                        setBypassDnd(true)
                        setSound(alarmSound, alarmAttributes)
                        enableVibration(true)
                        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    },
            )
        }
        if (manager.getNotificationChannel(CHANNEL_NO_VIBRATE_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_NO_VIBRATE_ID,
                    "Ringing (no vibration)",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Watch alarms without vibration"
                    setBypassDnd(true)
                    setSound(alarmSound, alarmAttributes)
                    enableVibration(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
            )
        }
        if (manager.getNotificationChannel(SERVICE_CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    SERVICE_CHANNEL_ID,
                    "Active ring service",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Active watch alarm"
                    setBypassDnd(true)
                    setSound(null, null)
                    enableVibration(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
            )
        }
    }

    fun show(
        context: Context,
        kind: RingKind,
        id: Long,
        label: String,
        vibrate: Boolean = true,
    ) {
        ensureChannel(context)
        val ringIntent = buildRingActivityIntent(context, kind, id, label)
        val notification = buildFallbackNotification(context, kind, label, vibrate, ringIntent)
        val manager = context.getSystemService(NotificationManager::class.java)
        runCatching { manager?.notify(RING_NOTIFICATION_ID, notification) }
            .onFailure { Log.status(TAG, "fallback notification failed ($kind/$id): ${it.message}") }
        startRingService(context, kind, id, label, vibrate)
        runCatching { context.startActivity(ringIntent) }
            .onFailure { Log.status(TAG, "direct WearRingActivity launch failed ($kind/$id): ${it.message}") }
    }

    private fun buildRingActivityIntent(
        context: Context,
        kind: RingKind,
        id: Long,
        label: String,
    ): Intent =
        Intent(context, WearRingActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_KIND, kind.name)
            putExtra(EXTRA_ID, id)
            putExtra(EXTRA_LABEL, label)
        }

    private fun buildFallbackNotification(
        context: Context,
        kind: RingKind,
        label: String,
        vibrate: Boolean,
        ringIntent: Intent,
    ): Notification {
        val fullScreen =
            PendingIntent.getActivity(
                context,
                RING_NOTIFICATION_ID,
                ringIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val dismissPending =
            PendingIntent.getService(
                context,
                DISMISS_REQUEST_CODE,
                WearRingService.stopIntent(context),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val channelId = if (vibrate) CHANNEL_ID else CHANNEL_NO_VIBRATE_ID
        val title =
            context.getString(
                if (kind == RingKind.ALARM) R.string.wear_ringing_alarm else R.string.wear_ringing_timer,
            )
        val fallbackLabel =
            context.getString(
                if (kind == RingKind.ALARM) R.string.label_alarm else R.string.label_timer,
            )
        return NotificationCompat
            .Builder(context, channelId)
            .setSmallIcon(R.drawable.baseline_access_alarm_24)
            .setContentTitle(title)
            .setContentText(label.ifBlank { fallbackLabel })
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(fullScreen, true)
            .setContentIntent(fullScreen)
            .setAutoCancel(true)
            .setTimeoutAfter(RING_TIMEOUT_MS)
            .addAction(0, context.getString(R.string.wear_dismiss), dismissPending)
            .build()
            .apply { flags = flags or Notification.FLAG_INSISTENT }
    }

    private fun startRingService(
        context: Context,
        kind: RingKind,
        id: Long,
        label: String,
        vibrate: Boolean,
    ) {
        val serviceIntent =
            Intent(context, WearRingService::class.java).apply {
                putExtra(EXTRA_KIND, kind.name)
                putExtra(EXTRA_ID, id)
                putExtra(EXTRA_LABEL, label)
                putExtra(EXTRA_VIBRATE, vibrate)
            }
        try {
            context.startForegroundService(serviceIntent)
        } catch (e: SecurityException) {
            Log.status(TAG, "WearRingService denied ($kind/$id), relying on insistent notification: ${e.message}")
        } catch (e: IllegalStateException) {
            Log.status(TAG, "WearRingService disallowed ($kind/$id), relying on insistent notification: ${e.message}")
        }
    }

    /** Cancel only the fallback insistent notification (used once [WearRingService] takes over). */
    fun cancelFallbackNotification(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        runCatching { manager?.cancel(RING_NOTIFICATION_ID) }
    }

    /** Dismiss both the fallback notification and any active [WearRingService]. */
    fun dismiss(
        context: Context,
        id: Long = -1L,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        runCatching { manager?.cancel(RING_NOTIFICATION_ID) }
        if (id >= 0L) {
            runCatching { manager?.cancel(id.toInt()) }
        }
        WearRingService.stop(context)
    }
}
