package com.vayunmathur.clock.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.vayunmathur.clock.R
import com.vayunmathur.clock.platform.RingKind
import com.vayunmathur.clock.platform.WatchRingNotifier
import com.vayunmathur.clock.ui.WearRingActivity
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lightweight watch foreground service that plays alarm/timer audio (`USAGE_ALARM`)
 * and vibration when an alert fires — ensuring watches ring reliably on Wear OS 4+
 * even when backgrounded or when [WearRingActivity] is blocked by BAL restrictions.
 *
 * Mirrors the phone's [AlarmSoundService] handover: [WatchRingNotifier] posts a
 * `FLAG_INSISTENT` notification first as a system-side backstop, and this service
 * cancels that fallback once audio/vibration is active. If the system denies FGS start,
 * the fallback notification keeps ringing on its own.
 */
class WearRingService : Service() {

    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var timeoutJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var destroyed = false

    override fun onCreate() {
        super.onCreate()
        WatchRingNotifier.ensureChannel(this)
        startForeground(
            NOTIFICATION_ID,
            ongoingNotification(RingKind.ALARM, -1L, ""),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP) {
            WatchRingNotifier.cancelFallbackNotification(this)
            stopSelf()
            return START_NOT_STICKY
        }

        val kind = runCatching {
            RingKind.valueOf(intent.getStringExtra(WatchRingNotifier.EXTRA_KIND).orEmpty())
        }.getOrDefault(RingKind.ALARM)
        val id = intent.getLongExtra(WatchRingNotifier.EXTRA_ID, -1L)
        if (id < 0L) {
            stopSelf()
            return START_NOT_STICKY
        }
        val label = intent.getStringExtra(WatchRingNotifier.EXTRA_LABEL).orEmpty()
        val vibrate = intent.getBooleanExtra(WatchRingNotifier.EXTRA_VIBRATE, true)

        stopRingLocked()
        activeKind = kind
        activeId = id

        // Refresh the ongoing foreground notification with the actual alert details + dismiss action.
        startForeground(
            NOTIFICATION_ID,
            ongoingNotification(kind, id, label),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )

        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            if (vibrate) {
                withContext(Dispatchers.Main) { startVibration() }
            }
            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            val fallbackUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val sounding = tryPlay(alarmUri) || tryPlay(fallbackUri)
            if (sounding || vibrate) {
                // Service owns the sound/vibration now; retire the insistent fallback so it does not double-ring.
                WatchRingNotifier.cancelFallbackNotification(this@WearRingService)
            } else {
                Log.status(TAG, "Watch ring $kind/$id: no ringtone played; keeping fallback notification")
            }
            delay(RING_TIMEOUT_MS)
            if (activeId == id && activeKind == kind) {
                Log.status(TAG, "Watch ring $kind/$id timed out; stopping")
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    private fun ongoingNotification(kind: RingKind, id: Long, label: String): Notification {
        val ringIntent = Intent(this, WearRingActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(WatchRingNotifier.EXTRA_KIND, kind.name)
            putExtra(WatchRingNotifier.EXTRA_ID, id)
            putExtra(WatchRingNotifier.EXTRA_LABEL, label)
        }
        val contentPending = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            ringIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val dismissPending = PendingIntent.getService(
            this,
            DISMISS_REQUEST_CODE,
            stopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = getString(
            if (kind == RingKind.ALARM) R.string.wear_ringing_alarm else R.string.wear_ringing_timer,
        )
        return NotificationCompat.Builder(this, WatchRingNotifier.SERVICE_CHANNEL_ID)
            .setSmallIcon(R.drawable.baseline_access_alarm_24)
            .setContentTitle(title)
            .setContentText(label.ifBlank { title })
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setContentIntent(contentPending)
            .setFullScreenIntent(contentPending, true)
            .addAction(0, getString(R.string.wear_dismiss), dismissPending)
            .build()
    }

    private fun tryPlay(uri: Uri?): Boolean {
        if (uri == null || destroyed) return false
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            player.setDataSource(applicationContext, uri)
            player.isLooping = true
            player.prepare()
            if (destroyed) {
                runCatching { player.release() }
                return false
            }
            mediaPlayer = player
            player.start()
            true
        } catch (e: Exception) {
            Log.status(TAG, "ringtone $uri failed: ${e.message}")
            runCatching { player.release() }
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun startVibration() {
        if (destroyed) return
        val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            getSystemService(Vibrator::class.java)
        }
        vibrator = vib
        runCatching {
            vib?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200), 0))
        }
    }

    private fun stopRingLocked() {
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    override fun onDestroy() {
        destroyed = true
        activeKind = null
        activeId = -1L
        timeoutJob?.cancel()
        scope.cancel()
        stopRingLocked()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null

    companion object {
        private const val TAG = "WearRingService"
        const val NOTIFICATION_ID = 200_001
        private const val DISMISS_REQUEST_CODE = 200_003
        const val ACTION_STOP = "com.vayunmathur.clock.action.WEAR_RING_STOP"
        const val RING_TIMEOUT_MS = 10 * 60 * 1000L

        @Volatile
        private var activeKind: RingKind? = null

        @Volatile
        private var activeId: Long = -1L

        /** True when this service is actively ringing for the specified alert. */
        fun isRingingFor(kind: RingKind, id: Long): Boolean =
            activeKind == kind && activeId == id && id >= 0L

        /** True when this service is actively ringing for any watch alert. */
        val isActive: Boolean get() = activeId >= 0L && activeKind != null

        fun stopIntent(context: Context): Intent =
            Intent(context, WearRingService::class.java).setAction(ACTION_STOP)

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, WearRingService::class.java)) }
        }
    }
}
