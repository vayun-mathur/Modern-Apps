package com.vayunmathur.calendar.ui

import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class WearAgendaFormatTest {

    // 2026-11-25 14:41 UTC, matching the wear screenshot fixtures.
    private val startMillis = 1_795_617_660_000L

    @Test
    fun `time range shows start and end like the agenda widget`() {
        val event = WearCalendarEvent(
            eventId = 1,
            title = "Design review",
            startMillis = startMillis,
            endMillis = startMillis + 3_600_000L,
        )
        assertEquals("2:41 PM – 3:41 PM", formatWearEventTimeRange(event, TimeZone.UTC))
    }

    @Test
    fun `time range is all day for all day events`() {
        val event = WearCalendarEvent(
            eventId = 2,
            title = "Public holiday",
            startMillis = startMillis,
            endMillis = startMillis + 86_400_000L,
            allDay = true,
        )
        assertEquals("All day", formatWearEventTimeRange(event, TimeZone.UTC))
    }

    @Test
    fun `day label keeps the short month day form used on event detail`() {
        assertEquals("Nov 25", formatWearDay(LocalDate(2026, 11, 25)))
    }
}
