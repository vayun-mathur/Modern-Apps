package com.vayunmathur.musichoarder.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.vayunmathur.musichoarder.MainActivity
import com.vayunmathur.musichoarder.R
import com.vayunmathur.musichoarder.platform.BulkDownloader
import com.vayunmathur.musichoarder.platform.HoardProgressSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service (`FOREGROUND_SERVICE_TYPE_DATA_SYNC`) keeping bulk music downloads alive
 * with the screen off while displaying live `Downloading N / M tracks…` progress notifications.
 */
class HoardService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val downloader = BulkDownloader.get(applicationContext)
        when (intent?.action) {
            ACTION_PAUSE -> {
                downloader.pauseAll()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val notification = buildNotification(downloader.progress.value)
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
                downloader.startOrResume()
                observeProgress(downloader)
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observeProgress(downloader: BulkDownloader) {
        observerJob?.cancel()
        observerJob =
            serviceScope.launch {
                var sawRunning = false
                downloader.progress.collectLatest { snap ->
                    if (snap.isRunning) {
                        sawRunning = true
                        notifyManager(buildNotification(snap))
                    } else if (sawRunning) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
    }

    private fun buildNotification(snapshot: HoardProgressSnapshot): Notification {
        val launchIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val pauseIntent =
            PendingIntent.getService(
                this,
                1,
                Intent(this, HoardService::class.java).setAction(ACTION_PAUSE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val total = snapshot.totalCount.coerceAtLeast(1)
        val done = snapshot.completedCount.coerceIn(0, total)
        val title = getString(R.string.notification_downloading_title, done, total)
        val text = snapshot.currentTitle.ifBlank { getString(R.string.notification_preparing) }
        return NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(total, done, snapshot.totalCount == 0)
            .setContentIntent(launchIntent)
            .addAction(0, getString(R.string.pause_all), pauseIntent)
            .build()
    }

    private fun notifyManager(notification: Notification) {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, notification)
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notification_channel_desc)
            }
        nm.createNotificationChannel(channel)
    }

    /** Launch helpers for starting or pausing [HoardService]. */
    companion object {
        private const val CHANNEL_ID = "hoard_downloads"
        private const val NOTIFICATION_ID = 6641
        private const val ACTION_START = "com.vayunmathur.musichoarder.action.START"
        private const val ACTION_PAUSE = "com.vayunmathur.musichoarder.action.PAUSE"

        fun start(context: Context) {
            val intent = Intent(context.applicationContext, HoardService::class.java).setAction(ACTION_START)
            runCatching { ContextCompat.startForegroundService(context.applicationContext, intent) }
                .onFailure { BulkDownloader.get(context).startOrResume() }
        }

        fun pause(context: Context) {
            BulkDownloader.get(context).pauseAll()
        }
    }
}
