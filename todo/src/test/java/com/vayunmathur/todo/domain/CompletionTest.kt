package com.vayunmathur.todo.domain

import com.vayunmathur.todo.data.Todo
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompletionTest {
    private val zone = TimeZone.of("America/Los_Angeles")
    private fun day(y: Int, m: Int, d: Int) = DueDates.startOfDay(LocalDate(y, m, d), zone)
    private fun at(y: Int, m: Int, d: Int, h: Int) = DueDates.at(LocalDate(y, m, d), LocalTime(h, 0), zone)

    @Test
    fun `a one-off task is simply marked done`() {
        val done = Completion.complete(Todo(title = "x", dueAt = day(2026, 3, 1)), now = 5L, zone = zone)
        assertTrue(done.done)
        assertEquals(5L, done.completedAt)
        assertEquals(day(2026, 3, 1), done.dueAt)
    }

    @Test
    fun `a repeating task rolls forward and stays open`() {
        val todo = Todo(title = "x", dueAt = day(2026, 3, 1), recurrence = "FREQ=DAILY")
        val next = Completion.complete(todo, now = at(2026, 3, 1, 10), zone = zone)
        assertFalse(next.done)
        assertEquals(day(2026, 3, 2), next.dueAt)
        assertTrue(Completion.rolledForward(todo, next))
    }

    @Test
    fun `timed occurrences keep their wall-clock time across a DST change`() {
        // DST starts 2026-03-08 in Los Angeles.
        val todo = Todo(title = "x", dueAt = at(2026, 3, 7, 9), dueAllDay = false, recurrence = "FREQ=DAILY")
        val next = Completion.complete(todo, now = at(2026, 3, 7, 9), zone = zone)
        assertEquals(at(2026, 3, 8, 9), next.dueAt)
    }

    @Test
    fun `reminder and start keep their offset from the due date`() {
        val due = at(2026, 3, 2, 9)
        val todo = Todo(
            dueAt = due,
            dueAllDay = false,
            reminderAt = due - 3_600_000L,
            startAt = due - 86_400_000L,
            recurrence = "FREQ=WEEKLY",
        )
        val next = Completion.complete(todo, now = due, zone = zone)
        assertEquals(next.dueAt!! - 3_600_000L, next.reminderAt)
        assertEquals(next.dueAt!! - 86_400_000L, next.startAt)
    }

    @Test
    fun `monthly task on the 31st keeps its anchor day across sequential completions`() {
        // Regression: rolling Jan 31 forward clamps to Feb 28; completing that
        // occurrence must return to Mar 31, not drift to Mar 28 (and Apr 30
        // must be followed by May 31, not May 30).
        var todo = Todo(title = "x", dueAt = day(2026, 1, 31), recurrence = "FREQ=MONTHLY")
        todo = Completion.complete(todo, now = day(2026, 1, 31), zone = zone)
        assertEquals(day(2026, 2, 28), todo.dueAt)
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=31", todo.recurrence)
        todo = Completion.complete(todo, now = day(2026, 2, 28), zone = zone)
        assertEquals(day(2026, 3, 31), todo.dueAt)
        todo = Completion.complete(todo, now = day(2026, 3, 31), zone = zone)
        assertEquals(day(2026, 4, 30), todo.dueAt)
        todo = Completion.complete(todo, now = day(2026, 4, 30), zone = zone)
        assertEquals(day(2026, 5, 31), todo.dueAt)
    }

    @Test
    fun `yearly leap-day task keeps its anchor day across sequential completions`() {
        // Regression: rolling Feb 29 forward clamps to Feb 28; completing that
        // occurrence must eventually return to Feb 29, not stay on Feb 28
        // through the next leap year (2032).
        var todo = Todo(title = "x", dueAt = day(2028, 2, 29), recurrence = "FREQ=YEARLY")
        todo = Completion.complete(todo, now = day(2028, 2, 29), zone = zone)
        assertEquals(day(2029, 2, 28), todo.dueAt)
        assertEquals("FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=29", todo.recurrence)
        todo = Completion.complete(todo, now = day(2029, 2, 28), zone = zone)
        assertEquals(day(2030, 2, 28), todo.dueAt)
        assertEquals("FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=29", todo.recurrence)
        todo = Completion.complete(todo, now = day(2030, 2, 28), zone = zone)
        assertEquals(day(2031, 2, 28), todo.dueAt)
        todo = Completion.complete(todo, now = day(2031, 2, 28), zone = zone)
        assertEquals(day(2032, 2, 29), todo.dueAt)
    }

    @Test
    fun `yearly task on an ordinary date keeps its implicit recurrence`() {
        val todo = Todo(title = "x", dueAt = day(2026, 3, 15), recurrence = "FREQ=YEARLY")
        val next = Completion.complete(todo, now = day(2026, 3, 15), zone = zone)
        assertEquals(day(2027, 3, 15), next.dueAt)
        assertEquals("FREQ=YEARLY", next.recurrence)
    }

    @Test
    fun `monthly task on a day present in every month keeps its implicit recurrence`() {
        val todo = Todo(title = "x", dueAt = day(2026, 1, 15), recurrence = "FREQ=MONTHLY")
        val next = Completion.complete(todo, now = day(2026, 1, 15), zone = zone)
        assertEquals(day(2026, 2, 15), next.dueAt)
        assertEquals("FREQ=MONTHLY", next.recurrence)
    }

    @Test
    fun `after-completion repeats work without a due date`() {
        val todo = Todo(recurrence = "FREQ=DAILY;INTERVAL=3;X-FROM=COMPLETION")
        val next = Completion.complete(todo, now = at(2026, 3, 1, 12), zone = zone)
        assertEquals(day(2026, 3, 4), next.dueAt)
        assertFalse(next.done)
    }

    @Test
    fun `a fixed repeat without a due date just completes`() {
        val done = Completion.complete(Todo(recurrence = "FREQ=DAILY"), now = 1L, zone = zone)
        assertTrue(done.done)
    }

    @Test
    fun `uncomplete clears the completion stamp`() {
        val todo = Completion.uncomplete(Todo(done = true, completedAt = 4L))
        assertFalse(todo.done)
        assertEquals(null, todo.completedAt)
    }

    @Test
    fun `all-day reminder and start keep local wall-clock time across DST transitions`() {
        // Spring forward in America/Los_Angeles: 2026-03-08 (23-hour day).
        val springTask = Todo(
            dueAt = day(2026, 3, 7),
            dueAllDay = true,
            startAt = day(2026, 3, 6),
            reminderAt = at(2026, 3, 7, 9),
            recurrence = "FREQ=DAILY",
        )
        val springNext = Completion.complete(springTask, now = at(2026, 3, 7, 10), zone = zone)
        assertEquals(day(2026, 3, 8), springNext.dueAt)
        assertEquals(day(2026, 3, 7), springNext.startAt)
        assertEquals(at(2026, 3, 8, 9), springNext.reminderAt)
        // Advancing off the DST day itself keeps startAt at local midnight too (not 23:00 previous day).
        val afterSpring = Completion.complete(springNext, now = at(2026, 3, 8, 10), zone = zone)
        assertEquals(day(2026, 3, 9), afterSpring.dueAt)
        assertEquals(day(2026, 3, 8), afterSpring.startAt)
        assertEquals(at(2026, 3, 9, 9), afterSpring.reminderAt)

        // Fall back in America/Los_Angeles: 2026-11-01 (25-hour day).
        val fallTask = Todo(
            dueAt = day(2026, 10, 31),
            dueAllDay = true,
            startAt = day(2026, 10, 30),
            reminderAt = at(2026, 10, 31, 9),
            recurrence = "FREQ=DAILY",
        )
        val fallNext = Completion.complete(fallTask, now = at(2026, 10, 31, 10), zone = zone)
        assertEquals(day(2026, 11, 1), fallNext.dueAt)
        assertEquals(day(2026, 10, 31), fallNext.startAt)
        assertEquals(at(2026, 11, 1, 9), fallNext.reminderAt)
    }

    @Test
    fun `timed task with day-before reminder keeps wall-clock time across DST fall-back`() {
        val todo = Todo(
            dueAt = at(2026, 10, 31, 9),
            dueAllDay = false,
            reminderAt = at(2026, 10, 30, 9),
            recurrence = "FREQ=DAILY",
        )
        val next = Completion.complete(todo, now = at(2026, 10, 31, 10), zone = zone)
        assertEquals(at(2026, 11, 1, 9), next.dueAt)
        assertEquals(at(2026, 10, 31, 9), next.reminderAt)
    }
}
