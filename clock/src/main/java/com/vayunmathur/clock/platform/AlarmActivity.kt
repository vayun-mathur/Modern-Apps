package com.vayunmathur.clock.platform
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.clock.R
import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.ui.components.AlarmRingingScreen
import com.vayunmathur.clock.ui.components.formatAlarmTime
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.DynamicTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Full-screen ringing screen shown when an alarm fires, offering dismiss and snooze. */
class AlarmActivity : ComponentActivity() {
    private var alarmId: Long = -1L
    private var alarm: Alarm? by mutableStateOf(null)
    private var loadJob: Job? = null
    private var actionHandled: Boolean = false
    private var lastSeenCloseSeq: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        super.onCreate(savedInstanceState)
        alarmId = intent.getLongExtra("ALARM_ID", -1L)
        lastSeenCloseSeq = AlarmActionReceiver.closeSignal.value.seq
        lifecycleScope.launch {
            AlarmActionReceiver.closeSignal.collect { signal ->
                if (shouldFinishForCloseSignal(signal)) {
                    actionHandled = true
                    finish()
                }
            }
        }
        loadAlarm(intent)
        setContent {
            DynamicTheme {
                AlarmRingingScreen(
                    alarmTime = alarm?.let { formatAlarmTime(this@AlarmActivity, it.time) } ?: "--:--",
                    alarmName = alarm?.name ?: getString(R.string.label_alarm),
                    // The alarm is loaded async; read it off state (not a field
                    // assigned in a LaunchedEffect after composition) so the first
                    // draw already shows the real value once loaded.
                    snoozeMinutes = alarm?.snoozeMinutes ?: 5,
                    snoozeEnabled = alarm != null,
                    onDismiss = { dismissAlarm() },
                    onSnooze = { snoozeAlarm() },
                )
            }
        }
    }

    /**
     * singleInstance reuses this activity for a second alarm fired while the
     * first is still showing; without this the dismiss/snooze buttons would
     * keep acting on the stale id and the UI would show the wrong alarm.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        actionHandled = false
        lastSeenCloseSeq = AlarmActionReceiver.closeSignal.value.seq
        alarmId = intent.getLongExtra("ALARM_ID", -1L)
        loadAlarm(intent)
    }

    // Broad catch is deliberate: Room and SQLCipher can throw RuntimeExceptions or linkage Errors.
    @Suppress("TooGenericExceptionCaught")
    private fun loadAlarm(intent: Intent) {
        loadJob?.cancel()
        val id = intent.getLongExtra("ALARM_ID", -1L)
        if (id == -1L) {
            Log.error(TAG, "Ringing activity started without an alarm id")
            finish()
            return
        }
        alarm = null
        val appCtx = applicationContext
        loadJob =
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val loaded = ClockRepository.get(appCtx).getAlarm(id)
                    withContext(Dispatchers.Main) {
                        if (alarmId == id) alarm = loaded
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.error(TAG, "Alarm $id: could not load ringing alarm", e)
                    withContext(Dispatchers.Main) {
                        if (alarmId == id) finish()
                    }
                }
            }
    }

    // Broad catch is deliberate: Room and SQLCipher can throw RuntimeExceptions or linkage Errors.
    @Suppress("TooGenericExceptionCaught")
    private fun dismissAlarm() {
        if (actionHandled) return
        actionHandled = true
        val ringing = alarm
        val id = ringing?.id ?: alarmId
        val appCtx = applicationContext
        stopAlarmRinging(appCtx)
        if (id != -1L) {
            // Cancel the armed snooze synchronously before finishing, and persist
            // snoozedUntil=null on an independent IO scope so finish() destroying
            // lifecycleScope cannot abort the database clear.
            AlarmScheduler.cancelPendingSnooze(appCtx, id)
            if (ringing == null || ringing.snoozedUntil != null) {
                persistScope.launch {
                    try {
                        ClockRepository.get(appCtx).updateAlarmSnoozedUntil(id, null)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.error(TAG, "Alarm $id: could not clear snooze on dismiss", e)
                    }
                }
            }
        }
        finish()
    }

    // Broad catch is deliberate: Room and SQLCipher can throw RuntimeExceptions or linkage Errors.
    @Suppress("TooGenericExceptionCaught")
    private fun snoozeAlarm() {
        if (actionHandled) return
        // Snooze is disabled until the alarm loads (snoozeEnabled above), but a
        // stale click could still land here; guard rather than schedule garbage.
        val ringing = alarm ?: return
        actionHandled = true
        val appCtx = applicationContext
        // Stop the sound first so the snooze tap never overlaps the old ring, and
        // clear the insistent notification the receiver posted: it keeps sounding
        // on the system side after the service dies.
        stopAlarmRinging(appCtx)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                AlarmScheduler.scheduleSnooze(
                    appCtx,
                    ClockRepository.get(appCtx),
                    ringing,
                    ringing.snoozeMinutes,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.error(TAG, "Alarm ${ringing.id}: could not schedule snooze", e)
            }
            withContext(Dispatchers.Main) { finish() }
        }
    }

    private fun shouldFinishForCloseSignal(signal: AlarmCloseSignal): Boolean {
        if (signal.seq == lastSeenCloseSeq || isFinishing || isDestroyed) return false
        return signal.alarmId == -1L || signal.alarmId == alarmId
    }

    private companion object {
        const val TAG = "AlarmActivity"
        val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
