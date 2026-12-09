package com.vayunmathur.clock.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.watchTimerRemainingMillis

/**
 * After a reboot AlarmManager schedules are gone: re-arm the synced alarms
 * from the persisted snapshot and the watch-native timers from their
 * persisted anchors. A timer that expired while the watch was off is
 * marked finished and rung immediately rather than silently lost.
 *
 * An app update or an Android 15 unarchive wipes AlarmManager without
 * firing any boot broadcast (unarchive fires only MY_PACKAGE_REPLACED),
 * so that broadcast takes the same full restore path as a reboot;
 * re-arming overwrites the same PendingIntents rather than duplicating.
 *
 * A timezone or wall-clock change leaves the schedules in place but makes
 * them mean a different local time: each synced alarm is armed as an
 * absolute epoch instant computed in the zone in force when it was armed,
 * so a 07:00 alarm armed in one zone would otherwise ring at 09:00 local
 * after moving two zones east. Re-arm the alarms (only) from the persisted
 * snapshot in the new zone, exactly as the phone's receiver does. Timers
 * are durations armed on the monotonic base (or, after a reboot, for an
 * epoch end the zone does not move), so they are left untouched.
 */
class WearBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Watch experience only: on a phone BootReceiver owns boot restore.
        if (!FormFactor.isWatch(context)) return
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED ||
            intent.action == Intent.ACTION_TIME_CHANGED
        ) {
            rearmAlarms(context)
            return
        }
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val store = WearClockStore.get(context)
        val persisted = store.state.value
        val now = System.currentTimeMillis()
        val (armed, failures) = WatchAlarmScheduler.reconcile(
            context, persisted.snapshot, persisted.armedRecords.map { it.alarmId }, now,
        )
        store.setArming(armed, failures)
        for (timer in persisted.timers) {
            if (!timer.running || timer.finished) continue
            val remaining = watchTimerRemainingMillis(timer, now, SystemClock.elapsedRealtime())
            if (remaining <= 0L) {
                store.upsertTimer(timer.copy(running = false, finished = true, remainingMillis = 0L))
                WatchRingNotifier.show(context, RingKind.TIMER, timer.id, timer.label)
            } else {
                // Re-anchor on the wall base: the pre-boot monotonic anchor
                // is meaningless now, and the scheduler falls back to RTC.
                val reanchored = timer.copy(startElapsedMillis = null)
                store.upsertTimer(reanchored)
                WatchTimerScheduler.schedule(context, reanchored)
            }
        }
    }

    /** Recompute every synced alarm's trigger in the now-current zone and re-arm it. */
    private fun rearmAlarms(context: Context) {
        val store = WearClockStore.get(context)
        val persisted = store.state.value
        val (armed, failures) = WatchAlarmScheduler.reconcile(
            context,
            persisted.snapshot,
            persisted.armedRecords.map { it.alarmId },
            System.currentTimeMillis(),
        )
        store.setArming(armed, failures)
    }
}
