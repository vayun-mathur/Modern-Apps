package com.vayunmathur.calendar.ui

import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class WearAgendaFormatTest {

    // 2026-11-25 14:41 UTC, matching the wear screenshot fixtures.
    private val startMillis = 1_795_617_660_000L

    // 2026-11-25 00:00:00 UTC
    private val nov25Utc = 1_795_564_800_000L
    private val dayMillis = 86_400_000L

    @Test
    fun `time range shows start and end like the agenda widget`() {
        val event = WearCalendarEvent(
            eventId = 1,
            title = "Design review",
            startMillis = startMillis,
            endMillis = startMillis + 3_600_000L,
        )
        assertEquals("2:41 PM – 3:41 PM", formatWearEventTimeRange(event, TimeZone.UTC, locale = Locale.US))
    }

    @Test
    fun `time range respects 24-hour clock format`() {
        val event = WearCalendarEvent(
            eventId = 1,
            title = "Design review",
            startMillis = startMillis,
            endMillis = startMillis + 3_600_000L,
        )
        assertEquals(
            "14:41 – 15:41",
            formatWearEventTimeRange(event, TimeZone.UTC, is24Hour = true, locale = Locale.US),
        )
        assertEquals(
            "Nov 25 · 14:41 – 15:41",
            formatWearEventDetailSchedule(event, TimeZone.UTC, is24Hour = true, locale = Locale.US),
        )
    }

    @Test
    fun `time range is all day for single-day all day events`() {
        val event = WearCalendarEvent(
            eventId = 2,
            title = "Public holiday",
            startMillis = startMillis,
            endMillis = startMillis + dayMillis,
            allDay = true,
        )
        assertEquals("All day", formatWearEventTimeRange(event, TimeZone.UTC, locale = Locale.US))
        assertEquals("Nov 25 · All day", formatWearEventDetailSchedule(event, TimeZone.UTC, locale = Locale.US))
    }

    @Test
    fun `multi-day all-day event includes inclusive end date`() {
        // Nov 25 00:00Z to Nov 28 00:00Z covers Nov 25, 26, 27.
        val event = WearCalendarEvent(
            eventId = 3,
            title = "Offsite",
            startMillis = nov25Utc,
            endMillis = nov25Utc + 3 * dayMillis,
            allDay = true,
        )
        assertEquals(
            "Nov 25 – Nov 27 · All day",
            formatWearEventTimeRange(event, TimeZone.UTC, locale = Locale.US),
        )
        assertEquals(
            "Nov 25 – Nov 27 · All day",
            formatWearEventDetailSchedule(event, TimeZone.UTC, locale = Locale.US),
        )
    }

    @Test
    fun `multi-day timed event includes end date in both agenda and detail`() {
        // 2026-11-25 21:00 UTC to 2026-11-26 02:00 UTC
        val start = nov25Utc + 21 * 3_600_000L
        val end = nov25Utc + 26 * 3_600_000L
        val event = WearCalendarEvent(
            eventId = 4,
            title = "Overnight release",
            startMillis = start,
            endMillis = end,
        )
        assertEquals(
            "9:00 PM – Nov 26 2:00 AM",
            formatWearEventTimeRange(event, TimeZone.UTC, is24Hour = false, locale = Locale.US),
        )
        assertEquals(
            "Nov 25 9:00 PM – Nov 26 2:00 AM",
            formatWearEventDetailSchedule(event, TimeZone.UTC, is24Hour = false, locale = Locale.US),
        )
        assertEquals(
            "21:00 – Nov 26 02:00",
            formatWearEventTimeRange(event, TimeZone.UTC, is24Hour = true, locale = Locale.US),
        )
    }

    @Test
    fun `zero-duration timed event formats single time without redundant range`() {
        val event = WearCalendarEvent(
            eventId = 5,
            title = "Reminder",
            startMillis = startMillis,
            endMillis = startMillis,
        )
        assertEquals("2:41 PM", formatWearEventTimeRange(event, TimeZone.UTC, locale = Locale.US))
        assertEquals("Nov 25 · 2:41 PM", formatWearEventDetailSchedule(event, TimeZone.UTC, locale = Locale.US))
    }

    @Test
    fun `day label keeps the short month day form used on event detail`() {
        assertEquals("Nov 25", formatWearDay(LocalDate(2026, 11, 25), Locale.US))
    }
}
