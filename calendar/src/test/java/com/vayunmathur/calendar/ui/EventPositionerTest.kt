package com.vayunmathur.calendar.ui

import com.vayunmathur.calendar.data.Instance
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import org.junit.Assert.assertEquals
import org.junit.Test

class EventPositionerTest {
    // Instance wall times resolve in the system zone (see Instance.displayZone),
    // so fixtures must be built there too or their minutes shift by the offset.
    private fun millis(date: LocalDate, minutes: Int): Long =
        date.atTime(minutes / 60, minutes % 60).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

    private fun timedInstance(atMinutes: Int): Instance {
        val day = LocalDate(2026, 9, 22)
        val at = millis(day, atMinutes)
        return Instance(
            id = 1L,
            eventID = 2L,
            begin = at,
            end = at,
            timezone = "UTC",
            allDay = false,
            eventTitle = "Standup",
            color = 0,
            rrule = null,
        )
    }

    // Regression test for #736: a newly added entry defaults to start == end
    // (EditEventScreen seeds both from now when no beginTime is given). The day
    // grid must render it as a point in time, not drop it as an absence.
    @Test
    fun `zero-duration event gets a visible slice instead of being dropped`() {
        val instance = timedInstance(9 * 60 + 30)
        val day = instance.spanDays.single()
        val positioned = computePositionedEventsForDay(listOf(instance), day)
        assertEquals(1, positioned.size)
        assertEquals(30, positioned[0].endMinutes - positioned[0].startMinutes)
    }

    private fun rangedInstance(beginDay: LocalDate, beginMinutes: Int, endDay: LocalDate, endMinutes: Int): Instance {
        val begin = millis(beginDay, beginMinutes)
        val end = millis(endDay, endMinutes)
        return Instance(
            id = 1L,
            eventID = 2L,
            begin = begin,
            end = end,
            timezone = "UTC",
            allDay = false,
            eventTitle = "Late shift",
            color = 0,
            rrule = null,
        )
    }

    @Test
    fun `event ending exactly at midnight keeps its evening slice`() {
        val day = LocalDate(2026, 9, 22)
        val next = LocalDate(2026, 9, 23)
        // 22:00 -> 00:00 the next day: spanDays is just the 22nd, but the slice
        // must run to 24:00 on that day, not collapse to 00:00 and be dropped.
        val instance = rangedInstance(day, 22 * 60, next, 0)
        assertEquals(listOf(day), instance.spanDays)
        val positioned = computePositionedEventsForDay(listOf(instance), day)
        assertEquals(1, positioned.size)
        assertEquals(22 * 60, positioned[0].startMinutes)
        assertEquals(24 * 60, positioned[0].endMinutes)
    }

    @Test
    fun `timed event covering a whole day to midnight fills that day`() {
        val day = LocalDate(2026, 9, 22)
        val next = LocalDate(2026, 9, 23)
        val instance = rangedInstance(day, 0, next, 0)
        val positioned = computePositionedEventsForDay(listOf(instance), day)
        assertEquals(1, positioned.size)
        assertEquals(0, positioned[0].startMinutes)
        assertEquals(24 * 60, positioned[0].endMinutes)
    }

    @Test
    fun `multi-day event ending at midnight fills its last day`() {
        val first = LocalDate(2026, 9, 22)
        val last = LocalDate(2026, 9, 23)
        val end = LocalDate(2026, 9, 24)
        val instance = rangedInstance(first, 9 * 60, end, 0)
        assertEquals(listOf(first, last), instance.spanDays)
        val positioned = computePositionedEventsForDay(listOf(instance), last)
        assertEquals(1, positioned.size)
        assertEquals(0, positioned[0].startMinutes)
        assertEquals(24 * 60, positioned[0].endMinutes)
    }
}
