package com.vayunmathur.clock.ui.components

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.vayunmathur.clock.MainActivity
import com.vayunmathur.clock.R
import com.vayunmathur.clock.data.Timer
import com.vayunmathur.clock.platform.TimerReceiver
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.LiveUpdateSupport
import kotlin.time.Clock
import com.vayunmathur.library.ui.R as UiR

private const val LIVE_UPDATE_REFRESH_MS = 60_000L
private const val FULL_PROGRESS_PERCENT = 100

fun sendTimerNotification(
    context: Context,
    timer: Timer,
    isStarting: Boolean,
) {
    val nm = context.getSystemService(NotificationManager::class.java) ?: return
    val am = context.getSystemService(AlarmManager::class.java) ?: return
    val notificationId = timer.id.hashCode()

    val alarmIntent =
        Intent(context, TimerReceiver::class.java).apply {
            putExtra("timer_id", timer.id)
            putExtra("timer_name", timer.name)
        }

    if (!isStarting) {
        nm.cancel(notificationId)
        cancelLiveUpdateRefresh(context, am, notificationId)
        val existingAlarm =
            PendingIntent.getBroadcast(
                context,
                notificationId,
                alarmIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
        existingAlarm?.let {
            am.cancel(it)
            it.cancel()
        }
        return
    }

    com.vayunmathur.clock.platform
        .createNotificationChannels(context)
    val pendingAlarm =
        PendingIntent.getBroadcast(
            context,
            notificationId,
            alarmIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    val monoNowMs =
        com.vayunmathur.clock.platform.DualTimeBase
            .elapsedRealtimeMs()
    val remaining =
        com.vayunmathur.clock.platform
            .timerRemaining(timer, Clock.System.now(), monoNowMs)
    // Wall-clock end for the notification chronometer (it renders a wall time).
    val endTimestamp = System.currentTimeMillis() + remaining.inWholeMilliseconds
    // Countdown expiry is a duration, not a wall appointment: arm it on the
    // monotonic base when that anchor is usable so a wall jump cannot fire
    // it early/late. Unusable (legacy row / reboot) -> wall RTC trigger.
    val monoTriggerMs =
        if (timer.isRunning) {
            com.vayunmathur.clock.platform.DualTimeBase.timerTriggerElapsedMs(
                monoNowMs.takeIf {
                    com.vayunmathur.clock.platform.DualTimeBase.isMonotonicUsable(
                        timer.remainingStartElapsedRealtime,
                        it,
                    )
                },
                remaining.inWholeMilliseconds,
            )
        } else {
            null
        }

    val pauseIntent =
        PendingIntent.getBroadcast(
            context,
            notificationId + 1,
            Intent(context, com.vayunmathur.clock.platform.TimerActionReceiver::class.java).apply {
                action =
                    com.vayunmathur.clock.platform.TimerActionReceiver.ACTION_PAUSE
                ; putExtra("timer_id", timer.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    val resumeIntent =
        PendingIntent.getBroadcast(
            context,
            notificationId + 2,
            Intent(context, com.vayunmathur.clock.platform.TimerActionReceiver::class.java).apply {
                action =
                    com.vayunmathur.clock.platform.TimerActionReceiver.ACTION_RESUME
                ; putExtra("timer_id", timer.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    val cancelIntent =
        PendingIntent.getBroadcast(
            context,
            notificationId + 3,
            Intent(context, com.vayunmathur.clock.platform.TimerActionReceiver::class.java).apply {
                action =
                    com.vayunmathur.clock.platform.TimerActionReceiver.ACTION_CANCEL
                ; putExtra("timer_id", timer.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    val resetIntent =
        PendingIntent.getBroadcast(
            context,
            notificationId + 4,
            Intent(context, com.vayunmathur.clock.platform.TimerActionReceiver::class.java).apply {
                action =
                    com.vayunmathur.clock.platform.TimerActionReceiver.ACTION_RESET
                ; putExtra("timer_id", timer.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    val contentIntent =
        PendingIntent.getActivity(
            context,
            notificationId + 5,
            Intent(context, MainActivity::class.java).apply {
                flags =
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    val builder =
        NotificationCompat
            .Builder(context, "active_timers_channel")
            .setSmallIcon(R.drawable.outline_timer_24)
            .setContentTitle(timer.name.ifBlank { context.getString(R.string.label_timer) })
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setWhen(endTimestamp)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(contentIntent)
            .setOnlyAlertOnce(true)
            // Promotion requires a colorized notification with a content title.
            .setColorized(true)

    if (LiveUpdateSupport.isStyleSupported()) {
        // Live Update (API 36): elapsed fraction of the countdown. The
        // chronometer above keeps the chip counting down between reposts;
        // a once-a-minute refresh (scheduled below) keeps this bar honest.
        // A paused timer keeps its style but is never promoted.
        val totalMs = timer.totalLength.inWholeMilliseconds
        val elapsedMs = (totalMs - remaining.inWholeMilliseconds).coerceAtLeast(0L)
        val percent = if (totalMs > 0) {
            (elapsedMs * FULL_PROGRESS_PERCENT / totalMs).toInt().coerceIn(0, FULL_PROGRESS_PERCENT)
        } else {
            0
        }
        builder.setStyle(
            NotificationCompat.ProgressStyle()
                .setProgressSegments(listOf(NotificationCompat.ProgressStyle.Segment(FULL_PROGRESS_PERCENT)))
                .setProgress(percent)
        )
        if (timer.isRunning && LiveUpdateSupport.canPostPromoted(context)) {
            builder.setRequestPromotedOngoing(true)
        }
    }

    if (timer.isRunning) {
        builder.addAction(R.drawable.ic_pause_24, context.getString(R.string.action_pause), pauseIntent)
    } else {
        builder.addAction(R.drawable.ic_play_24, context.getString(R.string.action_resume), resumeIntent)
    }
    builder.addAction(R.drawable.ic_cancel_24, context.getString(UiR.string.cancel), cancelIntent)
    builder.addAction(R.drawable.ic_reset_24, context.getString(UiR.string.reset), resetIntent)

    nm.notify(notificationId, builder.build())
    if (!timer.isRunning) {
        cancelLiveUpdateRefresh(context, am, notificationId)
        am.cancel(pendingAlarm)
        pendingAlarm.cancel()
        return
    }
    // Keep the Live Update bar moving: repost once a minute while running.
    // Inexact is fine (the expiry alarm above stays exact); no-op pre-36,
    // where the chronometer alone already tells the truth.
    if (LiveUpdateSupport.isStyleSupported() && remaining.inWholeMilliseconds > LIVE_UPDATE_REFRESH_MS) {
        val refreshIntent = PendingIntent.getBroadcast(
            context,
            notificationId + 6,
            Intent(context, com.vayunmathur.clock.platform.TimerActionReceiver::class.java).apply {
                action = com.vayunmathur.clock.platform.TimerActionReceiver.ACTION_REFRESH
                putExtra("timer_id", timer.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        am.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            System.currentTimeMillis() + LIVE_UPDATE_REFRESH_MS,
            refreshIntent,
        )
    } else {
        cancelLiveUpdateRefresh(context, am, notificationId)
    }
    try {
        if (monoTriggerMs != null) {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, monoTriggerMs, pendingAlarm)
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endTimestamp, pendingAlarm)
        }
    } catch (e: SecurityException) {
        // Exact-alarm special access revoked after the first-launch gate:
        // callers include Compose click handlers and the assistant-intent
        // path, where this throw crashed the app. An inexact while-idle
        // alarm still finishes the timer, just without exact timing.
        Log.error("TimerNotification", "Timer ${timer.id}: exact alarm denied; falling back to inexact", e)
        if (monoTriggerMs != null) {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, monoTriggerMs, pendingAlarm)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endTimestamp, pendingAlarm)
        }
    }
}

/** Cancels the once-a-minute Live Update refresh for [notificationId], if one was scheduled. */
private fun cancelLiveUpdateRefresh(context: Context, am: AlarmManager, notificationId: Int) {
    val refresh = PendingIntent.getBroadcast(
        context,
        notificationId + 6,
        Intent(context, com.vayunmathur.clock.platform.TimerActionReceiver::class.java).apply {
            action = com.vayunmathur.clock.platform.TimerActionReceiver.ACTION_REFRESH
        },
        PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
    )
    refresh?.let {
        am.cancel(it)
        it.cancel()
    }
}
