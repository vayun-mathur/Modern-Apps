package com.vayunmathur.clock.ui

import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.clock.service.WearRingServiceState
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import com.vayunmathur.clock.R
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.ArmAttempt
import com.vayunmathur.clock.domain.ArmedSnoozeRecord
import com.vayunmathur.clock.platform.RingKind
import com.vayunmathur.clock.platform.WatchAlarmScheduler
import com.vayunmathur.clock.platform.WatchRingNotifier
import com.vayunmathur.clock.service.WearRingService
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconSnooze
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.clock.WearClockAlarm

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
 * audio and honors `alarm.vibrate` directly with a 10-minute auto-stop timeout.
 * Handles overlapping alerts via [onNewIntent] and dismisses the notification
 * and ring service on finish/destroy.
 */
class WearRingActivity : ComponentActivity() {

    private var player: MediaPlayer? = null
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
                            // Service took over ringing; retire local audio/vibration so they never overlap.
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
            val alarm = alert.alarm
            MaterialTheme {
                Scaffold {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colors.background),
                    ) {
                        ScalingLazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                top = 32.dp,
                                bottom = 48.dp,
                                start = 10.dp,
                                end = 10.dp,
                            ),
                        ) {
                            item {
                                Text(
                                    stringResource(
                                        if (alert.kind == RingKind.ALARM) R.string.wear_ringing_alarm
                                        else R.string.wear_ringing_timer,
                                    ),
                                    style = MaterialTheme.typography.title3,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                )
                            }
                            if (alert.label.isNotBlank()) {
                                item {
                                    Text(
                                        alert.label,
                                        style = MaterialTheme.typography.body2,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                    )
                                }
                            }
                            if (alert.kind == RingKind.ALARM && alarm != null) {
                                item {
                                    WearFilledButton(
                                        label = stringResource(R.string.wear_snooze, alarm.snoozeMinutes),
                                        onClick = { snoozeAndFinish(alert, alarm) },
                                        icon = { IconSnooze(tint = LocalContentColor.current) },
                                    )
                                }
                            }
                            item {
                                WearFilledButton(
                                    label = stringResource(R.string.wear_dismiss),
                                    onClick = { dismissAndFinish(alert) },
                                    icon = { IconClose(tint = LocalContentColor.current) },
                                )
                            }
                        }
                    }
                }
            }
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
        val kind = runCatching {
            RingKind.valueOf(intent.getStringExtra(WatchRingNotifier.EXTRA_KIND).orEmpty())
        }.getOrDefault(RingKind.ALARM)
        val id = intent.getLongExtra(WatchRingNotifier.EXTRA_ID, -1L)
        val label = intent.getStringExtra(WatchRingNotifier.EXTRA_LABEL).orEmpty()
        // Resolve the alarm BEFORE ringing so vibration honors alarm.vibrate.
        val alarm = if (kind == RingKind.ALARM) {
            WearClockStore.get(this).state.value.snapshot.alarms.firstOrNull { it.alarmId == id }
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
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        if (uri != null) {
            val mp = MediaPlayer()
            try {
                mp.setAudioAttributes(alarmAudioAttributes())
                mp.setDataSource(this, uri)
                mp.isLooping = true
                mp.prepare()
                mp.start()
                player = mp
            } catch (_: Exception) {
                runCatching { mp.release() }
            }
        }
        if (vibrate) {
            @Suppress("DEPRECATION")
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
    }

    private fun scheduleAutoStop(kind: RingKind, alertId: Long) {
        timeoutRunnable?.let { timeoutHandler.removeCallbacks(it) }
        val runnable = Runnable {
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
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    private fun snoozeAndFinish(alert: WearRingAlert, alarm: WearClockAlarm) {
        val attempt = WatchAlarmScheduler.scheduleSnooze(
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

    companion object {
        const val RING_TIMEOUT_MS = 10 * 60 * 1000L

        internal fun alarmAudioAttributes(): AudioAttributes =
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
    }
}
