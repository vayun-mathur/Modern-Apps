package com.vayunmathur.todo.domain

import com.vayunmathur.todo.data.Todo
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

/** Checking a task off. A repeating task rolls forward to its next occurrence instead. */
object Completion {
    /** Last day of February in a non-leap year: month days up to this never clamp. */
    private const val LAST_UNCLAMPED_DAY = 28
    private const val LEAP_DAY = 29

    fun complete(todo: Todo, now: Long, zone: TimeZone): Todo {
        val recurrence = Recurrence.parse(todo.recurrence)
        val due = todo.dueAt
        if (recurrence == null || (due == null && recurrence !is Recurrence.AfterCompletion)) {
            return todo.copy(done = true, completedAt = now)
        }
        val today = DueDates.localDate(now, zone)
        val dueDate = due?.let { DueDates.localDate(it, zone) } ?: today
        val nextDate = recurrence.nextDate(dueDate, today)
        val nextDue = if (due == null || todo.dueAllDay) {
            DueDates.startOfDay(nextDate, zone)
        } else {
            DueDates.at(nextDate, DueDates.localTime(due, zone), zone)
        }
        val baseDue = due ?: DueDates.startOfDay(today, zone)
        val nextStart = todo.startAt?.let { start ->
            val startDelta = dueDate.daysUntil(DueDates.localDate(start, zone))
            DueDates.at(nextDate.plus(startDelta, DateTimeUnit.DAY), DueDates.localTime(start, zone), zone)
        }
        val nextReminder = Reminders.shifted(
            reminderAt = todo.reminderAt,
            oldDueAt = baseDue,
            newDueAt = nextDue,
            zone = zone,
            allDay = due == null || todo.dueAllDay,
        )
        // A monthly schedule with no explicit day anchors to the due date's
        // day. Rolling a clamped occurrence forward (Jan 31 -> Feb 28) would
        // otherwise re-anchor it to the clamped day and drift every later
        // occurrence (Feb 28 -> Mar 28, not Mar 31), so pin the original
        // anchor day into the stored rule on the first such roll. Days that
        // exist in every month never clamp, so they keep the implicit form.
        // The yearly leap-day case is the same loss one level up: Feb 29
        // clamps to Feb 28 in non-leap years, and a bare FREQ=YEARLY stored
        // rule has nowhere to keep the 29th, so pin it (BYMONTH/BYMONTHDAY)
        // on the first roll or it would stay on Feb 28 through later leap
        // years. Every other yearly date exists in every year.
        val rolledRecurrence = when {
            recurrence is Recurrence.Monthly && recurrence.dayOfMonth == null && dueDate.day > LAST_UNCLAMPED_DAY ->
                recurrence.copy(dayOfMonth = dueDate.day).serialize()
            recurrence is Recurrence.Yearly && recurrence.dayOfMonth == null &&
                dueDate.month == Month.FEBRUARY && dueDate.day == LEAP_DAY ->
                recurrence.copy(month = Month.FEBRUARY, dayOfMonth = LEAP_DAY).serialize()
            else -> todo.recurrence
        }
        return todo.copy(
            done = false,
            completedAt = now,
            dueAt = nextDue,
            recurrence = rolledRecurrence,
            startAt = nextStart,
            reminderAt = nextReminder,
        )
    }

    fun uncomplete(todo: Todo): Todo = todo.copy(done = false, completedAt = null)

    /** True when [complete] rolled the task forward rather than finishing it. */
    fun rolledForward(before: Todo, after: Todo): Boolean = !after.done && before.dueAt != after.dueAt
}
