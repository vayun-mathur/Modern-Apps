package com.vayunmathur.library.wearlink.calendar

import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearCalendarProtocolTest {

    private fun event(
        id: Long,
        start: Long,
        end: Long = start + 3_600_000L,
        title: String = "Event $id",
        allDay: Boolean = false,
        canModify: Boolean = true,
        isRecurring: Boolean = false,
    ) = WearCalendarEvent(
        eventId = id,
        title = title,
        location = "Room $id",
        calendarName = "Personal",
        color = 7,
        startMillis = start,
        endMillis = end,
        allDay = allDay,
        timezone = "UTC",
        canModify = canModify,
        isRecurring = isRecurring,
    )

    @Test
    fun additiveEventAndOpFieldsAreWireCompatible() {
        val legacyEventJson =
            """{"eventId":42,"title":"Standup","startMillis":2500,"endMillis":6100}"""
        val decodedEvent = WearCalendarProtocol.json.decodeFromString<WearCalendarEvent>(legacyEventJson)
        assertTrue(decodedEvent.canModify)
        assertFalse(decodedEvent.isRecurring)

        val legacyOpJson = """{"kind":"delete_event","eventId":42}"""
        val decodedOp = WearCalendarProtocol.json.decodeFromString<WearCalendarOp>(legacyOpJson)
        assertEquals(42L, decodedOp.eventId)
        assertEquals(0L, decodedOp.startMillis)

        val recurringReadOnly = event(id = 7L, start = 2_000L, canModify = false, isRecurring = true)
        val roundTripped = WearCalendarProtocol.json.decodeFromString<WearCalendarEvent>(
            WearCalendarProtocol.json.encodeToString(recurringReadOnly),
        )
        assertFalse(roundTripped.canModify)
        assertTrue(roundTripped.isRecurring)

        val opWithStart = WearCalendarOp(eventId = 7L, startMillis = 2_000L)
        val roundTrippedOp = WearCalendarProtocol.json.decodeFromString<WearCalendarOp>(
            WearCalendarProtocol.json.encodeToString(opWithStart),
        )
        assertEquals(opWithStart, roundTrippedOp)
    }

    @Test
    fun buildWearSnapshotDeduplicatesByEventIdAndStartMillis() {
        val snapshot = buildWearSnapshot(
            candidates = listOf(
                event(id = 10L, start = 5_000L, end = 6_000L, title = "First"),
                event(id = 10L, start = 5_000L, end = 6_000L, title = "Duplicate"),
                event(id = 10L, start = 9_000L, end = 10_000L, title = "Second occurrence"),
            ),
            generatedAtMillis = 1_000L,
            windowStartMillis = 1_000L,
            windowEndMillis = 20_000L,
        )
        assertEquals(2, snapshot.events.size)
        assertEquals(listOf(5_000L, 9_000L), snapshot.events.map { it.startMillis })
    }

    @Test
    fun buildWearSnapshotKeepsZeroDurationAtWindowStartAndDropsEndedOrOutOfWindow() {
        val windowStart = 10_000L
        val windowEnd = 20_000L
        val snapshot = buildWearSnapshot(
            candidates = listOf(
                event(id = 1L, start = 9_999L, end = 9_999L), // zero-duration before window
                event(id = 2L, start = 5_000L, end = 10_000L), // ended at exact windowStart
                event(id = 3L, start = 10_000L, end = 10_000L), // zero-duration AT windowStart
                event(id = 4L, start = 15_000L, end = 15_000L), // zero-duration inside window
                event(id = 5L, start = 20_000L, end = 20_000L), // zero-duration AT exclusive windowEnd
            ),
            generatedAtMillis = windowStart,
            windowStartMillis = windowStart,
            windowEndMillis = windowEnd,
        )
        assertEquals(listOf(3L, 4L), snapshot.events.map { it.eventId })
    }

    @Test
    fun buildWearSnapshotKeepsTodaysZeroDurationAllDayEventWestOfUtc() {
        // 2026-11-25 00:00:00Z
        val nov25Utc = 1_795_564_800_000L
        val nov24Utc = nov25Utc - 86_400_000L
        // America/Los_Angeles (UTC-8) midnight on 2026-11-25 = 2026-11-25 08:00:00Z
        val laWindowStart = nov25Utc + 8 * 3_600_000L
        val laWindowEnd = laWindowStart + 30L * 86_400_000L

        val snapshot = buildWearSnapshot(
            candidates = listOf(
                event(id = 1L, start = nov24Utc, end = nov24Utc, allDay = true), // yesterday zero-duration
                event(id = 2L, start = nov25Utc, end = nov25Utc, allDay = true), // today zero-duration
            ),
            generatedAtMillis = laWindowStart + 3_600_000L,
            windowStartMillis = laWindowStart,
            windowEndMillis = laWindowEnd,
        )
        assertEquals(listOf(2L), snapshot.events.map { it.eventId })
    }
}
