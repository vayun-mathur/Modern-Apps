package com.vayunmathur.todo.domain

import com.vayunmathur.todo.data.Todo
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** Reminder times relative to a due value. All-day tasks remind at [ALL_DAY_TIME]. */
object Reminders {
    val ALL_DAY_TIME = LocalTime(9, 0)
    private const val MINUTE_MS = 60_000L
    private const val DAY_MS = 86_400_000L
    private const val MAX_OCCURRENCES = 400

    /** How long before the due moment a reminder fires. */
    enum class Offset(val minutes: Long) {
        AT_DUE(0), MINUTES_10(10), HOUR_1(60), DAY_1(24 * 60)
    }

    /** Offsets that make sense for the due kind: minutes-before an all-day task is meaningless. */
    fun offsetsFor(allDay: Boolean): List<Offset> =
        if (allDay) listOf(Offset.AT_DUE, Offset.DAY_1) else Offset.entries

    fun at(dueAt: Long, allDay: Boolean, offset: Offset, zone: TimeZone): Long {
        if (!allDay) {
            if (offset == Offset.DAY_1) {
                val day = DueDates.localDate(dueAt, zone).minus(1, DateTimeUnit.DAY)
                return DueDates.at(day, DueDates.localTime(dueAt, zone), zone)
            }
            return dueAt - offset.minutes * MINUTE_MS
        }
        val date = DueDates.localDate(dueAt, zone)
        val day = if (offset == Offset.DAY_1) date.minus(1, DateTimeUnit.DAY) else date
        val base = DueDates.at(day, ALL_DAY_TIME, zone)
        return if (offset == Offset.DAY_1) base else base - offset.minutes * MINUTE_MS
    }

    /**
     * [reminderAt] moved along with a due-date change from [oldDueAt] to [newDueAt], so the
     * reminder keeps the same lead before the due moment (preserving wall-clock time across DST
     * for all-day tasks and day-aligned leads). Clearing the due date, or setting the first one,
     * leaves the reminder alone — the editor's due-date sheet behaves the same.
     */
    fun shifted(
        reminderAt: Long?,
        oldDueAt: Long?,
        newDueAt: Long?,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        allDay: Boolean = false,
    ): Long? {
        if (reminderAt == null || oldDueAt == null || newDueAt == null) return reminderAt
        val oldDueDate = DueDates.localDate(oldDueAt, zone)
        val newDueDate = DueDates.localDate(newDueAt, zone)
        val remDate = DueDates.localDate(reminderAt, zone)
        val remTime = DueDates.localTime(reminderAt, zone)
        val dayDelta = oldDueDate.daysUntil(remDate)
        val dayAligned = allDay || (dayDelta != 0 && remTime == DueDates.localTime(oldDueAt, zone))
        return if (dayAligned) {
            DueDates.at(newDueDate.plus(dayDelta, DateTimeUnit.DAY), remTime, zone)
        } else {
            reminderAt + (newDueAt - oldDueAt)
        }
    }

    /**
     * When [todo]'s reminder should next go off, or null for never. A one-time reminder fires
     * once at its `reminderAt`. A repeating task keeps the same lead before every later
     * occurrence, so a daily task left unchecked still reminds tomorrow instead of going quiet.
     */
    fun nextFire(todo: Todo, now: Long, zone: TimeZone): Long? {
        val reminderAt = todo.reminderAt ?: return null
        if (todo.done || todo.deleted) return null
        if (reminderAt > now) return reminderAt
        val dueAt = todo.dueAt
        val recurrence = Recurrence.parse(todo.recurrence)
        if (dueAt == null || recurrence == null || recurrence is Recurrence.AfterCompletion) return null
        val lead = dueAt - reminderAt
        val dueDate = DueDates.localDate(dueAt, zone)
        val time = DueDates.localTime(dueAt, zone)
        val remDate = DueDates.localDate(reminderAt, zone)
        val remTime = DueDates.localTime(reminderAt, zone)
        val dayDelta = dueDate.daysUntil(remDate)
        val dayAligned = todo.dueAllDay || (dayDelta != 0 && remTime == time)
        // Jump close to now first so a long-overdue task doesn't walk every missed occurrence.
        val leadDays = (lead / DAY_MS).coerceAtLeast(0).toInt()
        val floor = DueDates.localDate(now, zone).minus(leadDays + 2, DateTimeUnit.DAY)
        var date = recurrence.nextDate(dueDate, floor)
        repeat(MAX_OCCURRENCES) {
            val fireAt = if (dayAligned) {
                DueDates.at(date.plus(dayDelta, DateTimeUnit.DAY), remTime, zone)
            } else {
                DueDates.at(date, time, zone) - lead
            }
            if (fireAt > now) return fireAt
            date = recurrence.nextDate(dueDate, date)
        }
        return null
    }
}
