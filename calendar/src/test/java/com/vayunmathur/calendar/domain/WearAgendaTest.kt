package com.vayunmathur.calendar.domain
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.TimeZone

class WearAgendaTest {

    private fun event(id: Long, start: Long, end: Long) = WearCalendarEvent(
        eventId = id,
        title = "Event $id",
        startMillis = start,
        endMillis = end,
        timezone = "UTC",
    )

    @Test
    fun splitsTodayUpcomingAndDropsFinished() {
        // 2026-11-24T12:00:00Z
        val now = 1_795_521_600_000L
        val hour = 3_600_000L
        val day = 24 * hour
        val snapshot = WearCalendarSnapshot(
            events = listOf(
                event(1L, now - hour, now + hour), // running today
                event(2L, now + hour, now + 2 * hour), // later today
                event(3L, now + day, now + day + hour), // tomorrow
                event(4L, now - 2 * hour, now - hour), // finished
            ),
        )
        val agenda = wearAgenda(snapshot, now, TimeZone.UTC)
        assertEquals(listOf(1L, 2L), agenda.today.map { it.eventId })
        assertEquals(listOf(3L), agenda.upcoming.map { it.eventId })
    }

    @Test
    fun allDayEventStaysInTodayForItsWholeLocalDayWestOfUtc() {
        // All-day 2026-11-25: UTC-midnight bounds as the phone stores them.
        val allDay = WearCalendarEvent(
            eventId = 10L,
            title = "Holiday",
            startMillis = 1_795_564_800_000L, // 2026-11-25T00:00:00Z
            endMillis = 1_795_651_200_000L, // 2026-11-26T00:00:00Z
            allDay = true,
            timezone = "UTC",
        )
        val snapshot = WearCalendarSnapshot(events = listOf(allDay))
        // 2026-11-25 18:00 in America/Denver (MST, UTC-7) = 2026-11-26T01:00:00Z:
        // still the event's local day, so it must still be in today's agenda.
        val agenda = wearAgenda(snapshot, 1_795_654_800_000L, TimeZone.of("America/Denver"))
        assertEquals(listOf(10L), agenda.today.map { it.eventId })
        assertEquals(emptyList(), agenda.upcoming)
    }

    @Test
    fun allDayEventLeavesTodayAfterItsLocalDayEastOfUtc() {
        // All-day 2026-11-25: UTC-midnight bounds as the phone stores them.
        val allDay = WearCalendarEvent(
            eventId = 10L,
            title = "Holiday",
            startMillis = 1_795_564_800_000L, // 2026-11-25T00:00:00Z
            endMillis = 1_795_651_200_000L, // 2026-11-26T00:00:00Z
            allDay = true,
            timezone = "UTC",
        )
        val snapshot = WearCalendarSnapshot(events = listOf(allDay))
        // 2026-11-26 08:00 in Pacific/Kiritimati (UTC+14) = 2026-11-25T18:00:00Z:
        // the local day has moved past the event's day, so it must be gone.
        val agenda = wearAgenda(snapshot, 1_795_629_600_000L, TimeZone.of("Pacific/Kiritimati"))
        assertEquals(emptyList(), agenda.today)
        assertEquals(emptyList(), agenda.upcoming)
    }

    @Test
    fun emptySnapshotHasEmptyAgenda() {
        val agenda = wearAgenda(WearCalendarSnapshot(), 0L, TimeZone.UTC)
        assertEquals(emptyList(), agenda.today)
        assertEquals(emptyList(), agenda.upcoming)
    }

    @Test
    fun zeroDurationTimedEventIsLiveAtExactStartAndDroppedOncePast() {
        val now = 1_795_521_600_000L
        val snapshot = WearCalendarSnapshot(
            events = listOf(
                event(1L, now, now), // zero-duration at now
                event(2L, now - 1L, now - 1L), // zero-duration in the past
                event(3L, now - 3_600_000L, now), // normal event ending at now
            ),
        )
        val agenda = wearAgenda(snapshot, now, TimeZone.UTC)
        assertEquals(listOf(1L), agenda.today.map { it.eventId })
    }

    @Test
    fun zeroDurationAllDayEventStaysLiveForItsLocalDayWestOfUtc() {
        val nov25Utc = 1_795_564_800_000L // 2026-11-25T00:00:00Z
        val zeroAllDay = WearCalendarEvent(
            eventId = 20L,
            title = "Zero-duration all-day",
            startMillis = nov25Utc,
            endMillis = nov25Utc,
            allDay = true,
            timezone = "UTC",
        )
        val snapshot = WearCalendarSnapshot(events = listOf(zeroAllDay))
        // 2026-11-25 18:00 America/Denver = 2026-11-26T01:00:00Z
        val agenda = wearAgenda(snapshot, 1_795_654_800_000L, TimeZone.of("America/Denver"))
        assertEquals(listOf(20L), agenda.today.map { it.eventId })
    }

    @Test
    fun wearAllDayLastDateHandlesSingleMultiDayZeroAndNonMidnightSpans() {
        val nov25Utc = 1_795_564_800_000L
        val day = 86_400_000L
        val singleDay = WearCalendarEvent(
            eventId = 1L, title = "Single", startMillis = nov25Utc, endMillis = nov25Utc + day, allDay = true,
        )
        val multiDay = WearCalendarEvent(
            eventId = 2L, title = "Multi", startMillis = nov25Utc, endMillis = nov25Utc + 3 * day, allDay = true,
        )
        val zeroDay = WearCalendarEvent(
            eventId = 3L, title = "Zero", startMillis = nov25Utc, endMillis = nov25Utc, allDay = true,
        )
        assertEquals(kotlinx.datetime.LocalDate(2026, 11, 25), wearAllDayLastDate(singleDay))
        assertEquals(kotlinx.datetime.LocalDate(2026, 11, 27), wearAllDayLastDate(multiDay))
        assertEquals(kotlinx.datetime.LocalDate(2026, 11, 25), wearAllDayLastDate(zeroDay))
    }
}
