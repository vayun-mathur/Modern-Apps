package com.vayunmathur.clock.ui

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.ArmAttempt
import com.vayunmathur.clock.domain.ArmedSnoozeRecord
import com.vayunmathur.clock.platform.RingKind
import com.vayunmathur.clock.platform.WatchAlarmScheduler
import com.vayunmathur.clock.platform.WatchRingNotifier
import com.vayunmathur.clock.service.WearRingService
import com.vayunmathur.clock.service.WearRingServiceState
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.clock.WearClockAlarm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

/** Active alert rendered by [WearRingActivity]. */
internal data class WearRingAlert(
    val kind: RingKind = RingKind.ALARM,
    val id: Long = -1L,
    val label: String = "",
    val alarm: WearClockAlarm? = null,
)

/**
 * The ringing surface: displays the active watch alarm/timer with Snooze and
 * Dismiss actions. When [WearRingService] is already ringing for this alert,
 * the service owns audio/vibration; otherwise this activity plays `USAGE_ALARM`
 * audio off the main thread and honors `alarm.vibrate` with a 10-minute
 * auto-stop timeout. Handles overlapping alerts via [onNewIntent] and dismisses
 * the notification and ring service on finish/destroy.
 */
class WearRingActivity : ComponentActivity() {
    private val playerLock = Any()
    private var player: MediaPlayer? = null
    private var ringJob: Job? = null
    private var ringGeneration: Long = 0L
    private var vibrator: Vibrator? = null
    private val timeoutHandler = Handler(Looper.getMainLooper())
    private var timeoutRunnable: Runnable? = null

    internal var currentAlert by mutableStateOf(WearRingAlert())
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        super.onCreate(savedInstanceState)
        applyAlertIntent(intent)
        val initialDismissSeq = (WearRingService.state.value as? WearRingServiceState.Dismissed)?.seq
        lifecycleScope.launch {
            WearRingService.state.collect { serviceState ->
                when (serviceState) {
                    is WearRingServiceState.Ringing -> {
                        if (serviceState.kind == currentAlert.kind && serviceState.id == currentAlert.id) {
                            stopLocalRinging()
                        }
                    }
                    is WearRingServiceState.Dismissed -> {
                        if (serviceState.seq != initialDismissSeq && !isFinishing && !isDestroyed) {
                            stopLocalRinging()
                            finish()
                        }
                    }
                    WearRingServiceState.Idle -> Unit
                }
            }
        }
        setContent {
            val alert = currentAlert
            WearRingScreen(
                alert = alert,
                onSnooze = { alarm -> snoozeAndFinish(alert, alarm) },
                onDismiss = { dismissAndFinish(alert) },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyAlertIntent(intent)
    }

    internal fun deliverNewIntentForTest(intent: Intent) = onNewIntent(intent)

    override fun onDestroy() {
        stopLocalRinging()
        if (!isChangingConfigurations) {
            WatchRingNotifier.dismiss(this, currentAlert.id)
        }
        super.onDestroy()
    }

    private fun applyAlertIntent(intent: Intent) {
        val kind =
            runCatching {
                RingKind.valueOf(intent.getStringExtra(WatchRingNotifier.EXTRA_KIND).orEmpty())
            }.getOrDefault(RingKind.ALARM)
        val id = intent.getLongExtra(WatchRingNotifier.EXTRA_ID, -1L)
        val label = intent.getStringExtra(WatchRingNotifier.EXTRA_LABEL).orEmpty()
        val alarm =
            if (kind == RingKind.ALARM) {
                WearClockStore
                    .get(this)
                    .state
                    .value
                    .snapshot
                    .alarms
                    .firstOrNull { it.alarmId == id }
            } else {
                null
            }
        val previousId = currentAlert.id
        if (previousId >= 0L && (previousId != id || currentAlert.kind != kind)) {
            stopLocalRinging()
        }
        currentAlert = WearRingAlert(kind = kind, id = id, label = label, alarm = alarm)

        val vibrate = if (kind == RingKind.ALARM) (alarm?.vibrate ?: true) else true
        if (WearRingService.isRingingFor(kind, id)) {
            stopLocalRinging()
        } else {
            startLocalRinging(vibrate = vibrate)
        }
        scheduleAutoStop(kind, id)
    }

    private fun startLocalRinging(vibrate: Boolean) {
        stopLocalRinging()
        val token = synchronized(playerLock) { ++ringGeneration }
        val appContext = applicationContext
        val uri =
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        if (uri != null) {
            ringJob =
                lifecycleScope.launch(Dispatchers.IO) {
                    prepareAndStartPlayer(appContext, uri, token)
                }
        }
        if (vibrate) {
            @Suppress("DEPRECATION")
            val vib =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    getSystemService(VibratorManager::class.java)?.defaultVibrator
                } else {
                    getSystemService(Vibrator::class.java)
                }
            vibrator = vib
            runCatching {
                vib?.vibrate(
                    VibrationEffect.createWaveform(longArrayOf(0, VIBRATE_ON_MS, VIBRATE_OFF_MS), 0),
                )
            }
        }
    }

    private fun prepareAndStartPlayer(
        appContext: Context,
        uri: Uri,
        token: Long,
    ) {
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(alarmAudioAttributes())
            mp.setDataSource(appContext, uri)
            mp.isLooping = true
            mp.prepare()
            val adopted =
                synchronized(playerLock) {
                    if (ringGeneration == token && !isFinishing && !isDestroyed) {
                        player = mp
                        mp.start()
                        true
                    } else {
                        false
                    }
                }
            if (!adopted) runCatching { mp.release() }
        } catch (e: IOException) {
            releaseFailedPlayer(mp, uri, e)
        } catch (e: SecurityException) {
            releaseFailedPlayer(mp, uri, e)
        } catch (e: IllegalArgumentException) {
            releaseFailedPlayer(mp, uri, e)
        } catch (e: IllegalStateException) {
            releaseFailedPlayer(mp, uri, e)
        }
    }

    private fun releaseFailedPlayer(
        mp: MediaPlayer,
        uri: Uri,
        error: Exception,
    ) {
        Log.status(TAG, "local ringtone $uri failed: ${error.message}")
        runCatching { mp.release() }
    }

    private fun scheduleAutoStop(
        kind: RingKind,
        alertId: Long,
    ) {
        timeoutRunnable?.let { timeoutHandler.removeCallbacks(it) }
        val runnable =
            Runnable {
                if (!isFinishing && !isDestroyed && currentAlert.kind == kind && currentAlert.id == alertId) {
                    stopAndFinish(alertId)
                }
            }
        timeoutRunnable = runnable
        timeoutHandler.postDelayed(runnable, RING_TIMEOUT_MS)
    }

    private fun stopLocalRinging() {
        timeoutRunnable?.let { timeoutHandler.removeCallbacks(it) }
        timeoutRunnable = null
        synchronized(playerLock) {
            ringGeneration++
            ringJob?.cancel()
            ringJob = null
            runCatching { player?.stop() }
            runCatching { player?.release() }
            player = null
        }
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    private fun snoozeAndFinish(
        alert: WearRingAlert,
        alarm: WearClockAlarm,
    ) {
        val attempt =
            WatchAlarmScheduler.scheduleSnooze(
                this,
                alert.id,
                alert.label,
                alarm.snoozeMinutes,
                System.currentTimeMillis(),
            )
        if (attempt is ArmAttempt.Armed) {
            WearClockStore.get(this).upsertSnooze(
                ArmedSnoozeRecord(
                    alarmId = alert.id,
                    label = alert.label,
                    triggerMillis = attempt.record.nextTriggerMillis,
                    hour = alarm.hour,
                    minute = alarm.minute,
                    daysMask = alarm.daysMask,
                    exact = attempt.record.exact,
                ),
            )
        }
        stopAndFinish(alert.id)
    }

    private fun dismissAndFinish(alert: WearRingAlert) {
        if (alert.kind == RingKind.ALARM && alert.id >= 0L) {
            WatchAlarmScheduler.cancelSnooze(this, alert.id)
            WearClockStore.get(this).removeSnooze(alert.id)
        }
        stopAndFinish(alert.id)
    }

    private fun stopAndFinish(id: Long) {
        stopLocalRinging()
        WatchRingNotifier.dismiss(this, id)
        finish()
    }

    /** Timeout and audio-attribute constants for [WearRingActivity]. */
    companion object {
        private const val TAG = "WearRingActivity"
        private const val VIBRATE_ON_MS = 400L
        private const val VIBRATE_OFF_MS = 200L
        const val RING_TIMEOUT_MS = 10 * 60 * 1000L

        internal fun alarmAudioAttributes(): AudioAttributes =
            AudioAttributes
                .Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
    }
}
