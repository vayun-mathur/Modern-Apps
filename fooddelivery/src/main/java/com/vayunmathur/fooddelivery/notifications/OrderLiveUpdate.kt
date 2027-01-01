package com.vayunmathur.fooddelivery.notifications

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.vayunmathur.fooddelivery.MainActivity
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.FoodOrderRecord
import com.vayunmathur.fooddelivery.data.OrderStage
import com.vayunmathur.fooddelivery.data.parseIsoMillis
import com.vayunmathur.library.util.LiveUpdateSupport
import com.vayunmathur.library.util.ensureNotificationChannel

/**
 * Builds the ongoing "Order updates" Live Update notification for a tracked UCP food order.
 *
 * Uses Android 16+ [NotificationCompat.ProgressStyle] with segmented milestones when supported
 * by the device, degrading to a standard determinate progress bar on earlier versions.
 */
object OrderLiveUpdate {
    const val CHANNEL_ID = "order_tracking"
    const val NOTIFICATION_ID = 4711
    const val EXTRA_TRACK_SESSION_ID = "com.vayunmathur.fooddelivery.EXTRA_TRACK_SESSION_ID"

    private const val MILLIS_PER_MINUTE = 60_000L

    private val DELIVERY_MILESTONES =
        listOf(
            OrderStage.CONFIRMED,
            OrderStage.PREPARING,
            OrderStage.READY,
            OrderStage.OUT_FOR_DELIVERY,
            OrderStage.ARRIVING,
            OrderStage.DELIVERED,
        )

    private val PICKUP_MILESTONES =
        listOf(
            OrderStage.CONFIRMED,
            OrderStage.PREPARING,
            OrderStage.READY,
            OrderStage.PICKED_UP,
        )

    fun ensureChannel(context: Context) {
        context.ensureNotificationChannel(
            id = CHANNEL_ID,
            name = context.getString(R.string.order_tracking_channel),
            importance = NotificationManager.IMPORTANCE_LOW,
            description = context.getString(R.string.order_tracking_channel_desc),
        )
    }

    fun build(
        context: Context,
        order: FoodOrderRecord,
    ): Notification {
        ensureChannel(context)

        val milestones = if (order.isDelivery) DELIVERY_MILESTONES else PICKUP_MILESTONES
        val index = milestoneIndex(order, milestones)
        val title = order.displayTitle.ifBlank { context.getString(R.string.tracking) }

        val builder =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(statusText(context, order))
                .setContentIntent(contentIntent(context, order.sessionId))
                .setOngoing(!order.isTerminal)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setColorized(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        if (LiveUpdateSupport.isStyleSupported()) {
            val progressStyle =
                NotificationCompat
                    .ProgressStyle()
                    .setProgressSegments(
                        List(milestones.size - 1) { NotificationCompat.ProgressStyle.Segment(1) },
                    ).setProgressPoints(
                        milestones.indices.map { NotificationCompat.ProgressStyle.Point(it) },
                    ).setProgress(index)
            builder.setStyle(progressStyle)
            builder.setShortCriticalText(order.stage.label)
            if (LiveUpdateSupport.canPostPromoted(context)) {
                builder.setRequestPromotedOngoing(true)
            }
        } else {
            val max = (milestones.size - 1).coerceAtLeast(1)
            builder.setProgress(max, index, false)
        }

        return builder.build()
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    private fun contentIntent(
        context: Context,
        sessionId: String,
    ): PendingIntent {
        val intent =
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_TRACK_SESSION_ID, sessionId)
            }
        return PendingIntent.getActivity(
            context,
            sessionId.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun statusText(
        context: Context,
        order: FoodOrderRecord,
    ): String {
        val status = order.stage.label
        val rawEta = order.eta?.trim().orEmpty()
        if (!order.isTerminal && rawEta.isNotEmpty()) {
            val isoMs = parseIsoMillis(rawEta)
            if (isoMs != null) {
                val minutes = ((isoMs - System.currentTimeMillis()) / MILLIS_PER_MINUTE).toInt()
                if (minutes > 0) return context.getString(R.string.notif_status_eta, status, minutes)
            } else {
                return context.getString(R.string.notif_status_eta_text, status, rawEta)
            }
        }
        return status
    }

    private fun milestoneIndex(
        order: FoodOrderRecord,
        milestones: List<OrderStage>,
    ): Int {
        val mapped =
            when (order.stage) {
                OrderStage.CHECKOUT_PENDING -> OrderStage.CONFIRMED
                OrderStage.CANCELLED -> milestones.last()
                OrderStage.PICKED_UP -> if (order.isDelivery) OrderStage.OUT_FOR_DELIVERY else OrderStage.PICKED_UP
                else -> order.stage
            }
        return milestones.indexOf(mapped).coerceAtLeast(0)
    }
}
