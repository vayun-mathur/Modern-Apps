package com.vayunmathur.emergency.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.BadParcelableException
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.telecom.TelecomManager
import androidx.core.app.ServiceCompat
import androidx.core.content.getSystemService
import com.vayunmathur.emergency.intents.EmergencyIntents
import com.vayunmathur.emergency.notifications.SosActionReceiver
import com.vayunmathur.emergency.notifications.SosNotifications
import com.vayunmathur.emergency.platform.EmergencyNumberLookup
import com.vayunmathur.emergency.platform.GestureProvider
import com.vayunmathur.emergency.platform.SosSound
import com.vayunmathur.emergency.ui.SosActivity
import com.vayunmathur.library.log.Log

private const val TAG = "EmergencySosService"

/**
 * Counts down to the emergency call in the background.
 *
 * Started when the SOS screen is dismissed mid-countdown, posts the ongoing countdown
 * notification, schedules the exact alarm that fires `MAKE_EMERGENCY_CALL`, and plays the
 * vibration waveform + warning sound.
 */
class SosCountdownService : Service() {
    private var vibrator: Vibrator? = null
    private var sound: SosSound? = null

    override fun onCreate() {
        super.onCreate()
        vibrator = getSystemService()
        sound = SosSound(this)
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val rawRemaining = readRemainingExtra(intent)
        val remainingMs = EmergencyIntents.clampSosRemainingMillis(rawRemaining)
        if (remainingMs <= 0L) {
            Log.status(TAG, "invalid remaining countdown time; nothing to do")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            Log.status(TAG, "no telephony on this device; nothing to do")
            stopSelf()
            return START_NOT_STICKY
        }
        // Touching TelecomManager here fails fast when the telecom stack is missing.
        if (getSystemService<TelecomManager>() == null) {
            Log.status(TAG, "no TelecomManager; nothing to do")
            stopSelf()
            return START_NOT_STICKY
        }

        val number =
            EmergencyNumberLookup(this)
                .policeNumber(GestureProvider.numberOverrideStatic(this))
        val targetWallClock = System.currentTimeMillis() + remainingMs
        val contentIntent =
            PendingIntent.getActivity(
                this,
                0,
                SosActivity.intentForDeadline(this, targetWallClock),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification = SosNotifications.countdown(this, number, targetWallClock, contentIntent)
        SosNotifications.notify(this, notification)
        enterForeground(notification)
        scheduleCall(remainingMs)
        vibrateCountdown()
        if (GestureProvider.isSoundEnabledStatic(this)) sound?.play()

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        sound?.stop()
        try {
            vibrator?.cancel()
        } catch (e: SecurityException) {
            Log.debug(TAG, "could not cancel SOS vibration", e)
        } catch (e: IllegalStateException) {
            Log.debug(TAG, "could not cancel SOS vibration", e)
        }
        SosNotifications.cancel(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun readRemainingExtra(intent: Intent?): Long =
        try {
            intent?.getLongExtra(EXTRA_REMAINING_MS, -1L) ?: -1L
        } catch (e: BadParcelableException) {
            Log.status(TAG, "malformed remaining countdown extra", e)
            -1L
        } catch (e: ClassCastException) {
            Log.status(TAG, "wrong remaining countdown extra type", e)
            -1L
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "unreadable remaining countdown extra", e)
            -1L
        }

    private fun enterForeground(notification: android.app.Notification) {
        try {
            ServiceCompat.startForeground(
                this,
                SosNotifications.NOTIFICATION_ID,
                notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                } else {
                    0
                },
            )
        } catch (e: SecurityException) {
            Log.error(TAG, "could not enter foreground for SOS countdown", e)
        } catch (e: IllegalStateException) {
            Log.error(TAG, "could not enter foreground for SOS countdown", e)
        }
    }

    private fun vibrateCountdown() {
        try {
            vibrator?.vibrate(VIBRATION_EFFECT)
        } catch (e: SecurityException) {
            Log.status(TAG, "could not vibrate during SOS countdown", e)
        } catch (e: IllegalStateException) {
            Log.status(TAG, "could not vibrate during SOS countdown", e)
        }
    }

    private fun scheduleCall(remainingMs: Long) {
        val alarms = getSystemService<AlarmManager>() ?: return
        val at = SystemClock.elapsedRealtime() + remainingMs
        val pending = SosActionReceiver.makeCallPendingIntent(this)
        val exact =
            try {
                alarms.canScheduleExactAlarms()
            } catch (e: SecurityException) {
                Log.status(TAG, "unable to query exact-alarm capability", e)
                false
            } catch (e: IllegalStateException) {
                Log.status(TAG, "unable to query exact-alarm capability", e)
                false
            }
        if (exact) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
                return
            } catch (e: SecurityException) {
                Log.status(TAG, "exact SOS alarm refused; using inexact", e)
            } catch (e: IllegalStateException) {
                Log.status(TAG, "exact SOS alarm failed; using inexact", e)
            }
        } else {
            Log.status(TAG, "no exact-alarm permission; SOS call will be approximate")
        }
        try {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
        } catch (e: SecurityException) {
            Log.error(TAG, "could not schedule the SOS call alarm", e)
        } catch (e: IllegalStateException) {
            Log.error(TAG, "could not schedule the SOS call alarm", e)
        }
    }

    /** Intent extras, vibration pattern and start/stop helpers for [SosCountdownService]. */
    companion object {
        private const val EXTRA_REMAINING_MS = "service.extra.remaining_time_ms"

        /** Alarm + vibration pattern from GrapheneOS's service (timings/amplitudes verbatim). */
        private val VIBRATION_EFFECT: VibrationEffect =
            VibrationEffect.createWaveform(
                longArrayOf(200, 20, 20, 20, 20, 100, 20, 600),
                intArrayOf(0, 39, 82, 139, 213, 0, 127, 0),
                -1,
            )

        /** Starts the background countdown with [remainingMs] left on the clock. */
        fun start(
            context: Context,
            remainingMs: Long,
        ) {
            val bounded = EmergencyIntents.clampSosRemainingMillis(remainingMs)
            if (bounded <= 0L) return
            val intent =
                Intent(context, SosCountdownService::class.java)
                    .putExtra(EXTRA_REMAINING_MS, bounded)
            try {
                context.startForegroundService(intent)
            } catch (e: SecurityException) {
                Log.error(TAG, "could not start the SOS countdown service", e)
            } catch (e: IllegalStateException) {
                Log.error(TAG, "could not start the SOS countdown service", e)
            }
        }

        /** Cancels the scheduled call and stops the service. */
        fun stop(context: Context) {
            val app = context.applicationContext
            try {
                app
                    .getSystemService<AlarmManager>()
                    ?.cancel(SosActionReceiver.makeCallPendingIntent(app))
            } catch (e: SecurityException) {
                Log.status(TAG, "could not cancel SOS countdown alarm", e)
            } catch (e: IllegalStateException) {
                Log.status(TAG, "could not cancel SOS countdown alarm", e)
            }
            try {
                app.stopService(Intent(app, SosCountdownService::class.java))
            } catch (e: SecurityException) {
                Log.status(TAG, "could not stop SOS countdown service", e)
            } catch (e: IllegalStateException) {
                Log.status(TAG, "could not stop SOS countdown service", e)
            }
        }
    }
}
