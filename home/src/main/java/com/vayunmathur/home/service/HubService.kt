package com.vayunmathur.home.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.vayunmathur.home.MainActivity
import com.vayunmathur.home.R
import com.vayunmathur.home.platform.HubController
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.ensureNotificationChannel

private const val TAG = "HubService"
private const val CHANNEL_ID = "home_hub"
private const val NOTIF_ID = 6101

/**
 * Keeps the TV hub alive while the Home UI is not in front.
 *
 * Started when the app opens on a TV (MainActivity): advertises the hub on
 * the LAN and serves phones whether or not the hub screen is showing, the
 * same lifetime contract as the cast receiver. `connectedDevice` is the
 * honest foreground type: the service holds LAN sessions to other devices.
 * START_STICKY: a restarted hub just re-advertises and re-serves.
 */
class HubService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel(
            CHANNEL_ID,
            getString(R.string.hub_channel_name),
            importance = NotificationManager.IMPORTANCE_LOW,
            description = getString(R.string.hub_channel_desc),
        )
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        enterForeground()
        if (intent?.action == ACTION_STOP) {
            HubController.get(this).stop()
            stopSelf()
            return START_NOT_STICKY
        }
        HubController.get(this).start()
        return START_STICKY
    }

    override fun onDestroy() {
        HubController.get(this).stop()
        super.onDestroy()
    }

    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) {
        Log.status(TAG, "foreground service timed out (type $fgsType)")
        HubController.get(this).stop()
        stopSelf()
    }

    private fun enterForeground() {
        try {
            if (Build.VERSION.SDK_INT >= MIN_FGS_TYPE_SDK) {
                startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                @Suppress("DEPRECATION")
                startForeground(NOTIF_ID, buildNotification())
            }
        } catch (e: SecurityException) {
            Log.status(TAG, "could not enter the foreground", e)
        } catch (e: IllegalStateException) {
            Log.status(TAG, "could not enter the foreground", e)
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "could not enter the foreground", e)
        }
    }

    private fun buildNotification(): Notification {
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_home_hub)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.hub_running))
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    /** Constants and factories for this type. */
    companion object {
        const val ACTION_STOP: String = "com.vayunmathur.home.action.STOP_HUB"

        /** API 34 is where startForeground takes a service type. */
        private const val MIN_FGS_TYPE_SDK: Int = 34

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, HubService::class.java))
            } catch (e: IllegalStateException) {
                Log.status(TAG, "hub service start refused", e)
            } catch (e: SecurityException) {
                Log.status(TAG, "hub service start refused", e)
            }
        }
    }
}
