package com.vayunmathur.findfamily.platform

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.domain.RingPolicy
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Audio seam so ring start/stop is unit-testable without a device. */
interface RingAudioPlayer {
    fun start()
    fun stop()
    val isPlaying: Boolean
}

/** Plays the default ringtone on the alarm stream (proper DND-aware audio attributes, no volume hacks), looping. */
class AndroidRingAudioPlayer(
    private val context: Context,
    private val mediaPlayerFactory: () -> MediaPlayer = { MediaPlayer() },
    private val ringtoneUriProvider: (Int) -> Uri? = { RingtoneManager.getDefaultUri(it) },
    private val vibratorOverride: (() -> Vibrator?)? = null,
) : RingAudioPlayer {
    private val lock = Any()
    private var player: MediaPlayer? = null
    private var vibrating: Boolean = false
    override val isPlaying: Boolean
        get() = synchronized(lock) { runCatching { player?.isPlaying == true }.getOrDefault(false) || vibrating }

    override fun start() {
        synchronized(lock) {
            stopLocked()
            // Start vibration independently so any ringtone/MediaPlayer failure never skips haptics.
            vibrateLocked()
            val candidateUris = listOfNotNull(
                runCatching { ringtoneUriProvider(RingtoneManager.TYPE_RINGTONE) }.getOrNull(),
                runCatching { ringtoneUriProvider(RingtoneManager.TYPE_ALARM) }.getOrNull(),
                runCatching { ringtoneUriProvider(RingtoneManager.TYPE_NOTIFICATION) }.getOrNull(),
            ).distinct()
            for (uri in candidateUris) {
                val started = tryStartMediaPlayer(uri)
                if (started != null) {
                    player = started
                    break
                }
            }
        }
    }

    override fun stop() {
        synchronized(lock) {
            stopLocked()
        }
    }

    private fun stopLocked() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        vibrating = false
        runCatching { vibrator()?.cancel() }
    }

    // Broad catch is deliberate: MediaPlayer.setDataSource/prepare/start throw checked and
    // runtime exceptions depending on ROM/ringtone provider; always release and try fallback.
    @Suppress("TooGenericExceptionCaught")
    private fun tryStartMediaPlayer(uri: Uri): MediaPlayer? {
        val mp = mediaPlayerFactory()
        return try {
            mp.setDataSource(context, uri)
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            mp.isLooping = true
            mp.prepare()
            mp.start()
            mp
        } catch (e: Exception) {
            Log.status(TAG, "ringtone setup failed for $uri", e)
            runCatching { mp.release() }
            null
        }
    }

    private fun vibrator(): Vibrator? =
        vibratorOverride?.invoke() ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    private fun vibrateLocked() {
        runCatching {
            val v = vibrator() ?: return
            val effect = VibrationEffect.createWaveform(longArrayOf(0, 600, 400, 600, 400), 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_ALARM)
                    .build()
                v.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(effect)
            }
            vibrating = true
        }
    }

    companion object {
        private const val TAG = "AndroidRingAudioPlayer"
    }
}

/**
 * Rings this device (phone or watch companion) when the paired own device
 * asks. Auto-stops after [RingPolicy.AUTO_STOP_MS]; stop via notification
 * action, in-app affordance, or any tap handled by the UI collecting
 * [ringing]. Uses the alarm audio stream so Do Not Disturb policy is
 * honoured by the platform rather than bypassed.
 */
object RingController {
    private const val TAG = "RingController"
    const val CHANNEL_ID = "findfamily_ring"
    const val NOTIFICATION_ID = 4207
    const val ACTION_STOP = "com.vayunmathur.findfamily.action.STOP_RING"

    private val _ringing = MutableStateFlow(false)
    val ringing: StateFlow<Boolean> = _ringing.asStateFlow()

    @Volatile
    var audioPlayerFactory: (Context) -> RingAudioPlayer = { AndroidRingAudioPlayer(it.applicationContext) }

    internal var elapsedRealtimeProvider: () -> Long = { SystemClock.elapsedRealtime() }
    internal var autoStopDelayMs: Long = RingPolicy.AUTO_STOP_MS

    private const val WAKE_LOCK_TAG = "findfamily:device_ring"
    private const val WAKE_LOCK_GRACE_MS = 5_000L

    private val lock = Any()
    private var player: RingAudioPlayer? = null
    private var autoStopJob: Job? = null
    private var ringToken: Long = 0L
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastHandledRingId: String? = null
    private var lastHandledRingAtElapsedMs: Long = 0L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    var startedAtElapsedMs: Long = 0L
        private set

    internal fun clearHandledRingIdForTest() {
        synchronized(lock) {
            lastHandledRingId = null
            lastHandledRingAtElapsedMs = 0L
        }
    }

    fun start(context: Context, ringId: String = "") {
        val appContext = context.applicationContext
        synchronized(lock) {
            val nowElapsed = elapsedRealtimeProvider()
            if (ringId.isNotEmpty() &&
                ringId == lastHandledRingId &&
                nowElapsed - lastHandledRingAtElapsedMs in 0L..RingPolicy.TTL_MS
            ) {
                return
            }
            if (ringId.isNotEmpty()) {
                lastHandledRingId = ringId
                lastHandledRingAtElapsedMs = nowElapsed
            }
            autoStopJob?.cancel()
            autoStopJob = null
            runCatching { player?.stop() }
            releaseWakeLockLocked()
            val token = ++ringToken
            acquireWakeLockLocked(appContext, autoStopDelayMs + WAKE_LOCK_GRACE_MS)
            val newPlayer = audioPlayerFactory(appContext)
            player = newPlayer
            runCatching { newPlayer.start() }.onFailure { Log.status(TAG, "ring start failed", it) }
            startedAtElapsedMs = nowElapsed
            _ringing.value = true
            showNotification(appContext)
            autoStopJob = scope.launch {
                delay(autoStopDelayMs)
                stopIfTokenMatches(appContext, token)
            }
        }
    }

    fun stop(context: Context) {
        val appContext = context.applicationContext
        synchronized(lock) {
            ringToken++
            stopLocked(appContext)
        }
    }

    private fun stopIfTokenMatches(appContext: Context, token: Long) {
        synchronized(lock) {
            if (ringToken != token) return
            stopLocked(appContext)
        }
    }

    private fun stopLocked(appContext: Context) {
        autoStopJob?.cancel()
        autoStopJob = null
        runCatching { player?.stop() }
        player = null
        releaseWakeLockLocked()
        startedAtElapsedMs = 0L
        _ringing.value = false
        runCatching {
            (appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.cancel(NOTIFICATION_ID)
        }
    }

    private fun acquireWakeLockLocked(context: Context, timeoutMs: Long) {
        runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire(timeoutMs.coerceAtLeast(1_000L))
            }
            wakeLock = wl
        }
    }

    private fun releaseWakeLockLocked() {
        val current = wakeLock
        wakeLock = null
        if (current != null) {
            runCatching { if (current.isHeld) current.release() }
        }
    }

    private fun showNotification(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                android.app.NotificationChannel(CHANNEL_ID, "Device ringing", NotificationManager.IMPORTANCE_HIGH),
            )
        }
        val stopIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, RingStopReceiver::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.ring_notification_title))
            .setContentText(context.getString(R.string.ring_notification_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .addAction(0, context.getString(R.string.ring_stop), stopIntent)
            .setOngoing(true)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }
}

/** Notification Stop action receiver (manifest, exported=false). */
class RingStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == RingController.ACTION_STOP) RingController.stop(context)
    }
}
