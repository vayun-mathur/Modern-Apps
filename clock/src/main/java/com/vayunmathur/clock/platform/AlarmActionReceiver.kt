package com.vayunmathur.clock.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Monotonic signal asking any open [AlarmActivity] matching [alarmId] (or any when `-1L`) to finish. */
internal data class AlarmCloseSignal(
    val seq: Long = 0L,
    val alarmId: Long = -1L,
)

/** Handles ringing-alarm notification actions (dismiss and snooze) directly from the banner or shade. */
class AlarmActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val action = intent.action ?: return
        val alarmId = intent.getLongExtra("ALARM_ID", -1L)
        when (action) {
            ACTION_DISMISS -> handleDismiss(context, alarmId)
            ACTION_SNOOZE -> handleSnooze(context, alarmId)
        }
    }

    // Broad catch is deliberate: onReceive must not throw, and Room throws
    // undocumented RuntimeExceptions (not just SQLiteException).
    @Suppress("TooGenericExceptionCaught")
    private fun handleDismiss(
        context: Context,
        alarmId: Long,
    ) {
        val appCtx = context.applicationContext
        stopAlarmRinging(appCtx)
        signalClose(alarmId)
        if (alarmId == -1L) return

        AlarmScheduler.cancelPendingSnooze(appCtx, alarmId)
        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                withTimeout(BROADCAST_TIMEOUT_MS) {
                    ClockRepository.get(appCtx).updateAlarmSnoozedUntil(alarmId, null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "Alarm $alarmId: could not clear snooze on notification dismiss", e)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    // Broad catch is deliberate: onReceive must not throw, and Room plus the
    // scheduler throw undocumented RuntimeExceptions (not just SQLiteException).
    @Suppress("TooGenericExceptionCaught")
    private fun handleSnooze(
        context: Context,
        alarmId: Long,
    ) {
        if (alarmId == -1L) {
            Log.error(TAG, "Alarm snooze action missing alarm id; ignoring")
            return
        }
        val appCtx = context.applicationContext
        stopAlarmRinging(appCtx)
        signalClose(alarmId)

        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                withTimeout(BROADCAST_TIMEOUT_MS) {
                    val repository = ClockRepository.get(appCtx)
                    val alarm = repository.getAlarmOrNull(alarmId) ?: return@withTimeout
                    AlarmScheduler.scheduleSnooze(
                        appCtx,
                        repository,
                        alarm,
                        alarm.snoozeMinutes,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "Alarm $alarmId: could not schedule snooze from notification", e)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    /** Notification action names and activity-close signal shared with [AlarmActivity]. */
    companion object {
        const val ACTION_DISMISS = "com.vayunmathur.clock.ALARM_DISMISS"
        const val ACTION_SNOOZE = "com.vayunmathur.clock.ALARM_SNOOZE"

        private const val TAG = "AlarmActionReceiver"
        private const val BROADCAST_TIMEOUT_MS = 9_000L
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private val closeSignalState = MutableStateFlow(AlarmCloseSignal())
        internal val closeSignal: StateFlow<AlarmCloseSignal> = closeSignalState.asStateFlow()

        private fun signalClose(alarmId: Long) {
            closeSignalState.update { current ->
                AlarmCloseSignal(seq = current.seq + 1L, alarmId = alarmId)
            }
        }
    }
}
