package com.vayunmathur.watch.wear

import com.vayunmathur.watch.wear.domain.WatchFaceGeometry
import com.vayunmathur.watch.wear.service.WatchFaceSpec
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WatchFaceGeometryTest {
    private val zone: ZoneId = ZoneId.of("UTC")

    @Test
    fun `midnight is twelve with all hands up`() {
        val time = ZonedDateTime.of(2026, 1, 1, 0, 0, 0, 0, zone)
        assertEquals(0f, WatchFaceGeometry.hourAngleDegrees(time))
        assertEquals(0f, WatchFaceGeometry.minuteAngleDegrees(time))
        assertEquals("12:00", WatchFaceGeometry.digitalTime(time))
        assertEquals("00:00", WatchFaceGeometry.digitalTime(time, is24Hour = true))
    }

    @Test
    fun `half past six puts hour hand halfway to seven`() {
        val time = ZonedDateTime.of(2026, 1, 1, 6, 30, 0, 0, zone)
        assertEquals(195f, WatchFaceGeometry.hourAngleDegrees(time))
        assertEquals(180f, WatchFaceGeometry.minuteAngleDegrees(time))
        assertEquals("6:30", WatchFaceGeometry.digitalTime(time))
        assertEquals("06:30", WatchFaceGeometry.digitalTime(time, is24Hour = true))
        val evening = ZonedDateTime.of(2026, 1, 1, 18, 30, 0, 0, zone)
        assertEquals("6:30", WatchFaceGeometry.digitalTime(evening, is24Hour = false))
        assertEquals("18:30", WatchFaceGeometry.digitalTime(evening, is24Hour = true))
    }

    @Test
    fun `fractions stay within the ring`() {
        val time = ZonedDateTime.of(2026, 1, 1, 23, 59, 59, 0, zone)
        assertTrue(WatchFaceGeometry.hourFraction(time) in 0f..1f)
        assertTrue(WatchFaceGeometry.minuteFraction(time) in 0f..1f)
        assertTrue(WatchFaceGeometry.halfDayFraction(time) in 0f..1f)
    }

    @Test
    fun `catalogue has thirty four faces with distinct labels`() {
        assertEquals(34, WatchFaceSpec.entries.size)
        assertEquals(
            34,
            WatchFaceSpec.entries
                .map { it.labelRes }
                .distinct()
                .size,
        )
        assertEquals(
            34,
            WatchFaceSpec.entries
                .map { it.style }
                .distinct()
                .size,
        )
    }

    @Test
    fun `word time and date line come from the clock`() {
        val time = ZonedDateTime.of(2026, 1, 5, 6, 30, 0, 0, zone)
        assertEquals("SIX 30", WatchFaceGeometry.wordTime(time))
        assertEquals("06:30", WatchFaceGeometry.digitalTimePadded(time))
        assertTrue(WatchFaceGeometry.dateLine(time).startsWith("MON"))
        assertEquals(180f, WatchFaceGeometry.arcSweepDegrees(0.5f))
        assertTrue(WatchFaceGeometry.dayFraction(time) in 0f..1f)
    }

    @Test
    fun `hourSegment guards non-positive segments and steppedSecondAngleDegrees snaps to whole seconds`() {
        val time = ZonedDateTime.of(2026, 1, 5, 6, 30, 10, 500_000_000, zone)
        assertEquals(0, WatchFaceGeometry.hourSegment(time, 0))
        assertEquals(0, WatchFaceGeometry.hourSegment(time, -4))
        assertEquals(2, WatchFaceGeometry.hourSegment(time, 4))
        assertEquals(63f, WatchFaceGeometry.secondAngleDegrees(time))
        assertEquals(60f, WatchFaceGeometry.steppedSecondAngleDegrees(time))
    }
}
