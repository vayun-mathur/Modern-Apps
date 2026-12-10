package com.vayunmathur.clock.platform

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.rebaseWatchStopwatchAfterBoot
import com.vayunmathur.clock.domain.rebaseWatchTimerAfterBoot
import com.vayunmathur.clock.domain.watchTimerRemainingMillis
import com.vayunmathur.clock.sync.WearLinkBridge

/**
 * After a reboot AlarmManager schedules are gone: re-arm the synced alarms
 * (skipping already-fired one-shot alarms for the persisted snapshot generation),
 * restore pending snoozes, and rebase watch-native timers and the stopwatch
 * strictly on wall-clock delta (`elapsedNowMillis = null`) onto fresh post-boot
 * wall + monotonic anchors. A timer that expired while the watch was off is
 * marked finished and rung immediately rather than silently lost.
 *
 * An app update or an Android 15 unarchive wipes AlarmManager without
 * firing any boot broadcast (unarchive fires only MY_PACKAGE_REPLACED),
 * so that broadcast takes the same full restore path as a reboot;
 * re-arming overwrites the same PendingIntents rather than duplicating.
 *
 * Direct Boot aware: handles both [Intent.ACTION_LOCKED_BOOT_COMPLETED] and
 * [Intent.ACTION_BOOT_COMPLETED] using device-protected storage so alarms and
 * timers survive reboots before first unlock.
 *
 * A timezone or wall-clock change leaves the schedules in place but makes
 * them mean a different local time: re-arm synced alarms in the new zone while
 * preserving active snoozes and skipping fired one-shot alarms.
 */
class WearBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Watch experience only: on a phone BootReceiver owns boot restore.
        if (!FormFactor.isWatch(context)) return
        val store = WearClockStore.get(context)
        store.ensureMigratedIfUnlocked()

        when (intent.action) {
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED -> {
                rearmAlarms(context, store, rearmSnoozes = false)
                WearLinkBridge.publishWatchState(context)
            }
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                val now = System.currentTimeMillis()
                val elapsed = SystemClock.elapsedRealtime()
                rearmAlarms(context, store, rearmSnoozes = true, nowMillis = now)
                rearmTimersInPlace(context, store, now, elapsed)
                WearLinkBridge.publishWatchState(context)
            }
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_BOOT_COMPLETED,
            ACTION_QUICKBOOT_POWERON -> {
                val now = System.currentTimeMillis()
                val postBootElapsed = SystemClock.elapsedRealtime()
                rearmAlarms(context, store, rearmSnoozes = true, nowMillis = now)
                restoreTimersAndStopwatch(context, store, now, postBootElapsed)
                WearLinkBridge.publishWatchState(context)
            }
        }
    }

    /** Recompute every synced alarm's trigger in the now-current zone and re-arm it. */
    private fun rearmAlarms(
        context: Context,
        store: WearClockStore,
        rearmSnoozes: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val persisted = store.state.value
        val firedOneShotIds = persisted.firedOneShotIdsFor(persisted.snapshot.generatedAtMillis)
        val result = WatchAlarmScheduler.reconcile(
            context = context,
            snapshot = persisted.snapshot,
            previouslyArmedIds = persisted.armedRecords.map { it.alarmId },
            nowMillis = nowMillis,
            activeSnoozes = persisted.armedSnoozes,
            firedOneShotIds = firedOneShotIds,
            rearmSnoozes = rearmSnoozes,
        )
        store.setArming(result.armed, result.failures, result.armedSnoozes)
    }

    /** Re-arm running timers without discarding monotonic anchors (app update / exact-alarm grant). */
    private fun rearmTimersInPlace(
        context: Context,
        store: WearClockStore,
        wallNowMillis: Long,
        elapsedNowMillis: Long,
    ) {
        for (timer in store.state.value.timers) {
            if (!timer.running || timer.finished) continue
            val remaining = watchTimerRemainingMillis(timer, wallNowMillis, elapsedNowMillis)
            if (remaining <= 0L) {
                val done = timer.copy(
                    running = false,
                    finished = true,
                    remainingMillis = 0L,
                    startElapsedMillis = null,
                )
                store.upsertTimer(done)
                WatchRingNotifier.show(context, RingKind.TIMER, done.id, done.label, vibrate = true)
            } else {
                WatchTimerScheduler.schedule(context, timer)
            }
        }
    }

    private fun restoreTimersAndStopwatch(
        context: Context,
        store: WearClockStore,
        wallNowMillis: Long,
        postBootElapsedMillis: Long,
    ) {
        val persisted = store.state.value
        for (timer in persisted.timers) {
            if (!timer.running || timer.finished) continue
            val rebased = rebaseWatchTimerAfterBoot(timer, wallNowMillis, postBootElapsedMillis)
            store.upsertTimer(rebased)
            if (rebased.finished) {
                WatchRingNotifier.show(context, RingKind.TIMER, rebased.id, rebased.label, vibrate = true)
            } else {
                WatchTimerScheduler.schedule(context, rebased)
            }
        }
        if (persisted.stopwatch.running) {
            store.setStopwatch(
                rebaseWatchStopwatchAfterBoot(
                    persisted.stopwatch,
                    wallNowMillis,
                    postBootElapsedMillis,
                ),
            )
        }
    }

    private companion object {
        const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
    }
}
