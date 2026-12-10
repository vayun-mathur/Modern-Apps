package com.vayunmathur.everysync

import com.vayunmathur.everysync.data.VaultKeyStore
import com.vayunmathur.everysync.data.sink.CalendarSink
import com.vayunmathur.everysync.domain.format.ICalendar
import com.vayunmathur.everysync.domain.format.VCard
import com.vayunmathur.everysync.sync.SnapshotKeyStore
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EverysyncBugRegressionTest {

    @Test
    fun parseDurationMillisHandlesStandardRfc5545Durations() {
        assertEquals(3_600_000L, CalendarSink.parseDurationMillis("P3600S"))
        assertEquals(5_400_000L, CalendarSink.parseDurationMillis("PT1H30M"))
        assertEquals(86_400_000L, CalendarSink.parseDurationMillis("P1D"))
        assertEquals(7 * 86_400_000L, CalendarSink.parseDurationMillis("P1W"))
        assertEquals(((2L * 24 + 3) * 60 + 4) * 60_000L + 5_000L, CalendarSink.parseDurationMillis("P2DT3H4M5S"))
        assertNull(CalendarSink.parseDurationMillis(""))
        assertNull(CalendarSink.parseDurationMillis("P"))
        assertNull(CalendarSink.parseDurationMillis("invalid"))
    }

    @Test
    fun keyStoreUnsealRejectsCorruptHugeChunkLengthWithoutOom() {
        // 4-byte length prefix = 0x70000000 (1.87 GB) with only 8 bytes total.
        val bogus = byteArrayOf(0x70, 0x00, 0x00, 0x00, 1, 2, 3, 4)
        assertNull(SnapshotKeyStore.unseal(bogus))
        assertNull(VaultKeyStore.unseal("v1:" + Base64.encode(bogus)))
        // Negative length prefix = 0xFFFFFFFF
        val neg = byteArrayOf(-1, -1, -1, -1, 1, 2, 3, 4)
        assertNull(SnapshotKeyStore.unseal(neg))
        assertNull(VaultKeyStore.unseal("v1:" + Base64.encode(neg)))
    }

    @Test
    fun icalendarAndVCardUnfoldPreserveLeadingSpaceAfterFold() {
        val ics = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:u1\r\nSUMMARY:Hello\r\n  world\r\n" +
            "DTSTART:20240102T030405Z\r\nDTEND:20240102T040405Z\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        assertEquals("Hello world", ICalendar.parse(ics, "cal").single().summary)

        val vcf = "BEGIN:VCARD\r\nUID:c1\r\nFN:Jane\r\n  Doe\r\nEND:VCARD\r\n"
        assertEquals("Jane Doe", VCard.parse(vcf).displayName)
    }
}
