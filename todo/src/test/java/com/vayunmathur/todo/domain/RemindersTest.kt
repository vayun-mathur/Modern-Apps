package com.vayunmathur.todo.domain

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import com.vayunmathur.todo.data.Todo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemindersTest {
    private val zone = TimeZone.of("Europe/Berlin")
    private fun at(d: Int, h: Int, m: Int = 0) = DueDates.at(LocalDate(2026, 3, d), LocalTime(h, m), zone)

    @Test
    fun `timed tasks remind relative to the due instant`() {
        val due = at(10, 15)
        assertEquals(due, Reminders.at(due, false, Reminders.Offset.AT_DUE, zone))
        assertEquals(at(10, 14, 50), Reminders.at(due, false, Reminders.Offset.MINUTES_10, zone))
        assertEquals(at(9, 15), Reminders.at(due, false, Reminders.Offset.DAY_1, zone))
    }

    @Test
    fun `all-day tasks remind at nine on the day, or the day before`() {
        val due = DueDates.startOfDay(LocalDate(2026, 3, 10), zone)
        assertEquals(at(10, 9), Reminders.at(due, true, Reminders.Offset.AT_DUE, zone))
        assertEquals(at(10, 8), Reminders.at(due, true, Reminders.Offset.HOUR_1, zone))
        assertEquals(at(9, 9), Reminders.at(due, true, Reminders.Offset.DAY_1, zone))
    }

    @Test
    fun `all-day tasks only offer day-level offsets`() {
        assertEquals(listOf(Reminders.Offset.AT_DUE, Reminders.Offset.DAY_1), Reminders.offsetsFor(allDay = true))
        assertEquals(Reminders.Offset.entries, Reminders.offsetsFor(allDay = false))
    }

    @Test
    fun `shifting a reminder follows its due date`() {
        val due = at(10, 15)
        val reminder = at(10, 14)
        assertEquals(at(12, 14), Reminders.shifted(reminder, due, at(12, 15)))
        // Clearing the due date, or setting the first one, leaves the reminder alone.
        assertEquals(reminder, Reminders.shifted(reminder, due, null))
        assertEquals(reminder, Reminders.shifted(reminder, null, at(12, 15)))
        assertNull(Reminders.shifted(null, due, at(12, 15)))
    }

    @Test
    fun `a future reminder fires as set`() {
        val todo = Todo(dueAt = at(10, 15), dueAllDay = false, reminderAt = at(10, 14))
        assertEquals(at(10, 14), Reminders.nextFire(todo, now = at(10, 8), zone = zone))
    }

    @Test
    fun `a past one-time reminder never fires again`() {
        val todo = Todo(dueAt = at(10, 15), dueAllDay = false, reminderAt = at(10, 14))
        assertNull(Reminders.nextFire(todo, now = at(10, 16), zone = zone))
    }

    @Test
    fun `an unchecked daily task still reminds at the next occurrence`() {
        val todo = Todo(dueAt = at(10, 8), dueAllDay = false, reminderAt = at(10, 7, 50), recurrence = "FREQ=DAILY")
        assertEquals(at(11, 7, 50), Reminders.nextFire(todo, now = at(10, 12), zone = zone))
        // Days overdue: picks up at the next upcoming occurrence, not a missed one.
        assertEquals(at(15, 7, 50), Reminders.nextFire(todo, now = at(15, 7), zone = zone))
        assertEquals(at(16, 7, 50), Reminders.nextFire(todo, now = at(15, 9), zone = zone))
    }

    @Test
    fun `weekly reminders keep their day-before lead`() {
        // 2026-03-10 is a Tuesday; remind Monday at 9.
        val due = DueDates.startOfDay(LocalDate(2026, 3, 10), zone)
        val todo = Todo(dueAt = due, dueAllDay = true, reminderAt = at(9, 9), recurrence = "FREQ=WEEKLY")
        assertEquals(at(16, 9), Reminders.nextFire(todo, now = at(9, 10), zone = zone))
    }

    @Test
    fun `an unchecked yearly leap-day task reminds on Feb 29 again in the next leap year`() {
        // The stored due date is a clamped occurrence (Feb 28); only the
        // pinned anchor in the rule can bring the reminder back to Feb 29.
        val due = DueDates.at(LocalDate(2029, 2, 28), LocalTime(9, 0), zone)
        val todo = Todo(
            dueAt = due,
            dueAllDay = false,
            reminderAt = due - 3_600_000L,
            recurrence = "FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=29",
        )
        assertEquals(
            DueDates.at(LocalDate(2032, 2, 29), LocalTime(8, 0), zone),
            Reminders.nextFire(todo, now = DueDates.at(LocalDate(2031, 3, 1), LocalTime(10, 0), zone), zone = zone),
        )
    }

    @Test
    fun `done and after-completion tasks have no next reminder`() {
        val base = Todo(dueAt = at(10, 8), dueAllDay = false, reminderAt = at(10, 8), recurrence = "FREQ=DAILY")
        assertNull(Reminders.nextFire(base.copy(done = true), now = at(9, 0), zone = zone))
        assertNull(Reminders.nextFire(base.copy(recurrence = "FREQ=DAILY;X-FROM=COMPLETION"), now = at(10, 9), zone = zone))
    }

    @Test
    fun `timed DAY_1, shifted all-day, and repeating all-day nextFire keep wall-clock time across DST`() {
        val la = TimeZone.of("America/Los_Angeles")
        fun laAt(m: Int, d: Int, h: Int) = DueDates.at(LocalDate(2026, m, d), LocalTime(h, 0), la)
        fun laDay(m: Int, d: Int) = DueDates.startOfDay(LocalDate(2026, m, d), la)

        // Timed DAY_1 across spring-forward (2026-03-08) stays at 9:00 on 2026-03-07.
        assertEquals(laAt(3, 7, 9), Reminders.at(laAt(3, 8, 9), false, Reminders.Offset.DAY_1, la))

        // Shifting an all-day task across fall-back (2026-11-01) keeps 9:00 local time.
        assertEquals(
            laAt(11, 1, 9),
            Reminders.shifted(laAt(10, 31, 9), laDay(10, 31), laDay(11, 1), la, allDay = true),
        )

        // Unchecked all-day daily task across spring-forward (2026-03-08) and fall-back (2026-11-01).
        val springTodo = Todo(
            dueAt = laDay(3, 7),
            dueAllDay = true,
            reminderAt = laAt(3, 7, 9),
            recurrence = "FREQ=DAILY",
        )
        assertEquals(laAt(3, 8, 9), Reminders.nextFire(springTodo, now = laAt(3, 7, 10), zone = la))

        val fallTodo = Todo(
            dueAt = laDay(10, 31),
            dueAllDay = true,
            reminderAt = laAt(10, 31, 9),
            recurrence = "FREQ=DAILY",
        )
        assertEquals(laAt(11, 1, 9), Reminders.nextFire(fallTodo, now = laAt(10, 31, 10), zone = la))
    }
}
