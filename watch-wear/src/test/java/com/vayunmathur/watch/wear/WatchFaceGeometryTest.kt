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
    }

    @Test
    fun `half past six puts hour hand halfway to seven`() {
        val time = ZonedDateTime.of(2026, 1, 1, 6, 30, 0, 0, zone)
        assertEquals(195f, WatchFaceGeometry.hourAngleDegrees(time))
        assertEquals(180f, WatchFaceGeometry.minuteAngleDegrees(time))
        assertEquals("6:30", WatchFaceGeometry.digitalTime(time))
    }

    @Test
    fun `fractions stay within the ring`() {
        val time = ZonedDateTime.of(2026, 1, 1, 23, 59, 59, 0, zone)
        assertTrue(WatchFaceGeometry.hourFraction(time) in 0f..1f)
        assertTrue(WatchFaceGeometry.minuteFraction(time) in 0f..1f)
        assertTrue(WatchFaceGeometry.halfDayFraction(time) in 0f..1f)
    }

    @Test
    fun `catalogue has five faces with distinct labels`() {
        assertEquals(5, WatchFaceSpec.entries.size)
        assertEquals(5, WatchFaceSpec.entries.map { it.labelRes }.distinct().size)
        assertEquals(2, WatchFaceSpec.entries.count { it.isDigital })
    }
}
