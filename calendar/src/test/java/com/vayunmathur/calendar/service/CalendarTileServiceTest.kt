package com.vayunmathur.calendar.service

import com.vayunmathur.library.weartiles.TileLayout
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CalendarTileServiceTest {
    private val zone: ZoneId = ZoneId.of("UTC")
    private val now: Long = java.time.LocalDateTime.of(2026, 1, 5, 6, 0).atZone(zone).toInstant().toEpochMilli() // 2026-01-05T06:00:00Z

    @Test
    fun nextUpcomingEventRenders() {
        val events = listOf(
            WearCalendarEvent(eventId = 1, title = "Past", startMillis = now - 7_200_000L, endMillis = now - 3_600_000L),
            WearCalendarEvent(eventId = 2, title = "Team sync", startMillis = now + 3_600_000L, endMillis = now + 7_200_000L),
        )
        val tile = calendarTileSnapshot(events, now, zone)
        assertEquals("Team sync", tile.primary)
        assertTrue(tile.secondary.contains("7:00 AM"), tile.secondary)
        assertTrue(TileLayout.build(tile, "com.vayunmathur.calendar", "X").toString().contains("Team sync"))
    }

    @Test
    fun noUpcomingEventsIsHonest() {
        assertEquals("No events", calendarTileSnapshot(emptyList(), now, zone).primary)
    }
}
