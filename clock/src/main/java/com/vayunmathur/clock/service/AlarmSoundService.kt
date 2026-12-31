package com.vayunmathur.clock.service
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import com.vayunmathur.clock.R
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.platform.ALARM_CHANNEL_ID
import com.vayunmathur.clock.platform.ALARM_RING_NOTIFICATION_ID
import com.vayunmathur.clock.platform.AlarmScheduler
import com.vayunmathur.clock.platform.addAlarmRingingActions
import com.vayunmathur.clock.platform.buildAlarmRingPendingIntent
import com.vayunmathur.clock.platform.createAlarmChannel
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.RINGTONE_SILENT
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Foreground service that plays the ringing alarm's ringtone and vibration until dismissed, snoozed, or timed out. */
class AlarmSoundService : Service() {
    private val ringLock = Any()
    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var ringJob: Job? = null
    private var rampJob: Job? = null

    @Volatile
    private var ringGeneration: Long = 0L

    /** Whether the MediaPlayer is actually producing sound, so the ring notification is spare. */
    @Volatile
    private var sounding = false

    @Volatile
    private var destroyed = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Create our own single channel before startForeground so the foreground
        // notification never posts to a missing channel on cold starts.
        createAlarmChannel(this)
        // The five-second startForegroundService deadline is mostly spent before we get here -
        // process fork, class loading, Application.onCreate - so claim the contract immediately
        // and do everything else afterwards. Missing it gets the service killed asynchronously,
        // which the receiver cannot see or catch.
        startForeground(
            NOTIFICATION_ID,
            ongoingNotification(alarmId = -1L, label = ""),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
    }

    private fun ongoingNotification(
        alarmId: Long,
        label: String,
    ): Notification {
        val contentPendingIntent = buildAlarmRingPendingIntent(this, alarmId)
        val builder =
            NotificationCompat
                .Builder(this, ALARM_CHANNEL_ID)
                .setSmallIcon(R.drawable.baseline_access_alarm_24)
                .setContentTitle(getString(R.string.alarm_ringing_notification_title))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(contentPendingIntent)

        if (alarmId != -1L) {
            builder.setFullScreenIntent(contentPendingIntent, true)
        }
        if (label.isNotBlank()) {
            builder.setContentText(label)
        }
        addAlarmRingingActions(this, builder, alarmId)
        return builder.build()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val alarmId = intent?.getLongExtra("ALARM_ID", -1L) ?: -1L

        if (alarmId == -1L) {
            // No alarm to ring for. The only intent-less start is the system restarting a
            // service it killed mid-ring; resurrecting here re-rings after dismiss (#729)
            // with no activity left to stop it, and plays the default sound even for
            // vibrate-only/silent alarms. Stay dead instead.
            stopSelf()
            return START_NOT_STICKY
        }

        val label = intent?.getStringExtra(AlarmScheduler.EXTRA_LABEL).orEmpty()
        // Update the foreground banner immediately with this alarm's content/full-screen
        // intents, Snooze/Dismiss actions, and label so the banner stays interactive even
        // after cancelRingNotification() retires ALARM_RING_NOTIFICATION_ID (#1042).
        startForeground(
            NOTIFICATION_ID,
            ongoingNotification(alarmId = alarmId, label = label),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )

        // Always retire any prior ring (including a duplicate start for the same
        // alarmId) and cancel its coroutines so old ramp/prepare jobs cannot leak
        // a MediaPlayer or adjust the new ring's volume.
        val token =
            synchronized(ringLock) {
                ringJob?.cancel()
                ringJob = null
                rampJob?.cancel()
                rampJob = null
                stopRingLocked()
                ++ringGeneration
            }

        ringJob = scope.launch { runRing(alarmId, label, token) }

        // NOT_STICKY: a service killed mid-ring must stay dead. The insistent ring
        // notification is system-side and keeps sounding without us; a sticky restart
        // would ring again after dismiss with nothing able to stop it (#729).
        return START_NOT_STICKY
    }

    private suspend fun runRing(
        alarmId: Long,
        initialLabel: String,
        token: Long,
    ) {
        val alarm = loadAlarmOrNull(alarmId)
        if (!isRingActive(token)) return

        updateNotificationLabelIfNeeded(alarmId, initialLabel, alarm?.name.orEmpty(), token)

        val ringtoneUri = alarm?.ringtoneUri
        val vibrate = alarm?.vibrate ?: true
        val gradualSeconds = alarm?.gradualVolumeSeconds ?: 0

        if (vibrate) {
            withContext(Dispatchers.Main) { startVibration(token) }
        }
        if (!isRingActive(token)) return

        val silent = ringtoneUri == RINGTONE_SILENT
        val didSound = startAudioIfNotSilent(silent, ringtoneUri, gradualSeconds, alarmId, token)
        if (!isRingActive(token)) return
        sounding = didSound

        if (didSound) {
            cancelRingNotification()
        } else if (!silent) {
            Log.error(TAG, "Alarm $alarmId: no ringtone played; leaving the ring notification up")
        }

        delay(RING_TIMEOUT_MS)
        if (isRingActive(token)) {
            Log.status(TAG, "Alarm $alarmId: ringing timed out; stopping")
            stopSelf()
        }
    }

    private fun isRingActive(token: Long): Boolean = !destroyed && ringGeneration == token

    private suspend fun updateNotificationLabelIfNeeded(
        alarmId: Long,
        initialLabel: String,
        loadedLabel: String,
        token: Long,
    ) {
        if (initialLabel.isNotBlank() || loadedLabel.isBlank()) return
        withContext(Dispatchers.Main) {
            if (isRingActive(token)) {
                getSystemService(NotificationManager::class.java)
                    ?.notify(NOTIFICATION_ID, ongoingNotification(alarmId = alarmId, label = loadedLabel))
            }
        }
    }

    // Broad catch is deliberate: Room and SQLCipher throw undocumented RuntimeExceptions/Errors.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun loadAlarmOrNull(alarmId: Long) =
        try {
            ClockRepository.get(applicationContext).getAlarmOrNull(alarmId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.error(TAG, "Alarm $alarmId: could not load alarm row; using defaults", e)
            null
        }

    private fun startAudioIfNotSilent(
        silent: Boolean,
        ringtoneUri: String?,
        gradualSeconds: Int,
        alarmId: Long,
        token: Long,
    ): Boolean {
        if (silent) return false
        return tryPlay(resolveRingtone(ringtoneUri), gradualSeconds, alarmId, token) ||
            tryPlay(resolveRingtone(null), gradualSeconds, alarmId, token)
    }

    private fun tryPlay(
        uri: Uri?,
        gradualSeconds: Int,
        alarmId: Long,
        token: Long,
    ): Boolean {
        if (destroyed || ringGeneration != token) return false
        return runCatching { playAlarm(uri, gradualSeconds, token) }
            .onFailure {
                Log.error(TAG, "Alarm $alarmId: ringtone $uri failed to play", it)
            }.getOrDefault(false)
    }

    private fun cancelRingNotification() {
        getSystemService(NotificationManager::class.java)?.cancel(ALARM_RING_NOTIFICATION_ID)
    }

    private fun resolveRingtone(uriString: String?): Uri? =
        when (uriString) {
            null ->
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            RINGTONE_SILENT -> null
            else -> runCatching { uriString.toUri() }.getOrNull()
        }

    private fun playAlarm(
        alarmUri: Uri?,
        gradualSeconds: Int,
        token: Long,
    ): Boolean {
        alarmUri ?: return false
        val attributes =
            AudioAttributes
                .Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        val player = MediaPlayer()
        var prepared = false
        try {
            player.setDataSource(applicationContext, alarmUri)
            player.setAudioAttributes(attributes)
            player.isLooping = true
            player.prepare()
            if (gradualSeconds > 0) player.setVolume(0f, 0f)
            prepared = true
        } finally {
            if (!prepared) runCatching { player.release() }
        }
        // prepare() blocks and is not cancellable, so onDestroy or a newer alarm
        // can have landed while we were inside it: verify generation under lock
        // before adopting or starting the player.
        val adopted =
            synchronized(ringLock) {
                if (destroyed || ringGeneration != token) {
                    false
                } else {
                    requestAlarmAudioFocus(attributes)
                    mediaPlayer = player
                    player.start()
                    true
                }
            }
        if (!adopted) {
            runCatching { player.release() }
            return false
        }
        if (gradualSeconds > 0) rampVolume(gradualSeconds, token, player)
        return true
    }

    private fun requestAlarmAudioFocus(attributes: AudioAttributes) {
        runCatching {
            val am = getSystemService(AudioManager::class.java) ?: return
            val req =
                AudioFocusRequest
                    .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attributes)
                    .build()
            audioFocusRequest = req
            am.requestAudioFocus(req)
        }
    }

    private fun abandonAlarmAudioFocusLocked() {
        val req = audioFocusRequest ?: return
        audioFocusRequest = null
        runCatching { getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(req) }
    }

    /** Fade the alarm in from silent to full over [seconds]. */
    private fun rampVolume(
        seconds: Int,
        token: Long,
        targetPlayer: MediaPlayer,
    ) {
        rampJob?.cancel()
        rampJob =
            scope.launch {
                val steps = 20
                val stepDelay = (seconds * 1000L) / steps
                for (i in 1..steps) {
                    if (destroyed || ringGeneration != token) return@launch
                    val volume = i / steps.toFloat()
                    withContext(Dispatchers.Main) {
                        synchronized(ringLock) {
                            if (!destroyed && ringGeneration == token && mediaPlayer === targetPlayer) {
                                runCatching { targetPlayer.setVolume(volume, volume) }
                            }
                        }
                    }
                    delay(stepDelay)
                }
            }
    }

    private fun startVibration(token: Long) {
        synchronized(ringLock) {
            if (destroyed || ringGeneration != token) return
            val vib = getSystemService(VibratorManager::class.java)?.defaultVibrator
            vibrator = vib
            val pattern = longArrayOf(0, 500, 500) // Off, On, Off
            runCatching { vib?.vibrate(VibrationEffect.createWaveform(pattern, 0)) }
        }
    }

    /** Synchronous stop of the current ring; caller holds [ringLock]. */
    private fun stopRingLocked() {
        // stop() throws IllegalStateException unless prepared/started; an unguarded call
        // would skip the vibrator cancel below, wedging vibration on.
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        abandonAlarmAudioFocusLocked()
        runCatching { vibrator?.cancel() }
        vibrator = null
        sounding = false
    }

    override fun onDestroy() {
        destroyed = true
        synchronized(ringLock) {
            ringGeneration++
            ringJob?.cancel()
            ringJob = null
            rampJob?.cancel()
            rampJob = null
            stopRingLocked()
        }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null

    /** Notification id and ring timeout shared with the alarm receiver. */
    companion object {
        const val NOTIFICATION_ID = 1001

        /**
         * Matches the receiver's bound: the insistent notification gives up after
         * ten minutes, so the looping player must not outlive it.
         */
        const val RING_TIMEOUT_MS = 10 * 60 * 1000L
        private const val TAG = "AlarmSoundService"
    }
}
