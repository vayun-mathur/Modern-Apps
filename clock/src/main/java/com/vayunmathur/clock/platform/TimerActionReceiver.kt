package com.vayunmathur.clock.platform

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.data.Timer
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.time.Clock
import kotlin.time.Duration

/** Handles timer notification actions (pause, resume, cancel, reset) against persisted timers. */
class TimerActionReceiver : BroadcastReceiver() {
    // Broad catch is deliberate: onReceive must not throw, and Room throws
    // undocumented RuntimeExceptions (not just SQLiteException).
    @Suppress("TooGenericExceptionCaught")
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val action = intent.action ?: return
        val timerId = intent.getLongExtra("timer_id", 0L)
        val pendingResult = goAsync()

        receiverScope.launch {
            try {
                withTimeout(BROADCAST_TIMEOUT_MS) {
                    handleAction(context, action, timerId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "Timer $timerId: action $action failed", e)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    private suspend fun handleAction(
        context: Context,
        action: String,
        timerId: Long,
    ) {
        val repository = ClockRepository.get(context)
        val timer = repository.getTimerOrNull(timerId) ?: return
        when (action) {
            ACTION_PAUSE -> pauseTimer(context, repository, timer)
            ACTION_RESUME -> resumeTimer(context, repository, timer)
            ACTION_CANCEL -> cancelTimer(context, repository, timer)
            ACTION_RESET -> resetTimer(context, repository, timer)
            ACTION_REFRESH -> {
                // Live Update upkeep only: repost (which reschedules the
                // next refresh) while running; a stopped timer's stray
                // refresh must not resurrect its notification.
                if (timer.isRunning) {
                    com.vayunmathur.clock.ui.components.sendTimerNotification(context, timer, true)
                }
            }
        }
    }

    private suspend fun pauseTimer(
        context: Context,
        repository: ClockRepository,
        timer: Timer,
    ) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val am = context.getSystemService(AlarmManager::class.java)
        val pausedTimer =
            if (timer.isRunning) timer.stopped() else timer.copy(remainingStartElapsedRealtime = null)
        repository.upsertTimer(pausedTimer)
        if (am != null) cancelAlarm(context, am, timer)
        nm?.cancel(timer.id.hashCode())
    }

    private suspend fun resumeTimer(
        context: Context,
        repository: ClockRepository,
        timer: Timer,
    ) {
        // Ignore duplicate resume on an already-running timer: calling started()
        // again would reset the start anchor without deducting elapsed time.
        if (timer.isRunning) return
        val base =
            if (timer.remainingLength <= Duration.ZERO) {
                timer.copy(remainingLength = timer.totalLength)
            } else {
                timer
            }
        val resumedTimer = base.started()
        repository.upsertTimer(resumedTimer)
        com.vayunmathur.clock.ui.components.sendTimerNotification(
            context,
            resumedTimer,
            true,
        )
    }

    private suspend fun cancelTimer(
        context: Context,
        repository: ClockRepository,
        timer: Timer,
    ) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val am = context.getSystemService(AlarmManager::class.java)
        repository.deleteTimer(timer)
        if (am != null) cancelAlarm(context, am, timer)
        nm?.cancel(timer.id.hashCode())
    }

    private suspend fun resetTimer(
        context: Context,
        repository: ClockRepository,
        timer: Timer,
    ) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val am = context.getSystemService(AlarmManager::class.java)
        val resetTimer =
            timer.copy(
                isRunning = false,
                remainingLength = timer.totalLength,
                remainingStartTime = Clock.System.now(),
                remainingStartElapsedRealtime = null,
            )
        repository.upsertTimer(resetTimer)
        if (am != null) cancelAlarm(context, am, timer)
        nm?.cancel(timer.id.hashCode())
    }

    private fun cancelAlarm(
        context: Context,
        am: AlarmManager,
        timer: Timer,
    ) {
        val alarmIntent =
            Intent(context, TimerReceiver::class.java).apply {
                putExtra("timer_id", timer.id)
                putExtra("timer_name", timer.name)
            }
        val pendingAlarm =
            PendingIntent.getBroadcast(
                context,
                timer.id.hashCode(),
                alarmIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
        pendingAlarm?.let {
            am.cancel(it)
            it.cancel()
        }
    }

    /** Notification action names broadcast to this receiver. */
    companion object {
        const val ACTION_PAUSE = "com.vayunmathur.clock.TIMER_PAUSE"
        const val ACTION_RESUME = "com.vayunmathur.clock.TIMER_RESUME"
        const val ACTION_CANCEL = "com.vayunmathur.clock.TIMER_CANCEL"
        const val ACTION_RESET = "com.vayunmathur.clock.TIMER_RESET"
        const val ACTION_REFRESH = "com.vayunmathur.clock.TIMER_REFRESH"
        private const val TAG = "TimerActionReceiver"
        private const val BROADCAST_TIMEOUT_MS = 9_000L
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
