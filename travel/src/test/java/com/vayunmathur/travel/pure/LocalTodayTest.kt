package com.vayunmathur.travel.pure

import com.vayunmathur.travel.ui.todayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/**
 * Pins the "no past dates" gate: the search forms clamp departure /
 * check-in dates against the traveller's local today ([todayIn] behind
 * `todayLocal()`), not the UTC date. Fixed instants keep the host JVM
 * deterministic; the old UTC rule is asserted inline where it differs.
 */
class LocalTodayTest {

    @Test
    fun eveningWestOfUtcKeepsLocalToday() {
        // 2026-11-30 19:30 in Denver (MST, UTC-7) is already Dec 1 in UTC.
        val instant = Instant.parse("2026-12-01T02:30:00Z")
        val denver = TimeZone.of("America/Denver")
        assertEquals(LocalDate(2026, 11, 30), todayIn(denver, instant))
        // The old UTC gate used Dec 1, disabling today (Nov 30) in the picker
        // and failing `depart >= today`, so tonight's flight was unbookable.
        assertEquals(LocalDate(2026, 12, 1), todayIn(TimeZone.UTC, instant))
        assertTrue(LocalDate(2026, 11, 30) >= todayIn(denver, instant))
        assertFalse(LocalDate(2026, 11, 30) >= todayIn(TimeZone.UTC, instant))
    }

    @Test
    fun morningEastOfUtcUsesLocalToday() {
        // 2026-12-01 00:30 in Tokyo (UTC+9) is still Nov 30 in UTC; the UTC
        // gate let yesterday's (Nov 30) departure pass as "not past".
        val instant = Instant.parse("2026-11-30T15:30:00Z")
        val tokyo = TimeZone.of("Asia/Tokyo")
        assertEquals(LocalDate(2026, 12, 1), todayIn(tokyo, instant))
        assertEquals(LocalDate(2026, 11, 30), todayIn(TimeZone.UTC, instant))
        assertFalse(LocalDate(2026, 11, 30) >= todayIn(tokyo, instant))
    }

    @Test
    fun halfHourZoneRollsAtLocalMidnight() {
        // 19:00Z is 00:30 the next day in Kolkata (UTC+5:30).
        val instant = Instant.parse("2026-11-30T19:00:00Z")
        assertEquals(LocalDate(2026, 12, 1), todayIn(TimeZone.of("Asia/Kolkata"), instant))
        assertEquals(LocalDate(2026, 11, 30), todayIn(TimeZone.UTC, instant))
    }

    @Test
    fun utcZoneMatchesUtcDate() {
        val instant = Instant.parse("2026-12-01T02:30:00Z")
        assertEquals(LocalDate(2026, 12, 1), todayIn(TimeZone.UTC, instant))
    }
}
