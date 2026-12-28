package com.vayunmathur.calendar.domain

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YearCalendarMathTest {
    @Test
    fun `orderedWeekDays rotates cleanly from Sunday Monday and Saturday`() {
        assertEquals(
            listOf(
                DayOfWeek.SUNDAY,
                DayOfWeek.MONDAY,
                DayOfWeek.TUESDAY,
                DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY,
                DayOfWeek.SATURDAY,
            ),
            orderedWeekDays(DayOfWeek.SUNDAY),
        )
        assertEquals(
            listOf(
                DayOfWeek.MONDAY,
                DayOfWeek.TUESDAY,
                DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY,
                DayOfWeek.SATURDAY,
                DayOfWeek.SUNDAY,
            ),
            orderedWeekDays(DayOfWeek.MONDAY),
        )
        assertEquals(
            listOf(
                DayOfWeek.SATURDAY,
                DayOfWeek.SUNDAY,
                DayOfWeek.MONDAY,
                DayOfWeek.TUESDAY,
                DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY,
            ),
            orderedWeekDays(DayOfWeek.SATURDAY),
        )
    }

    @Test
    fun `computeYearGrid produces 12 fixed 6x7 grids covering all 365 days in non-leap year`() {
        val grids = computeYearGrid(2026, DayOfWeek.SUNDAY)
        assertEquals(12, grids.size)
        assertEquals(Month.entries, grids.map { it.month })
        grids.forEach { grid ->
            assertEquals(2026, grid.year)
            assertEquals(6, grid.weeks.size)
            grid.weeks.forEach { week -> assertEquals(7, week.size) }
        }
        val allDays = grids.flatMap { it.weeks.flatten().filterNotNull() }
        assertEquals(365, allDays.size)
        assertEquals(LocalDate(2026, Month.JANUARY, 1), allDays.first())
        assertEquals(LocalDate(2026, Month.DECEMBER, 31), allDays.last())
    }

    @Test
    fun `computeMiniMonthGrid handles leap years and century rules accurately`() {
        val feb2024 = computeMiniMonthGrid(2024, Month.FEBRUARY, DayOfWeek.SUNDAY)
        assertEquals(
            29,
            feb2024.weeks
                .flatten()
                .filterNotNull()
                .size,
        )
        assertEquals(
            LocalDate(2024, Month.FEBRUARY, 29),
            feb2024.weeks
                .flatten()
                .filterNotNull()
                .last(),
        )

        val feb2000 = computeMiniMonthGrid(2000, Month.FEBRUARY, DayOfWeek.MONDAY)
        assertEquals(
            29,
            feb2000.weeks
                .flatten()
                .filterNotNull()
                .size,
        )

        val feb1900 = computeMiniMonthGrid(1900, Month.FEBRUARY, DayOfWeek.MONDAY)
        assertEquals(
            28,
            feb1900.weeks
                .flatten()
                .filterNotNull()
                .size,
        )

        val feb2026 = computeMiniMonthGrid(2026, Month.FEBRUARY, DayOfWeek.SUNDAY)
        assertEquals(
            28,
            feb2026.weeks
                .flatten()
                .filterNotNull()
                .size,
        )
    }

    @Test
    fun `computeMiniMonthGrid respects week start boundaries and 6-row months`() {
        // Feb 1, 2026 is a Sunday.
        val sunFirst = computeMiniMonthGrid(2026, Month.FEBRUARY, DayOfWeek.SUNDAY)
        assertEquals(LocalDate(2026, Month.FEBRUARY, 1), sunFirst.weeks[0][0])
        assertNull(sunFirst.weeks[4][0])

        val monFirst = computeMiniMonthGrid(2026, Month.FEBRUARY, DayOfWeek.MONDAY)
        for (col in 0..5) assertNull(monFirst.weeks[0][col])
        assertEquals(LocalDate(2026, Month.FEBRUARY, 1), monFirst.weeks[0][6])

        val satFirst = computeMiniMonthGrid(2026, Month.FEBRUARY, DayOfWeek.SATURDAY)
        assertNull(satFirst.weeks[0][0])
        assertEquals(LocalDate(2026, Month.FEBRUARY, 1), satFirst.weeks[0][1])

        // Aug 1, 2026 is a Saturday -> under Sunday-first it uses all 6 rows (Aug 30 & 31 in row 5).
        val aug2026 = computeMiniMonthGrid(2026, Month.AUGUST, DayOfWeek.SUNDAY)
        assertEquals(LocalDate(2026, Month.AUGUST, 1), aug2026.weeks[0][6])
        assertEquals(LocalDate(2026, Month.AUGUST, 30), aug2026.weeks[5][0])
        assertEquals(LocalDate(2026, Month.AUGUST, 31), aug2026.weeks[5][1])
        assertNull(aug2026.weeks[5][2])
    }

    @Test
    fun `buildYearDayColorMap expands multi-day spans clips to year deduplicates and caps at 3`() {
        val blue = 0xFF4285F4.toInt()
        val red = 0xFFEA4335.toInt()
        val green = 0xFF0B8043.toInt()
        val purple = 0xFF8E24AA.toInt()

        val spans =
            listOf(
                // Spans across New Year into 2026: only Jan 1 and Jan 2 belong to 2026.
                YearEventSpan(
                    days =
                        listOf(
                            LocalDate(2025, Month.DECEMBER, 31),
                            LocalDate(2026, Month.JANUARY, 1),
                            LocalDate(2026, Month.JANUARY, 2),
                        ),
                    colorArgb = blue,
                ),
                // Duplicate color on Jan 1 plus 3 additional distinct colors -> capped at 3.
                YearEventSpan(days = listOf(LocalDate(2026, Month.JANUARY, 1)), colorArgb = blue),
                YearEventSpan(days = listOf(LocalDate(2026, Month.JANUARY, 1)), colorArgb = red),
                YearEventSpan(days = listOf(LocalDate(2026, Month.JANUARY, 1)), colorArgb = green),
                YearEventSpan(days = listOf(LocalDate(2026, Month.JANUARY, 1)), colorArgb = purple),
                // Spans across end of 2026 into 2027: only Dec 31 belongs to 2026.
                YearEventSpan(
                    days =
                        listOf(
                            LocalDate(2026, Month.DECEMBER, 31),
                            LocalDate(2027, Month.JANUARY, 1),
                        ),
                    colorArgb = green,
                ),
            )

        val colors = buildYearDayColorMap(2026, spans)
        assertNull(colors[LocalDate(2025, Month.DECEMBER, 31)])
        assertNull(colors[LocalDate(2027, Month.JANUARY, 1)])
        assertEquals(listOf(blue, red, green), colors[LocalDate(2026, Month.JANUARY, 1)])
        assertEquals(listOf(blue), colors[LocalDate(2026, Month.JANUARY, 2)])
        assertEquals(listOf(green), colors[LocalDate(2026, Month.DECEMBER, 31)])
        assertTrue(buildYearDayColorMap(2026, emptyList()).isEmpty())
    }

    @Test
    fun `yearQueryDayBounds covers full year with one month buffer on each side`() {
        val (start, end) = yearQueryDayBounds(2026)
        assertEquals(LocalDate(2025, Month.DECEMBER, 1), start)
        assertEquals(LocalDate(2027, Month.JANUARY, 31), end)

        val (startYear1, endYear1) = yearQueryDayBounds(1)
        assertEquals(LocalDate(1, Month.JANUARY, 1), startYear1)
        assertEquals(LocalDate(2, Month.JANUARY, 31), endYear1)
    }

    @Test
    fun `targetDateForMonthTap preserves today in current month and picks 1st otherwise`() {
        val today = LocalDate(2026, Month.MARCH, 9)
        assertEquals(today, targetDateForMonthTap(2026, Month.MARCH, today))
        assertEquals(LocalDate(2026, Month.JULY, 1), targetDateForMonthTap(2026, Month.JULY, today))
        assertEquals(LocalDate(2027, Month.MARCH, 1), targetDateForMonthTap(2027, Month.MARCH, today))
    }

    @Test
    fun `yearDateClamped clamps leap day safely across non-leap years`() {
        val leapDay = LocalDate(2024, Month.FEBRUARY, 29)
        assertEquals(LocalDate(2025, Month.FEBRUARY, 28), yearDateClamped(leapDay, 2025))
        assertEquals(LocalDate(2028, Month.FEBRUARY, 29), yearDateClamped(leapDay, 2028))
        assertEquals(LocalDate(2027, Month.MARCH, 9), yearDateClamped(LocalDate(2026, Month.MARCH, 9), 2027))
    }
}
