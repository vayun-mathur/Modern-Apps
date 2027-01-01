package com.vayunmathur.fooddelivery.notifications

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import com.vayunmathur.fooddelivery.data.FoodOrderRecord
import com.vayunmathur.fooddelivery.data.OrderStore
import com.vayunmathur.fooddelivery.network.FoodBackendException
import com.vayunmathur.fooddelivery.network.FoodError
import com.vayunmathur.fooddelivery.network.foodBackend
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Foreground service that polls `GET /food/v1/orders/{sessionId}/status` while an order is active,
 * persists updates to [OrderStore], and keeps the [OrderLiveUpdate] notification current until the
 * order reaches a terminal state or is removed.
 */
class OrderTrackingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private var trackedSessionId: String? = null

    @Volatile
    private var lastNotification: Notification? = null

    override fun onCreate() {
        super.onCreate()
        AppInit.start(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val sessionId = intent?.getStringExtra(EXTRA_SESSION_ID)?.trim().orEmpty()
        if (sessionId.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val placeholder = FoodOrderRecord(sessionId = sessionId)
        val initialNotification =
            if (sessionId == trackedSessionId) {
                lastNotification ?: OrderLiveUpdate.build(this, placeholder)
            } else {
                OrderLiveUpdate.build(this, placeholder)
            }
        if (!tryStartForeground(initialNotification)) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (sessionId == trackedSessionId && pollJob?.isActive == true) {
            return START_REDELIVER_INTENT
        }
        trackedSessionId = sessionId
        lastNotification = initialNotification
        pollJob?.cancel()
        pollJob = scope.launch { pollLoop(sessionId) }
        return START_REDELIVER_INTENT
    }

    private fun tryStartForeground(notification: Notification): Boolean =
        try {
            startForegroundCompat(notification)
            true
        } catch (e: SecurityException) {
            Log.error(TAG, "startForeground failed", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.error(TAG, "startForeground failed", e)
            false
        } catch (e: IllegalStateException) {
            Log.error(TAG, "startForeground not allowed", e)
            false
        }

    private suspend fun pollLoop(sessionId: String) {
        AppInit.awaitReady()
        while (true) {
            val result = foodBackend().getOrderStatus(sessionId)
            val status = result.getOrNull()
            if (status == null) {
                val error = (result.exceptionOrNull() as? FoodBackendException)?.error
                if (error is FoodError.Http && error.status == HTTP_NOT_FOUND) {
                    Log.dev(TAG, "order session $sessionId not found; stopping")
                    finish()
                    return
                }
                delay(pollIntervalMs)
                continue
            }

            val updated =
                OrderStore.applyStatus(this, sessionId, status)
                    ?: FoodOrderRecord(
                        sessionId = sessionId,
                        orderId = status.orderId,
                        label = status.label,
                        establishmentName = status.establishmentName,
                        fulfillmentMode = status.fulfillmentMode,
                        status = status.status,
                        eta = status.eta,
                        totalCents = status.totalCents,
                        items = status.items,
                        trackingUrl = status.trackingUrl,
                    )

            Log.dev(TAG, "session=$sessionId stage=${updated.stage} eta=${updated.eta}")
            val notification = OrderLiveUpdate.build(this, updated)
            lastNotification = notification
            notify(notification)

            if (updated.isTerminal) {
                Log.dev(TAG, "session=$sessionId terminal; stopping")
                delay(terminalLingerMs)
                finish()
                return
            }
            delay(pollIntervalMs)
        }
    }

    private fun notify(notification: Notification) {
        try {
            NotificationManagerCompat.from(this).notify(OrderLiveUpdate.NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.status(TAG, "notify skipped (no permission)", e)
        }
    }

    private fun finish() {
        OrderLiveUpdate.cancel(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                OrderLiveUpdate.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(OrderLiveUpdate.NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Polling timings, intent extras, and start/stop helpers for order tracking. */
    companion object {
        private const val TAG = "OrderTrackingService"
        private const val HTTP_NOT_FOUND = 404
        private const val DEFAULT_POLL_MS = 15_000L
        private const val DEFAULT_TERMINAL_LINGER_MS = 5_000L
        const val EXTRA_SESSION_ID = "session_id"

        internal var pollIntervalMs: Long = DEFAULT_POLL_MS
        internal var terminalLingerMs: Long = DEFAULT_TERMINAL_LINGER_MS

        fun start(
            context: Context,
            sessionId: String?,
        ) {
            val clean = sessionId?.trim().orEmpty()
            if (clean.isEmpty()) return
            val intent =
                Intent(context, OrderTrackingService::class.java)
                    .putExtra(EXTRA_SESSION_ID, clean)
            try {
                context.startForegroundService(intent)
            } catch (e: IllegalStateException) {
                Log.status(TAG, "startForegroundService not allowed", e)
            } catch (e: SecurityException) {
                Log.status(TAG, "startForegroundService denied", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OrderTrackingService::class.java))
        }
    }
}
