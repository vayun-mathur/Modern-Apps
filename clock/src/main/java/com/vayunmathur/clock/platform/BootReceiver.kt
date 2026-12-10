package com.vayunmathur.clock.platform

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.ui.components.sendTimerNotification
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CancellationException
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
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            "android.intent.action.QUICKBOOT_POWERON" -> {
                val isReboot = intent.action in REBOOT_ACTIONS
                val repository = ClockRepository.get(context)
                val pendingResult = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        val now = Clock.System.now()
                        val (rings, snoozes) = rescheduleAlarms(context, repository, now)
                        val (timersRearmed, timersCompleted) =
                            restoreTimers(context, repository, now, intent.action, isReboot)
                        if (isReboot) {
                            rebaseStopwatchAfterBoot(context, now)
                        }
                        Log.status(
                            TAG,
                            "${intent.action}: rescheduled $rings alarm(s) and $snoozes snooze(s); " +
                                "rearmed $timersRearmed timer(s), completed $timersCompleted",
                        )
                    } catch (e: CancellationException) {
                        throw e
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
        repository.getAllAlarms().forEach { alarm ->
            if (alarm.enabled) {
                AlarmScheduler.schedule(context, alarm)
                rings++
            }
            // Snoozes live in AlarmManager, which does not survive a reboot; the
            // trigger time is persisted on the alarm. Check even when enabled=false
            // because a fired one-shot alarm is disabled on fire while its snooze
            // remains active.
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
                    repository.updateAlarmSnoozedUntil(alarm.id, null)
                }
            }
        }
        return rings to snoozes
    }

    // Broad catch is deliberate: one bad timer must not abort restoring the rest.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun restoreTimers(
        context: Context,
        repository: ClockRepository,
        now: kotlin.time.Instant,
        action: String?,
        isReboot: Boolean,
    ): Pair<Int, Int> {
        // Running timers are AlarmManager entries too, so a reboot kills them exactly
        // like alarms; nothing else ever re-armed them, and the row would sit at
        // isRunning=true counting into negative time with no finish notification.
        // Re-arm those still in the future and complete those that expired while the
        // device was off.
        var timersRearmed = 0
        var timersCompleted = 0
        repository.getAllTimers().filter { it.isRunning }.forEach { timer ->
            // One bad timer must not take the others down with it.
            try {
                val monoNowMs = DualTimeBase.elapsedRealtimeMs()
                // On an actual reboot the pre-boot monotonic anchor is from a dead
                // boot epoch and must NOT be compared against post-boot elapsedRealtime
                // (post-boot uptime can exceed a small pre-boot anchor); pass null so
                // remaining is computed strictly from wall-clock delta across power-off,
                // then re-anchor on the fresh post-boot monotonic clock below.
                val remaining = timerRemaining(timer, now, if (isReboot) null else monoNowMs)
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "Timer ${timer.id}: could not restore after $action", e)
            }
        }
        return timersRearmed to timersCompleted
    }

    /**
     * Rebases a running phone stopwatch onto post-boot wall + monotonic anchors
     * once the user is unlocked (DataStore is credential-encrypted), so a small
     * pre-boot monotonic anchor can never be misinterpreted as same-boot elapsed.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun rebaseStopwatchAfterBoot(context: Context, now: kotlin.time.Instant) {
        val userManager = context.getSystemService(UserManager::class.java)
        if (userManager != null && !userManager.isUserUnlocked) return
        try {
            val ds = DataStoreUtils.getInstance(context)
            val isRunning = ds.getBooleanAwait(StopwatchActionReceiver.KEY_STOPWATCH_RUNNING, false)
            if (!isRunning) return
            val totalMs = ds.getLongAwait(StopwatchActionReceiver.KEY_STOPWATCH_TOTAL) ?: 0L
            val startMs = ds.getLongAwait(StopwatchActionReceiver.KEY_STOPWATCH_START) ?: 0L
            if (startMs <= 0L) return
            val wallNowMs = now.toEpochMilliseconds()
            val monoNowMs = DualTimeBase.elapsedRealtimeMs()
            val banked = DualTimeBase.stopwatchElapsedMs(totalMs, startMs, null, wallNowMs, null)
            ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_TOTAL, banked)
            ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_START, wallNowMs)
            ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_START_MONO, monoNowMs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(TAG, "Could not rebase stopwatch after boot", e)
        }
    }

    private companion object {
        const val TAG = "ClockBootReceiver"
        val REBOOT_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
        )
    }
}
