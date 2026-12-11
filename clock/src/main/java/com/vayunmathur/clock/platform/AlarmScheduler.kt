package com.vayunmathur.clock.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import com.vayunmathur.clock.MainActivity
import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.library.log.Log
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.offsetAt
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Schedules, cancels, and snoozes alarms through AlarmManager, carrying ring settings in the broadcast extras. */
object AlarmScheduler {
    /**
     * Whether this alarm fades in, carried in the broadcast so AlarmReceiver can pick a channel
     * without a database read. Absent means zero, which is the fail-safe answer: an alarm we
     * know nothing about gets the insistent ring rather than silently losing it.
     */
    const val EXTRA_GRADUAL_SECONDS = "GRADUAL_SECONDS"
    const val EXTRA_LABEL = "ALARM_LABEL"
    const val EXTRA_RINGTONE_URI = "RINGTONE_URI"
    const val EXTRA_VIBRATE = "VIBRATE"

    /**
     * Marks the intent as the fire of a previously persisted snooze (as opposed to the
     * alarm's regular schedule). [AlarmReceiver] clears the stored snooze when it sees
     * this, so a regular fire does not clear a pending snooze and a snooze fire does.
     */
    const val EXTRA_IS_SNOOZE = "IS_SNOOZE"

    /** Distinct request codes so a snooze never overwrites the alarm's own schedule. */
    internal const val REQUEST_RING = 0
    internal const val REQUEST_SNOOZE = 1

    fun schedule(
        context: Context,
        alarm: Alarm,
    ) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return

        val intent =
            Intent(context, AlarmReceiver::class.java).apply {
                putExtra("ALARM_ID", alarm.id)
                putExtra(EXTRA_GRADUAL_SECONDS, alarm.gradualVolumeSeconds)
                putExtra(EXTRA_LABEL, alarm.name)
                putExtra(EXTRA_RINGTONE_URI, alarm.ringtoneUri)
                putExtra(EXTRA_VIBRATE, alarm.vibrate)
            }

        val pendingIntent =
            PendingIntent.getBroadcast(
                context,
                ringRequestCode(alarm.id),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        // Convert LocalTime to actual milliseconds for today or tomorrow
        val triggerTime = calculateNextTriggerMillis(alarm)

        if (alarm.snoozedUntil == null) {
            cancelSnooze(context, alarmManager, alarm.id)
        }

        // Use setAlarmClock so the user sees the alarm icon in their status bar
        setAlarmClockOrFallback(context, alarmManager, triggerTime, pendingIntent, alarm.id)
    }

    /**
     * [AlarmManager.setAlarmClock] throws [SecurityException] once the user
     * revokes the exact-alarm special access (the first-launch gate cannot
     * stop them). An uncaught throw here crashed the alarm-edit UI actions
     * and aborted BootReceiver's whole reschedule loop. An inexact
     * while-idle alarm loses the status-bar alarm icon but still rings, so
     * degrade instead of failing.
     */
    private fun setAlarmClockOrFallback(
        context: Context,
        alarmManager: AlarmManager,
        triggerMillis: Long,
        pendingIntent: PendingIntent,
        alarmId: Long,
    ) {
        val showIntent =
            PendingIntent.getActivity(
                context,
                alarmId.toInt(),
                Intent(context, MainActivity::class.java).apply {
                    action = AlarmClock.ACTION_SHOW_ALARMS
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        try {
            alarmManager.setAlarmClock(
                AlarmManager.AlarmClockInfo(triggerMillis, showIntent),
                pendingIntent,
            )
        } catch (e: SecurityException) {
            Log.error(TAG, "Alarm $alarmId: exact alarm denied; falling back to inexact", e)
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
        }
    }

    fun cancel(
        context: Context,
        alarm: Alarm,
    ) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        cancelRing(context, alarmManager, alarm.id)
        cancelSnooze(context, alarmManager, alarm.id)
    }

    /**
     * Drops only the armed snooze PendingIntent for [alarmId], leaving the
     * ring schedule untouched. For edit paths that clear `snoozedUntil` in
     * the database but do not (re)schedule the ring — a disabled alarm being
     * edited has no ring to re-arm, so [schedule]'s matching guard cannot
     * cover it.
     */
    fun cancelPendingSnooze(
        context: Context,
        alarmId: Long,
    ) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        cancelSnooze(context, alarmManager, alarmId)
    }

    /**
     * Arms the snoozed ring as its own AlarmManager entry, on a distinct request
     * code so it cannot clobber the alarm's recurring schedule, and persists it
     * so [BootReceiver] can re-arm it after a reboot.
     */
    suspend fun scheduleSnooze(
        context: Context,
        repository: ClockRepository,
        alarm: Alarm,
        snoozeMinutes: Int,
    ): Long {
        val triggerMillis =
            Clock.System
                .now()
                .plus(
                    snoozeMinutes.coerceAtLeast(1).minutes,
                ).toEpochMilliseconds()
        scheduleSnoozeAt(context, repository, alarm, triggerMillis)
        return triggerMillis
    }

    /**
     * Arms the snoozed ring for an exact [triggerMillis]. [BootReceiver] uses
     * this with the persisted `snoozedUntil`: going through [scheduleSnooze]
     * would first truncate the remaining time to whole minutes, ringing up
     * to 59 seconds early.
     */
    suspend fun scheduleSnoozeAt(
        context: Context,
        repository: ClockRepository,
        alarm: Alarm,
        triggerMillis: Long,
    ) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val intent =
            Intent(context, AlarmReceiver::class.java).apply {
                putExtra("ALARM_ID", alarm.id)
                putExtra(EXTRA_IS_SNOOZE, true)
                // Snooze builds its own intent rather than going through schedule(), so it has
                // to carry these itself or the snoozed alarm would ring with the wrong settings.
                putExtra(EXTRA_GRADUAL_SECONDS, alarm.gradualVolumeSeconds)
                putExtra(EXTRA_LABEL, alarm.name)
                putExtra(EXTRA_RINGTONE_URI, alarm.ringtoneUri)
                putExtra(EXTRA_VIBRATE, alarm.vibrate)
            }
        val pendingIntent =
            PendingIntent.getBroadcast(
                context,
                snoozeRequestCode(alarm.id),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        setAlarmClockOrFallback(context, alarmManager, triggerMillis, pendingIntent, alarm.id)
        // Update only snoozedUntil rather than upserting a potentially stale Alarm
        // copy: AlarmReceiver disables a fired one-shot alarm concurrently with
        // AlarmActivity loading it, so a full upsert can clobber enabled=false.
        repository.updateAlarmSnoozedUntil(
            alarm.id,
            Instant.fromEpochMilliseconds(triggerMillis),
        )
    }

    /** Drops the persisted snooze without touching the alarm's own schedule. */
    suspend fun clearSnooze(
        context: Context,
        repository: ClockRepository,
        alarm: Alarm,
    ) {
        context.getSystemService(AlarmManager::class.java)?.let {
            cancelSnooze(context, it, alarm.id)
        }
        if (alarm.snoozedUntil != null) {
            repository.updateAlarmSnoozedUntil(alarm.id, null)
        }
    }

    /** Drops any armed and persisted snooze for [alarmId] without touching its regular schedule. */
    suspend fun clearSnooze(
        context: Context,
        repository: ClockRepository,
        alarmId: Long,
    ) {
        context.getSystemService(AlarmManager::class.java)?.let {
            cancelSnooze(context, it, alarmId)
        }
        repository.updateAlarmSnoozedUntil(alarmId, null)
    }

    internal fun ringRequestCode(alarmId: Long): Int = alarmId.toInt() * 2 + REQUEST_RING

    internal fun snoozeRequestCode(alarmId: Long): Int = alarmId.toInt() * 2 + REQUEST_SNOOZE

    private fun cancelRing(
        context: Context,
        alarmManager: AlarmManager,
        alarmId: Long,
    ) {
        val intent = Intent(context, AlarmReceiver::class.java)
        val pendingIntent =
            PendingIntent.getBroadcast(
                context,
                ringRequestCode(alarmId),
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
        pendingIntent?.let {
            alarmManager.cancel(it)
            it.cancel()
        }
    }

    private fun cancelSnooze(
        context: Context,
        alarmManager: AlarmManager,
        alarmId: Long,
    ) {
        val intent = Intent(context, AlarmReceiver::class.java)
        val pendingIntent =
            PendingIntent.getBroadcast(
                context,
                snoozeRequestCode(alarmId),
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
        pendingIntent?.let {
            alarmManager.cancel(it)
            it.cancel()
        }
    }

    fun calculateNextTriggerMillis(alarm: Alarm): Long =
        calculateNextTriggerMillis(alarm, Clock.System.now(), TimeZone.currentSystemDefault())

    /**
     * Next fire instant for [alarm] at or after [now] in [timeZone].
     *
     * Day stepping is calendar-based (next local date at the same wall-clock
     * time), never a fixed 24h duration: adding 24h to an instant lands an
     * hour late across the spring DST transition and an hour early across
     * the autumn one, and also shifts the weekday the repeat mask is tested
     * against near midnight. [LocalDateTime.toInstant] resolves a wall time
     * inside a DST gap forward and an overlap to the earlier offset.
     *
     * The overlap needs the second pass as well: on the fall-back day a
     * wall time happens twice, so when "now" is already inside the second
     * pass (the earlier-offset instant is past but the later-offset one is
     * still ahead) the alarm fires at that second occurrence today, not
     * tomorrow or on its next repeat day.
     */
    internal fun calculateNextTriggerMillis(
        alarm: Alarm,
        now: Instant,
        timeZone: TimeZone,
    ): Long {
        val today = now.toLocalDateTime(timeZone).date

        // Scan today through a week out (8 dates: a weekday-only alarm whose
        // time already passed today legitimately fires 7 days from today).
        for (dayOffset in 0..DAYS_IN_WEEK) {
            val candidate = LocalDateTime(today.plus(dayOffset, DateTimeUnit.DAY), alarm.time)

            if (alarm.days != 0) {
                // Map kotlinx DayOfWeek (Mon=1...Sun=7) to the bitmask (Sun=0...Sat=6)
                val dayOfWeek = candidate.dayOfWeek
                val bit = if (dayOfWeek == DayOfWeek.SUNDAY) 0 else dayOfWeek.isoDayNumber
                if ((alarm.days and (1 shl bit)) == 0) continue
            }

            for (occurrence in candidate.occurrences(timeZone)) {
                if (occurrence > now) return occurrence.toEpochMilliseconds()
            }
        }

        // Fallback (unreachable for masks with any of bits 0..6 set)
        return LocalDateTime(today.plus(DAYS_IN_WEEK + 1, DateTimeUnit.DAY), alarm.time)
            .toInstant(timeZone)
            .toEpochMilliseconds()
    }

    /**
     * The instant(s) this wall time occurs on its date in [timeZone]: one,
     * except on a fall-back overlap day where it occurs twice — the
     * earlier-offset instant [LocalDateTime.toInstant] resolves to, plus
     * the same wall time under the later offset when that is genuinely a
     * second occurrence of this local time.
     */
    private fun LocalDateTime.occurrences(timeZone: TimeZone): List<Instant> {
        val first = toInstant(timeZone)
        // The offset in force a day later is the post-transition one on an
        // overlap day (transitions do not recur within a day), so it names
        // the second pass. The local-time round-trip rejects lookalikes:
        // gap resolutions, and dates whose next day merely has a new offset.
        val laterOffset = timeZone.offsetAt(first.plus(1.days))
        if (laterOffset == timeZone.offsetAt(first)) return listOf(first)
        val second = toInstant(laterOffset)
        return if (second > first && second.toLocalDateTime(timeZone) == this) {
            listOf(first, second)
        } else {
            listOf(first)
        }
    }

    private const val DAYS_IN_WEEK = 7
    private const val TAG = "AlarmScheduler"
}
