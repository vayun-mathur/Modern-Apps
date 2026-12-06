package com.vayunmathur.watch.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.vayunmathur.library.wearlink.WearLinkRole
import com.vayunmathur.library.wearlink.conduit.ConduitHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Foreground host for the one WearLink conduit on this device.
 *
 * Exported but bound only under the signature permission
 * com.vayunmathur.watch.permissions.CONDUIT (declared in this app's
 * manifest; the peer Watch app declares the same permission so the
 * platform signature check is symmetric). Started on boot by
 * BootReceiver and on first bind; the foreground notification keeps
 * the RFCOMM link alive while any client is bound.
 */
class ConduitService : Service() {
    private lateinit var host: ConduitHost
    private var foregroundStarted = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var syncScheduler: ConduitSyncScheduler

    override fun onCreate() {
        super.onCreate()
        host = ConduitHost(applicationContext, WearLinkRole.PHONE)
        // The media bridge is a conduit client of this host (appId
        // mediacontrols). Start it with the host, not only from the
        // transient MainActivity or the notification listener: after
        // install, reboot or process death the host runs (boot, other
        // apps binding, the watch link) while neither of those has run,
        // and an unregistered bridge can neither publish its snapshot
        // (the host drops sends from unregistered clients) nor receive
        // watch ops. The watch half starts its bridge the same way.
        MediaSessionBridge.start(applicationContext)
        WatchFacesBridge.start(applicationContext)
        syncScheduler = ConduitSyncScheduler(applicationContext, scope)
        createChannel()
        // Start the loops on creation, not only on a start command: a
        // service created by a client bind must run its dial loop even if
        // the foreground start-command delivery is delayed or denied.
        host.start()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        startForegroundNow()
        if (!foregroundStarted) return START_NOT_STICKY
        host.start()
        syncScheduler.start()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder {
        ContextCompat.startForegroundService(
            this,
            Intent(this, ConduitService::class.java),
        )
        return host.messenger.binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        host.clearClients()
        return false
    }

    override fun onDestroy() {
        host.stop()
        super.onDestroy()
    }

    private fun startForegroundNow() {
        if (foregroundStarted) return
        val notification = buildNotification()
        try {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
            foregroundStarted = true
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun buildNotification(): Notification =
        NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setContentTitle("Watch link")
            .setContentText("Phone and watch messaging is running")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .build()

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Watch link", NotificationManager.IMPORTANCE_LOW),
        )
    }

    companion object {
        private const val CHANNEL_ID = "watch_conduit"
        private const val NOTIFICATION_ID = 0x5743

        /** Start the conduit foreground service (boot / first use). */
        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context.applicationContext,
                Intent(context.applicationContext, ConduitService::class.java),
            )
        }
    }
}
