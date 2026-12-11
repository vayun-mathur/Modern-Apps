package com.vayunmathur.clock.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.clock.data.WearClockPersisted
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.ArmAttempt
import com.vayunmathur.clock.domain.ArmFailureRecord
import com.vayunmathur.clock.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.clock.WearClockAlarm

/**
 * A watch-armed alarm fired. Recurring alarms are re-armed for their next
 * occurrence before ringing (so a dismissed ring never loses tomorrow's);
 * one-shot alarms drop their arming proof and record themselves as fired for
 * the current snapshot generation so reboot/time changes/re-arm never
 * phantom-arm them for tomorrow. Snooze fires clear the spent snooze record
 * while leaving any regular schedule proof untouched.
 */
class WatchAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val alarmId = intent.getLongExtra(WatchAlarmScheduler.EXTRA_ALARM_ID, -1L)
        if (alarmId < 0L) return
        val label = intent.getStringExtra(WatchAlarmScheduler.EXTRA_LABEL).orEmpty()
        val isSnooze = intent.getBooleanExtra(WatchAlarmScheduler.EXTRA_IS_SNOOZE, false)
        val store = WearClockStore.get(context)
        val initialAlarm =
            store.state.value.snapshot.alarms
                .firstOrNull { it.alarmId == alarmId }
        val vibrate = initialAlarm?.vibrate ?: true

        if (isSnooze) {
            handleSnoozeFired(context, store, alarmId)
        } else {
            handleRegularAlarmFired(context, store, alarmId, initialAlarm)
        }
        WatchRingNotifier.show(context, RingKind.ALARM, alarmId, label, vibrate = vibrate)
    }

    private fun handleSnoozeFired(
        context: Context,
        store: WearClockStore,
        alarmId: Long,
    ) {
        store.update { persisted ->
            persisted.copy(
                armedSnoozes = persisted.armedSnoozes.filterNot { it.alarmId == alarmId },
            )
        }
        store.requestTileUpdate()
        WearLinkBridge.publishWatchState(context)
    }

    private fun handleRegularAlarmFired(
        context: Context,
        store: WearClockStore,
        alarmId: Long,
        initialAlarm: WearClockAlarm?,
    ) {
        val rescheduleAttempt =
            if (initialAlarm != null && initialAlarm.enabled && initialAlarm.daysMask != 0) {
                WatchAlarmScheduler.schedule(context, initialAlarm, System.currentTimeMillis())
            } else {
                null
            }
        var armingChanged = false
        store.update { persisted ->
            val alarm =
                persisted.snapshot.alarms.firstOrNull { it.alarmId == alarmId }
                    ?: return@update persisted
            armingChanged = true
            applyPostFireUpdate(persisted, alarm, rescheduleAttempt)
        }
        if (armingChanged) {
            store.requestTileUpdate()
            WearLinkBridge.publishWatchState(context)
        }
    }

    private fun applyPostFireUpdate(
        persisted: WearClockPersisted,
        alarm: WearClockAlarm,
        rescheduleAttempt: ArmAttempt?,
    ): WearClockPersisted {
        val alarmId = alarm.alarmId
        val remainingArmed = persisted.armedRecords.filterNot { it.alarmId == alarmId }
        val remainingFailures = persisted.armFailures.filterNot { it.alarmId == alarmId }
        val isRecurring = alarm.enabled && alarm.daysMask != 0
        return when {
            isRecurring && rescheduleAttempt is ArmAttempt.Armed ->
                persisted.copy(
                    armedRecords =
                        remainingArmed +
                            rescheduleAttempt.record.copy(
                                snapshotGeneration = persisted.snapshot.generatedAtMillis,
                            ),
                    armFailures = remainingFailures,
                )
            isRecurring && rescheduleAttempt is ArmAttempt.Failed ->
                persisted.copy(
                    armedRecords = remainingArmed,
                    armFailures =
                        remainingFailures +
                            ArmFailureRecord(alarmId, rescheduleAttempt.reason),
                )
            alarm.daysMask == 0 -> recordFiredOneShot(persisted, alarmId, remainingArmed, remainingFailures)
            else -> persisted.copy(armedRecords = remainingArmed, armFailures = remainingFailures)
        }
    }

    private fun recordFiredOneShot(
        persisted: WearClockPersisted,
        alarmId: Long,
        remainingArmed: List<com.vayunmathur.clock.domain.ArmedAlarmRecord>,
        remainingFailures: List<ArmFailureRecord>,
    ): WearClockPersisted {
        val gen = persisted.snapshot.generatedAtMillis
        val nextFired =
            if (persisted.firedOneShotSnapshotGeneration == gen) {
                persisted.firedOneShotAlarmIds + alarmId
            } else {
                setOf(alarmId)
            }
        return persisted.copy(
            armedRecords = remainingArmed,
            armFailures = remainingFailures,
            firedOneShotSnapshotGeneration = gen,
            firedOneShotAlarmIds = nextFired,
        )
    }
}
