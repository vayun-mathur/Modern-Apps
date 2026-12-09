package com.vayunmathur.clock.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.ui.components.sendTimerNotification
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration

/**
 * Re-arms every enabled alarm whenever the instants AlarmManager holds stop
 * meaning what the database says: after a reboot (AlarmManager is wiped),
 * and after the timezone or the wall clock changes (AlarmManager entries are
 * absolute epoch millis, so a 07:00 alarm computed in the old zone would
 * otherwise fire at 07:00-old-zone in the new one). An app update or an
 * Android 15 unarchive also wipes AlarmManager without firing any boot
 * broadcast (unarchive fires only MY_PACKAGE_REPLACED), so that broadcast
 * re-arms the same way. Re-arming is idempotent: every schedule goes
 * through the same PendingIntent request code with FLAG_UPDATE_CURRENT,
 * so a replace pass overwrites rather than duplicates. Timers are durations
 * measured on the dual (prefer-monotonic) base in `restoreTimers`, so a
 * zone/wall change does not move their end either; that pass exists for
 * reboot, where AlarmManager is wiped and the monotonic base resets.
 */
class BootReceiver : BroadcastReceiver() {
    // Broad catch is deliberate: onReceive must not throw, and Room throws
    // undocumented RuntimeExceptions (not just SQLiteException).
    @Suppress("TooGenericExceptionCaught")
    override fun onReceive(context: Context, intent: Intent) {
        // Phone experience only: on a watch WearBootReceiver owns boot restore.
        if (FormFactor.isWatch(context)) return
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            "android.intent.action.QUICKBOOT_POWERON" -> {
                val repository = ClockRepository.get(context)
                val pendingResult = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        val now = Clock.System.now()
                        val (rings, snoozes) = rescheduleAlarms(context, repository, now)
                        val (timersRearmed, timersCompleted) =
                            restoreTimers(context, repository, now, intent.action)
                        Log.status(
                            TAG,
                            "${intent.action}: rescheduled $rings alarm(s) and $snoozes snooze(s); " +
                                "rearmed $timersRearmed timer(s), completed $timersCompleted",
                        )
                    } catch (e: Exception) {
                        // Not expected at either action: ClockRepository is built with
                        // useDeviceProtectedStorage = true precisely so the alarm database is
                        // readable while the device is still locked. A failure here means no
                        // alarm survives the reboot.
                        Log.error(TAG, "${intent.action}: could not reschedule alarms", e)
                    } finally {
                        pendingResult?.finish()
                    }
                }
            }
        }
    }

    private suspend fun rescheduleAlarms(
        context: Context,
        repository: ClockRepository,
        now: kotlin.time.Instant,
    ): Pair<Int, Int> {
        var rings = 0
        var snoozes = 0
        repository.getAllAlarms().filter { it.enabled }.forEach { alarm ->
            AlarmScheduler.schedule(context, alarm)
            rings++
            // Snoozes live in AlarmManager, which does not survive a reboot; the
            // trigger time is persisted on the alarm, so re-arm those still in the
            // future. Spent ones just clear.
            val snoozedUntil = alarm.snoozedUntil
            if (snoozedUntil != null) {
                if (snoozedUntil > now) {
                    // Re-arm for the persisted instant itself: recomputing from whole
                    // minutes would ring up to 59 seconds early.
                    AlarmScheduler.scheduleSnoozeAt(
                        context,
                        repository,
                        alarm,
                        snoozedUntil.toEpochMilliseconds(),
                    )
                    snoozes++
                } else {
                    repository.upsertAlarm(alarm.copy(snoozedUntil = null))
                }
            }
        }
        return rings to snoozes
    }

    private suspend fun restoreTimers(
        context: Context,
        repository: ClockRepository,
        now: kotlin.time.Instant,
        action: String?,
    ): Pair<Int, Int> {
        // Running timers are AlarmManager entries too, so a reboot kills them exactly
        // like alarms; nothing else ever re-armed them, and the row would sit at
        // isRunning=true counting into negative time with no finish notification.
        // Re-arm those still in the future and complete those that expired while the
        // device was off. (On a timezone/clock change this same pass is a no-op
        // repost: a timer's end is a duration from a stored instant, which neither
        // change moves.)
        var timersRearmed = 0
        var timersCompleted = 0
        repository.getAllTimers().filter { it.isRunning }.forEach { timer ->
            // One bad timer must not take the others down with it.
            runCatching {
                val monoNowMs = DualTimeBase.elapsedRealtimeMs()
                // Dual base: monotonic when the anchor survived (a timezone /
                // wall change does not reboot the monotonic clock), wall after
                // a reboot (where the powered-off span should count).
                val remaining = timerRemaining(timer, now, monoNowMs)
                if (remaining > Duration.ZERO) {
                    // Re-anchor both bases at the restore moment with the
                    // banked remaining, so a stale pre-reboot monotonic anchor
                    // does not leave every future read on the wall base.
                    val rebased = timer.copy(
                        remainingLength = remaining,
                        remainingStartTime = now,
                        remainingStartElapsedRealtime = monoNowMs,
                    )
                    repository.upsertTimer(rebased)
                    sendTimerNotification(context, rebased, true)
                    timersRearmed++
                } else {
                    repository.upsertTimer(
                        timer.copy(
                            isRunning = false,
                            remainingLength = Duration.ZERO,
                            remainingStartTime = now,
                            remainingStartElapsedRealtime = null,
                        )
                    )
                    // TimerReceiver posts the "time's up" notification and re-writes
                    // the completed row. It is not direct-boot aware, so at
                    // LOCKED_BOOT_COMPLETED this broadcast may go nowhere; the
                    // completed row above is what the timer list then shows.
                    context.sendBroadcast(
                        Intent(context, TimerReceiver::class.java).apply {
                            putExtra("timer_id", timer.id)
                            putExtra("timer_name", timer.name)
                        }
                    )
                    timersCompleted++
                }
            }.onFailure {
                Log.error(TAG, "Timer ${timer.id}: could not restore after $action", it)
            }
        }
        return timersRearmed to timersCompleted
    }

    private companion object {
        const val TAG = "ClockBootReceiver"
    }
}
