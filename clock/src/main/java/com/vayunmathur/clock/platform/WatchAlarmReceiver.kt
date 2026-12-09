package com.vayunmathur.clock.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.ArmAttempt
import com.vayunmathur.clock.domain.ArmFailureRecord
import com.vayunmathur.clock.sync.WearLinkBridge

/**
 * A watch-armed alarm fired. Recurring alarms are re-armed for their next
 * occurrence before ringing (so a dismissed ring never loses tomorrow's);
 * one-shot alarms drop their arming proof and record themselves as fired for
 * the current snapshot generation so reboot/time changes/re-arm never
 * phantom-arm them for tomorrow. Snooze fires clear the spent snooze record
 * while leaving any regular schedule proof untouched.
 */
class WatchAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alarmId = intent.getLongExtra(WatchAlarmScheduler.EXTRA_ALARM_ID, -1L)
        if (alarmId < 0L) return
        val label = intent.getStringExtra(WatchAlarmScheduler.EXTRA_LABEL).orEmpty()
        val isSnooze = intent.getBooleanExtra(WatchAlarmScheduler.EXTRA_IS_SNOOZE, false)
        val store = WearClockStore.get(context)
        val initialAlarm = store.state.value.snapshot.alarms.firstOrNull { it.alarmId == alarmId }
        val vibrate = initialAlarm?.vibrate ?: true

        if (isSnooze) {
            store.update { persisted ->
                persisted.copy(
                    armedSnoozes = persisted.armedSnoozes.filterNot { it.alarmId == alarmId },
                )
            }
            store.requestTileUpdate()
            WearLinkBridge.publishWatchState(context)
        } else {
            val rescheduleAttempt =
                if (initialAlarm != null && initialAlarm.enabled && initialAlarm.daysMask != 0) {
                    WatchAlarmScheduler.schedule(context, initialAlarm, System.currentTimeMillis())
                } else {
                    null
                }
            var armingChanged = false
            store.update { persisted ->
                val alarm = persisted.snapshot.alarms.firstOrNull { it.alarmId == alarmId }
                    ?: return@update persisted
                armingChanged = true
                when {
                    rescheduleAttempt is ArmAttempt.Armed && alarm.enabled && alarm.daysMask != 0 ->
                        persisted.copy(
                            armedRecords = persisted.armedRecords.filterNot { it.alarmId == alarmId } +
                                rescheduleAttempt.record.copy(
                                    snapshotGeneration = persisted.snapshot.generatedAtMillis,
                                ),
                            armFailures = persisted.armFailures.filterNot { it.alarmId == alarmId },
                        )
                    rescheduleAttempt is ArmAttempt.Failed && alarm.enabled && alarm.daysMask != 0 ->
                        persisted.copy(
                            armedRecords = persisted.armedRecords.filterNot { it.alarmId == alarmId },
                            armFailures = persisted.armFailures.filterNot { it.alarmId == alarmId } +
                                ArmFailureRecord(alarmId, rescheduleAttempt.reason),
                        )
                    alarm.daysMask == 0 -> {
                        val gen = persisted.snapshot.generatedAtMillis
                        val nextFired = if (persisted.firedOneShotSnapshotGeneration == gen) {
                            persisted.firedOneShotAlarmIds + alarmId
                        } else {
                            setOf(alarmId)
                        }
                        persisted.copy(
                            armedRecords = persisted.armedRecords.filterNot { it.alarmId == alarmId },
                            armFailures = persisted.armFailures.filterNot { it.alarmId == alarmId },
                            firedOneShotSnapshotGeneration = gen,
                            firedOneShotAlarmIds = nextFired,
                        )
                    }
                    else ->
                        persisted.copy(
                            armedRecords = persisted.armedRecords.filterNot { it.alarmId == alarmId },
                            armFailures = persisted.armFailures.filterNot { it.alarmId == alarmId },
                        )
                }
            }
            if (armingChanged) {
                store.requestTileUpdate()
                WearLinkBridge.publishWatchState(context)
            }
        }
        WatchRingNotifier.show(context, RingKind.ALARM, alarmId, label, vibrate = vibrate)
    }
}
