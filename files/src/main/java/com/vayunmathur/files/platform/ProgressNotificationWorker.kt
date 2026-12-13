package com.vayunmathur.files.platform

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.vayunmathur.files.MainActivity
import com.vayunmathur.files.R
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.LiveUpdateSupport

private const val TAG_PROGRESS_WORKER = "ProgressWorker"

/**
 * Shared foreground-notification plumbing for the zip/unzip workers. Progress updates are
 * throttled so the notification is only re-posted when the integer percentage changes.
 */
abstract class ProgressNotificationWorker(
    context: Context,
    params: WorkerParameters,
    private val channelId: String,
    notificationIdBase: Int,
    @StringRes private val channelNameRes: Int,
    @StringRes private val contentTitleRes: Int,
) : CoroutineWorker(context, params) {
    private companion object {
        const val FULL_PROGRESS = 100
        const val ID_HASH_MASK = 0x0FFFFFFF
        const val ID_PREFIX_SHIFT = 28
    }

    /** Per-work-request notification ID so concurrent workers do not cancel each other's notifications. */
    private val notificationId: Int =
        ((params.id.hashCode() and ID_HASH_MASK) or ((notificationIdBase and 0x7) shl ID_PREFIX_SHIFT))
            .let { if (it == 0) notificationIdBase else it }

    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private var lastProgress = -1

    protected fun createNotificationChannel() {
        notificationManager.createNotificationChannel(
            NotificationChannel(
                channelId,
                applicationContext.getString(channelNameRes),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    private fun buildNotification(progress: Int): android.app.Notification {
        // Tap opens the app: the ongoing foreground notification was a dead tap before.
        val contentIntent =
            PendingIntent.getActivity(
                applicationContext,
                notificationId,
                Intent(applicationContext, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val clamped = progress.coerceIn(0, FULL_PROGRESS)
        val builder = NotificationCompat
            .Builder(applicationContext, channelId)
            .setContentTitle(applicationContext.getString(contentTitleRes))
            .setContentIntent(contentIntent)
            .setSmallIcon(R.drawable.folder_24px)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            // Promotion requires a colorized notification with a content title.
            .setColorized(true)
        if (LiveUpdateSupport.isStyleSupported()) {
            // Live Update (API 36): determinate archive/transcode progress.
            builder.setStyle(
                NotificationCompat.ProgressStyle()
                    .setProgressSegments(listOf(NotificationCompat.ProgressStyle.Segment(FULL_PROGRESS)))
                    .setProgress(clamped)
            )
            builder.setShortCriticalText("$clamped%")
            if (LiveUpdateSupport.canPostPromoted(applicationContext)) {
                builder.setRequestPromotedOngoing(true)
            }
        } else {
            builder.setProgress(FULL_PROGRESS, clamped, false)
        }
        return builder.build()
    }

    protected fun createForegroundInfo(progress: Int) =
        ForegroundInfo(
            notificationId,
            buildNotification(progress),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )

    /**
     * Promotes the worker to a foreground service when permitted. On Android 12+ a worker
     * started or retried from the background can raise [IllegalStateException]
     * (`ForegroundServiceStartNotAllowedException`) or [SecurityException]; keep running
     * instead of failing the user's archive job.
     */
    protected suspend fun tryStartForeground(progress: Int) {
        try {
            setForeground(createForegroundInfo(progress))
        } catch (e: IllegalStateException) {
            Log.status(TAG_PROGRESS_WORKER, "Foreground promotion rejected by OS", e)
        } catch (e: SecurityException) {
            Log.status(TAG_PROGRESS_WORKER, "Foreground promotion missing permission", e)
        }
    }

    protected fun updateProgress(
        current: Long,
        total: Long,
    ) {
        if (total <= 0) return
        val progress =
            ((current.coerceAtLeast(0L).toDouble() / total.toDouble()) * FULL_PROGRESS)
                .toInt()
                .coerceIn(0, FULL_PROGRESS)
        if (progress != lastProgress) {
            lastProgress = progress
            try {
                notificationManager.notify(notificationId, buildNotification(progress))
            } catch (e: IllegalArgumentException) {
                Log.debug(TAG_PROGRESS_WORKER, "Could not post progress notification", e)
            } catch (e: SecurityException) {
                Log.debug(TAG_PROGRESS_WORKER, "Progress notification denied", e)
            }
        }
    }

    protected fun cancelNotification() {
        try {
            notificationManager.cancel(notificationId)
        } catch (e: IllegalArgumentException) {
            Log.debug(TAG_PROGRESS_WORKER, "Could not cancel progress notification", e)
        } catch (e: SecurityException) {
            Log.debug(TAG_PROGRESS_WORKER, "Notification cancel denied", e)
        }
    }
}
