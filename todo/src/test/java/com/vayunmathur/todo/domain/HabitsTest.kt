package com.vayunmathur.todo.domain

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HabitsTest {
    private fun d(y: Int, m: Int, day: Int) = LocalDate(y, m, day)
    private fun dates(vararg days: LocalDate) = days.toList()

    @Test
    fun `no logs means no streak`() {
        val s = Habits.stats(Recurrence.Daily(), emptyList(), d(2026, 3, 10))
        assertEquals(0, s.currentStreak)
        assertEquals(0, s.longestStreak)
        assertEquals(0.0, s.completionRate)
    }

    @Test
    fun `daily streak counts consecutive days ending today`() {
        val logs = dates(d(2026, 3, 8), d(2026, 3, 9), d(2026, 3, 10))
        val s = Habits.stats(Recurrence.Daily(), logs, d(2026, 3, 10))
        assertEquals(3, s.currentStreak)
        assertEquals(3, s.longestStreak)
        assertEquals(1.0, s.completionRate)
    }

    @Test
    fun `daily streak survives today not yet logged`() {
        val logs = dates(d(2026, 3, 8), d(2026, 3, 9))
        val s = Habits.stats(Recurrence.Daily(), logs, d(2026, 3, 10))
        assertEquals(2, s.currentStreak)
    }

    @Test
    fun `daily gap breaks current but not longest`() {
        val logs = dates(d(2026, 3, 1), d(2026, 3, 2), d(2026, 3, 3), d(2026, 3, 9), d(2026, 3, 10))
        val s = Habits.stats(Recurrence.Daily(), logs, d(2026, 3, 10))
        assertEquals(2, s.currentStreak)
        assertEquals(3, s.longestStreak)
    }

    @Test
    fun `daily every two days steps by interval`() {
        val logs = dates(d(2026, 3, 2), d(2026, 3, 4), d(2026, 3, 6))
        val s = Habits.stats(Recurrence.Daily(2), logs, d(2026, 3, 6))
        assertEquals(3, s.currentStreak)
        // Scheduled in window: Mar 2,4,6 only.
        assertEquals(3, s.rateScheduled)
        assertEquals(1.0, s.completionRate)
    }

    @Test
    fun `daily missed day lowers rate over last 28 scheduled`() {
        // 28 scheduled days Mar 1..28, missing Mar 28 (today grace only for streak, rate counts scheduled).
        val logs = (1..27).map { d(2026, 3, it) }
        val s = Habits.stats(Recurrence.Daily(), logs, d(2026, 3, 28))
        assertEquals(28, s.rateScheduled)
        assertEquals(27, s.rateCompleted)
        assertTrue(s.completionRate > 0.96 && s.completionRate < 0.97)
        assertEquals(27, s.currentStreak)
    }

    @Test
    fun `weekly on specific weekdays`() {
        // Mondays in March 2026: 2,9,16,23,30. Log first three.
        val rec = Recurrence.Weekly(1, setOf(DayOfWeek.MONDAY))
        val logs = dates(d(2026, 3, 2), d(2026, 3, 9), d(2026, 3, 16))
        val s = Habits.stats(rec, logs, d(2026, 3, 16))
        assertEquals(3, s.currentStreak)
        assertEquals(3, s.longestStreak)
    }

    @Test
    fun `weekly missed week breaks streak`() {
        val rec = Recurrence.Weekly(1, setOf(DayOfWeek.MONDAY))
        val logs = dates(d(2026, 3, 2), d(2026, 3, 16))
        val s = Habits.stats(rec, logs, d(2026, 3, 16))
        assertEquals(1, s.currentStreak)
        assertEquals(1, s.longestStreak)
    }

    @Test
    fun `weekly without days uses anchor weekday`() {
        val logs = dates(d(2026, 3, 4), d(2026, 3, 11), d(2026, 3, 18)) // Wednesdays
        val s = Habits.stats(Recurrence.Weekly(), logs, d(2026, 3, 18))
        assertEquals(3, s.currentStreak)
    }

    @Test
    fun `monthly clamps to short month`() {
        val logs = dates(d(2026, 1, 31), d(2026, 2, 28), d(2026, 3, 31))
        val s = Habits.stats(Recurrence.Monthly(1, 31), logs, d(2026, 3, 31))
        assertEquals(3, s.currentStreak)
    }

    @Test
    fun `monthly missed month breaks`() {
        val logs = dates(d(2026, 1, 15), d(2026, 3, 15))
        val s = Habits.stats(Recurrence.Monthly(), logs, d(2026, 3, 15))
        assertEquals(1, s.currentStreak)
        assertEquals(1, s.longestStreak)
        assertEquals(3, s.rateScheduled)
        assertEquals(2, s.rateCompleted)
    }

    @Test
    fun `yearly leap anchor clamps in non leap years`() {
        val logs = dates(d(2024, 2, 29), d(2025, 2, 28), d(2026, 2, 28))
        val s = Habits.stats(Recurrence.Yearly(1, kotlinx.datetime.Month.FEBRUARY, 29), logs, d(2026, 2, 28))
        assertEquals(3, s.currentStreak)
    }

    @Test
    fun `after completion streak needs gap within interval`() {
        val logs = dates(d(2026, 3, 1), d(2026, 3, 8), d(2026, 3, 15))
        val s = Habits.stats(Recurrence.AfterCompletion(7), logs, d(2026, 3, 15))
        assertEquals(3, s.currentStreak)
        assertEquals(3, s.longestStreak)
    }

    @Test
    fun `after completion late completion breaks streak`() {
        val logs = dates(d(2026, 3, 1), d(2026, 3, 20))
        val s = Habits.stats(Recurrence.AfterCompletion(7), logs, d(2026, 3, 20))
        assertEquals(1, s.currentStreak)
        assertEquals(1, s.longestStreak)
    }

    @Test
    fun `after completion streak expires after interval`() {
        val logs = dates(d(2026, 3, 1), d(2026, 3, 8))
        val s = Habits.stats(Recurrence.AfterCompletion(7), logs, d(2026, 3, 20))
        assertEquals(0, s.currentStreak)
        assertEquals(2, s.longestStreak)
    }

    @Test
    fun `after completion rate counts last 28 days`() {
        // interval 7 -> expected (27/7)+1 = 4 in 28 days; 2 logged in window.
        val logs = dates(d(2026, 2, 1), d(2026, 3, 10), d(2026, 3, 17))
        val s = Habits.stats(Recurrence.AfterCompletion(7), logs, d(2026, 3, 20))
        assertEquals(4, s.rateScheduled)
        assertEquals(2, s.rateCompleted)
        assertEquals(0.5, s.completionRate)
    }

    @Test
    fun `future and duplicate logs are ignored`() {
        val logs = dates(d(2026, 3, 10), d(2026, 3, 10), d(2026, 3, 11))
        val s = Habits.stats(Recurrence.Daily(), logs, d(2026, 3, 10))
        assertEquals(1, s.currentStreak)
    }
}
