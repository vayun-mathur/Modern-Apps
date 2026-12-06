package com.vayunmathur.findfamily.platform

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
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
class AndroidRingAudioPlayer(private val context: Context) : RingAudioPlayer {
    private var player: MediaPlayer? = null
    override val isPlaying: Boolean get() = player?.isPlaying == true

    override fun start() {
        stop()
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: return
        player = MediaPlayer().apply {
            setDataSource(context, uri)
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            isLooping = true
            prepare()
            start()
        }
        vibrate()
    }

    override fun stop() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        runCatching {
            val vibrator = vibrator()
            vibrator?.cancel()
        }
    }

    private fun vibrator(): Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private fun vibrate() {
        runCatching {
            vibrator()?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 400, 600, 400), 0))
        }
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

    private var player: RingAudioPlayer? = null
    private var autoStopJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Volatile
    var startedAtMillis: Long = 0L
        private set

    fun start(context: Context) {
        val appContext = context.applicationContext
        player?.stop()
        player = audioPlayerFactory(appContext)
        runCatching { player?.start() }.onFailure { Log.status(TAG, "ring start failed", it) }
        startedAtMillis = System.currentTimeMillis()
        _ringing.value = true
        showNotification(appContext)
        autoStopJob?.cancel()
        autoStopJob = scope.launch {
            delay(RingPolicy.AUTO_STOP_MS)
            if (RingPolicy.shouldAutoStop(startedAtMillis, System.currentTimeMillis())) stop(appContext)
        }
    }

    fun stop(context: Context) {
        autoStopJob?.cancel()
        autoStopJob = null
        runCatching { player?.stop() }
        player = null
        startedAtMillis = 0L
        _ringing.value = false
        runCatching {
            (context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.cancel(NOTIFICATION_ID)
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
