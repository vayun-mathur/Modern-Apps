package com.vayunmathur.calendar.service

import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot
import com.vayunmathur.library.weartiles.TileLayout
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CalendarTileServiceTest {
    private val zone: ZoneId = ZoneId.of("UTC")
    private val now: Long = LocalDateTime.of(2026, 1, 5, 6, 0).atZone(zone).toInstant().toEpochMilli()

    private fun utcMidnight(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun launchActivityTargetsExportedMainActivity() {
        assertEquals("com.vayunmathur.calendar.MainActivity", CalendarTileService.LAUNCH_ACTIVITY_NAME)
    }

    @Test
    fun unsyncedSnapshotReturnsEmptyState() {
        val tile = calendarTileSnapshot(WearCalendarSnapshot(generatedAtMillis = 0L), now, zone)
        assertEquals("—", tile.primary)
        assertEquals("Open app to sync", tile.secondary)
    }

    @Test
    fun nextUpcomingEventRendersAndExcludesEndedAtExactNow() {
        val events = listOf(
            WearCalendarEvent(eventId = 1, title = "Just ended", startMillis = now - 3_600_000L, endMillis = now),
            WearCalendarEvent(
                eventId = 2,
                title = "Team sync",
                startMillis = now + 3_600_000L,
                endMillis = now + 7_200_000L,
            ),
        )
        val snapshot = WearCalendarSnapshot(generatedAtMillis = now, events = events)
        val tile = calendarTileSnapshot(snapshot, now, zone)
        assertEquals("Team sync", tile.primary)
        assertTrue(tile.secondary.contains("7:00 AM"), tile.secondary)
        assertTrue(
            TileLayout.build(tile, "com.vayunmathur.calendar", CalendarTileService.LAUNCH_ACTIVITY_NAME)
                .toString()
                .contains("Team sync"),
        )
    }

    @Test
    fun allDayEventStaysLiveLateInNegativeUtcOffset() {
        val la = ZoneId.of("America/Los_Angeles")
        // 2026-01-05 18:00 PST == 2026-01-06 02:00 UTC (past UTC midnight of Jan 6!)
        val laEvening = LocalDateTime.of(2026, 1, 5, 18, 0).atZone(la).toInstant().toEpochMilli()
        val todayAllDay = WearCalendarEvent(
            eventId = 10,
            title = "Conference",
            startMillis = utcMidnight(2026, 1, 5),
            endMillis = utcMidnight(2026, 1, 6),
            allDay = true,
        )
        val snapshot = WearCalendarSnapshot(generatedAtMillis = laEvening, events = listOf(todayAllDay))
        val tile = calendarTileSnapshot(snapshot, laEvening, la)
        assertEquals("Conference", tile.primary)
        assertEquals("All day", tile.secondary)
    }

    @Test
    fun yesterdaysAllDayEventDropsEarlyInPositiveUtcOffset() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        // 2026-01-05 02:00 JST == 2026-01-04 17:00 UTC (before UTC midnight of Jan 5!)
        val tokyoEarly = LocalDateTime.of(2026, 1, 5, 2, 0).atZone(tokyo).toInstant().toEpochMilli()
        val yesterdayAllDay = WearCalendarEvent(
            eventId = 11,
            title = "Yesterday Holiday",
            startMillis = utcMidnight(2026, 1, 4),
            endMillis = utcMidnight(2026, 1, 5),
            allDay = true,
        )
        val snapshot = WearCalendarSnapshot(generatedAtMillis = tokyoEarly, events = listOf(yesterdayAllDay))
        val tile = calendarTileSnapshot(snapshot, tokyoEarly, tokyo)
        assertEquals("No events", tile.primary)
    }

    @Test
    fun futureAllDayEventShowsDayLabelAndDoesNotBeatTodayTimedEvent() {
        val la = ZoneId.of("America/Los_Angeles")
        // 2026-01-05 16:30 PST == 2026-01-06 00:30 UTC
        val laAfternoon = LocalDateTime.of(2026, 1, 5, 16, 30).atZone(la).toInstant().toEpochMilli()
        val dinnerToday = WearCalendarEvent(
            eventId = 12,
            title = "Dinner",
            // 2026-01-05 18:00 PST == 2026-01-06 02:00 UTC (later instant than Jan 6 00:00 UTC)
            startMillis = LocalDateTime.of(2026, 1, 5, 18, 0).atZone(la).toInstant().toEpochMilli(),
            endMillis = LocalDateTime.of(2026, 1, 5, 19, 0).atZone(la).toInstant().toEpochMilli(),
        )
        val tomorrowAllDay = WearCalendarEvent(
            eventId = 13,
            title = "Offsite",
            startMillis = utcMidnight(2026, 1, 6),
            endMillis = utcMidnight(2026, 1, 7),
            allDay = true,
        )
        val withBoth = calendarTileSnapshot(
            WearCalendarSnapshot(generatedAtMillis = laAfternoon, events = listOf(tomorrowAllDay, dinnerToday)),
            laAfternoon,
            la,
        )
        assertEquals("Dinner", withBoth.primary)

        val futureOnly = calendarTileSnapshot(
            WearCalendarSnapshot(generatedAtMillis = laAfternoon, events = listOf(tomorrowAllDay)),
            laAfternoon,
            la,
        )
        assertEquals("Offsite", futureOnly.primary)
        assertEquals("Tue · All day", futureOnly.secondary)
    }

    @Test
    fun noUpcomingEventsIsHonest() {
        val syncedEmpty = WearCalendarSnapshot(generatedAtMillis = now, events = emptyList())
        assertEquals("No events", calendarTileSnapshot(syncedEmpty, now, zone).primary)
    }

    @Test
    fun tileRespects24HourSetting() {
        val afternoon = WearCalendarEvent(
            eventId = 20,
            title = "Sync",
            startMillis = LocalDateTime.of(2026, 1, 5, 14, 30).atZone(zone).toInstant().toEpochMilli(),
            endMillis = LocalDateTime.of(2026, 1, 5, 15, 30).atZone(zone).toInstant().toEpochMilli(),
        )
        val snapshot = WearCalendarSnapshot(generatedAtMillis = now, events = listOf(afternoon))
        val tile24 = calendarTileSnapshot(snapshot, now, zone, is24Hour = true)
        assertTrue(tile24.secondary.contains("14:30"), tile24.secondary)
    }
}
