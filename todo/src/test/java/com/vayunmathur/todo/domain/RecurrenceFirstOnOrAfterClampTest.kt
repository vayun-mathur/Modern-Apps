package com.vayunmathur.todo.domain

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class RecurrenceFirstOnOrAfterClampTest {
    private fun d(y: Int, m: Int, day: Int) = LocalDate(y, m, day)

    @Test
    fun `monthly 31st seeded on a clamped month-end starts that day, not next month`() {
        // April has 30 days: the clamped April occurrence is Apr 30 itself
        // (nextDate Jan 31 -> Feb 28 -> Mar 31 -> Apr 30), so seeding a
        // due-less monthly-31st task on Apr 30 must not skip to May 31.
        assertEquals(d(2026, 4, 30), Recurrence.Monthly(1, 31).firstOnOrAfter(d(2026, 4, 30)))
        assertEquals(d(2026, 4, 30), Recurrence.Monthly(1, 30).firstOnOrAfter(d(2026, 4, 30)))
    }

    @Test
    fun `monthly 29th-31st seeded on February's last day starts that day`() {
        // 2026 is not a leap year; 2028 is.
        assertEquals(d(2026, 2, 28), Recurrence.Monthly(1, 31).firstOnOrAfter(d(2026, 2, 28)))
        assertEquals(d(2026, 2, 28), Recurrence.Monthly(1, 30).firstOnOrAfter(d(2026, 2, 28)))
        assertEquals(d(2026, 2, 28), Recurrence.Monthly(1, 29).firstOnOrAfter(d(2026, 2, 28)))
        assertEquals(d(2028, 2, 29), Recurrence.Monthly(1, 31).firstOnOrAfter(d(2028, 2, 29)))
        assertEquals(d(2028, 2, 29), Recurrence.Monthly(1, 30).firstOnOrAfter(d(2028, 2, 29)))
    }

    @Test
    fun `monthly clamp seeding still advances from non-occurrence days`() {
        assertEquals(d(2026, 2, 28), Recurrence.Monthly(1, 31).firstOnOrAfter(d(2026, 2, 27)))
        assertEquals(d(2026, 3, 31), Recurrence.Monthly(1, 31).firstOnOrAfter(d(2026, 3, 1)))
        assertEquals(d(2026, 4, 15), Recurrence.Monthly(1, 15).firstOnOrAfter(d(2026, 3, 16)))
        assertEquals(d(2026, 3, 31), Recurrence.Monthly(1, Recurrence.LAST_DAY).firstOnOrAfter(d(2026, 3, 4)))
    }
}
