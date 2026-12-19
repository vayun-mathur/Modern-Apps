package com.vayunmathur.clock.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.vayunmathur.clock.domain.ArmAttempt
import com.vayunmathur.clock.domain.ArmFailureRecord
import com.vayunmathur.clock.domain.ArmedAlarmRecord
import com.vayunmathur.clock.domain.ArmedSnoozeRecord
import com.vayunmathur.clock.domain.DisplayOnlyReason
import com.vayunmathur.clock.ui.WearAlarmActivity
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.clock.WearClockAlarm
import com.vayunmathur.library.wearlink.clock.WearClockSnapshot
import com.vayunmathur.library.wearlink.clock.nextWearAlarmTriggerMillis
import kotlinx.datetime.TimeZone

/** Outcome of reconciling watch alarms + active snoozes against [AlarmManager]. */
data class WatchAlarmReconcileResult(
    val armed: List<ArmedAlarmRecord>,
    val failures: List<ArmFailureRecord>,
    val armedSnoozes: List<ArmedSnoozeRecord>,
)

/**
 * Arms synced alarms with the *watch's own* AlarmManager. An alarm counts
 * as armed only when one of these calls returned without throwing; the
 * [ArmedAlarmRecord] written then is the proof the UI renders from.
 */
object WatchAlarmScheduler {
    private const val TAG = "WatchAlarmScheduler"
    private const val MILLIS_PER_MINUTE = 60_000L
    const val EXTRA_ALARM_ID = "alarm_id"
    const val EXTRA_LABEL = "alarm_label"
    const val EXTRA_IS_SNOOZE = "is_snooze"

    /** Whether the watch may schedule exact alarms right now (API 31+ gate). */
    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val manager = context.getSystemService(AlarmManager::class.java) ?: return false
        return manager.canScheduleExactAlarms()
    }

    /** Arm [alarm]'s next occurrence from [nowMillis]; never throws. */
    fun schedule(
        context: Context,
        alarm: WearClockAlarm,
        nowMillis: Long,
    ): ArmAttempt {
        val trigger =
            nextWearAlarmTriggerMillis(
                alarm.hour,
                alarm.minute,
                alarm.daysMask,
                nowMillis,
                TimeZone.currentSystemDefault(),
            ) ?: return ArmAttempt.Failed(DisplayOnlyReason.SCHEDULING_FAILED)
        return scheduleAt(context, alarm.alarmId, alarm.label, trigger, isSnooze = false)
    }

    /** Arm a one-off snooze ring for [alarmId] in [snoozeMinutes]. */
    fun scheduleSnooze(
        context: Context,
        alarmId: Long,
        label: String,
        snoozeMinutes: Int,
        nowMillis: Long,
    ): ArmAttempt =
        scheduleAt(
            context,
            alarmId,
            label,
            nowMillis + snoozeMinutes.coerceAtLeast(1) * MILLIS_PER_MINUTE,
            isSnooze = true,
        )

    /** Arm one explicit trigger; exact first, inexact while-idle fallback, failure last. */
    fun scheduleAt(
        context: Context,
        alarmId: Long,
        label: String,
        triggerMillis: Long,
        isSnooze: Boolean,
    ): ArmAttempt {
        val manager =
            context.getSystemService(AlarmManager::class.java)
                ?: return ArmAttempt.Failed(DisplayOnlyReason.SCHEDULING_FAILED)
        val pending =
            ringPendingIntent(context, alarmId, label, isSnooze, create = true)
                ?: return ArmAttempt.Failed(DisplayOnlyReason.SCHEDULING_FAILED)
        if (canScheduleExact(context)) {
            try {
                val show =
                    PendingIntent.getActivity(
                        context,
                        alarmId.toInt(),
                        Intent(context, WearAlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                manager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerMillis, show), pending)
                return ArmAttempt.Armed(ArmedAlarmRecord(alarmId, triggerMillis, exact = true))
            } catch (e: SecurityException) {
                Log.status(TAG, "exact arm for alarm $alarmId denied, falling back: ${e.message}")
            }
        }
        return try {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pending)
            ArmAttempt.Armed(ArmedAlarmRecord(alarmId, triggerMillis, exact = false))
        } catch (e: SecurityException) {
            Log.status(TAG, "inexact arm for alarm $alarmId denied: ${e.message}")
            ArmAttempt.Failed(DisplayOnlyReason.SCHEDULING_FAILED)
        }
    }

    /** Cancel only the regular (non-snooze) schedule for [alarmId]. */
    fun cancelRegular(
        context: Context,
        alarmId: Long,
    ) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        ringPendingIntent(context, alarmId, "", isSnooze = false, create = false)?.let {
            manager.cancel(it)
            it.cancel()
        }
    }

    /** Cancel only the snooze schedule for [alarmId]. */
    fun cancelSnooze(
        context: Context,
        alarmId: Long,
    ) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        ringPendingIntent(context, alarmId, "", isSnooze = true, create = false)?.let {
            manager.cancel(it)
            it.cancel()
        }
    }

    /** Cancel ring + snooze schedules for [alarmId]. */
    fun cancel(
        context: Context,
        alarmId: Long,
    ) {
        cancelRegular(context, alarmId)
        cancelSnooze(context, alarmId)
    }

    /**
     * Reconcile AlarmManager with [snapshot]:
     * - Cancel removed alarms (both regular and snooze).
     * - Preserve active snoozes unless the alarm was deleted, its time/days
     *   changed, or the snooze already expired (a one-shot alarm transitioning
     *   to `enabled = false` after firing does NOT cancel its active snooze).
     *   When [rearmSnoozes] is true (e.g. after reboot), re-arm surviving snoozes.
     * - Skip one-shot alarms in [firedOneShotIds] so reboot/time changes/re-arm
     *   never phantom-arm an already-fired one-shot alarm for tomorrow.
     * - Arm every remaining enabled alarm and cancel disabled regular schedules.
     */
    fun reconcile(
        context: Context,
        snapshot: WearClockSnapshot,
        previouslyArmedIds: Collection<Long>,
        nowMillis: Long,
        activeSnoozes: List<ArmedSnoozeRecord> = emptyList(),
        firedOneShotIds: Set<Long> = emptySet(),
        rearmSnoozes: Boolean = false,
    ): WatchAlarmReconcileResult {
        val alarmById = snapshot.alarms.associateBy { it.alarmId }
        for (removedId in previouslyArmedIds - alarmById.keys) {
            cancel(context, removedId)
        }
        val survivingSnoozes =
            reconcileSnoozes(
                context = context,
                alarmById = alarmById,
                activeSnoozes = activeSnoozes,
                nowMillis = nowMillis,
                rearmSnoozes = rearmSnoozes,
            )
        val (armed, failures) =
            reconcileAlarms(
                context = context,
                snapshot = snapshot,
                firedOneShotIds = firedOneShotIds,
                nowMillis = nowMillis,
            )
        return WatchAlarmReconcileResult(armed, failures, survivingSnoozes)
    }

    private fun reconcileSnoozes(
        context: Context,
        alarmById: Map<Long, WearClockAlarm>,
        activeSnoozes: List<ArmedSnoozeRecord>,
        nowMillis: Long,
        rearmSnoozes: Boolean,
    ): List<ArmedSnoozeRecord> {
        val surviving = mutableListOf<ArmedSnoozeRecord>()
        for (snooze in activeSnoozes) {
            val alarm = alarmById[snooze.alarmId]
            val scheduleChanged =
                alarm == null ||
                    alarm.hour != snooze.hour ||
                    alarm.minute != snooze.minute ||
                    alarm.daysMask != snooze.daysMask
            if (scheduleChanged || snooze.triggerMillis <= nowMillis) {
                cancelSnooze(context, snooze.alarmId)
            } else if (rearmSnoozes) {
                val attempt =
                    scheduleAt(
                        context,
                        snooze.alarmId,
                        snooze.label,
                        snooze.triggerMillis,
                        isSnooze = true,
                    )
                if (attempt is ArmAttempt.Armed) {
                    surviving += snooze.copy(exact = attempt.record.exact)
                }
            } else {
                surviving += snooze
            }
        }
        return surviving
    }

    private fun reconcileAlarms(
        context: Context,
        snapshot: WearClockSnapshot,
        firedOneShotIds: Set<Long>,
        nowMillis: Long,
    ): Pair<List<ArmedAlarmRecord>, List<ArmFailureRecord>> {
        val armed = mutableListOf<ArmedAlarmRecord>()
        val failures = mutableListOf<ArmFailureRecord>()
        for (alarm in snapshot.alarms) {
            val skip = !alarm.enabled || (alarm.daysMask == 0 && alarm.alarmId in firedOneShotIds)
            if (skip) {
                cancelRegular(context, alarm.alarmId)
                continue
            }
            when (val attempt = schedule(context, alarm, nowMillis)) {
                is ArmAttempt.Armed ->
                    armed +=
                        attempt.record.copy(
                            snapshotGeneration = snapshot.generatedAtMillis,
                        )
                is ArmAttempt.Failed -> failures += ArmFailureRecord(alarm.alarmId, attempt.reason)
            }
        }
        return armed to failures
    }

    private fun ringPendingIntent(
        context: Context,
        alarmId: Long,
        label: String,
        isSnooze: Boolean,
        create: Boolean,
    ): PendingIntent? {
        val intent =
            Intent(context, WatchAlarmReceiver::class.java).apply {
                putExtra(EXTRA_ALARM_ID, alarmId)
                putExtra(EXTRA_LABEL, label)
                putExtra(EXTRA_IS_SNOOZE, isSnooze)
            }
        val code = alarmId.toInt() * 2 + if (isSnooze) 1 else 0
        return PendingIntent.getBroadcast(
            context,
            code,
            intent,
            if (create) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            },
        )
    }
}
