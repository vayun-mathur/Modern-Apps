package com.vayunmathur.camera.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class ExifTimestampTest {

    @Test
    fun formatOffsetCoversNegativeZeroAndHalfHourZones() {
        assertEquals("-08:00", ExifTimestamp.formatOffset(-8 * 3_600_000))
        assertEquals("+00:00", ExifTimestamp.formatOffset(0))
        assertEquals("+05:30", ExifTimestamp.formatOffset((5 * 60 + 30) * 60_000))
        assertEquals("-03:30", ExifTimestamp.formatOffset(-(3 * 60 + 30) * 60_000))
        assertEquals("+14:00", ExifTimestamp.formatOffset(20 * 3_600_000))
        assertEquals("-14:00", ExifTimestamp.formatOffset(-20 * 3_600_000))
    }

    @Test
    fun formatDateTimeUsesExifColonLayout() {
        assertEquals("2026:12:10 18:04:09", ExifTimestamp.formatDateTime(2026, 12, 10, 18, 4, 9))
        assertEquals("2026:01:05 00:00:00", ExifTimestamp.formatDateTime(2026, 1, 5, 0, 0, 0))
    }
}
