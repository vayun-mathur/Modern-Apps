package com.vayunmathur.news.domain

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class DateParsingTest {
    @Test fun dateOnlyIsoParsesAsMidnightUtc() {
        // W3C Datetime permits the date-only form YYYY-MM-DD in feed and article metadata.
        val parsed = DateParsing.parseMillis("2026-11-22")
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-11-22T00:00:00Z").toEpochMilli(), parsed)
    }

    @Test fun offsetLessIsoDateTimeParsesAsUtc() {
        val parsed = DateParsing.parseMillis("2026-11-22T09:30:00")
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-11-22T09:30:00Z").toEpochMilli(), parsed)
    }

    @Test fun existingFormatsStillParse() {
        assertEquals(
            Instant.parse("2026-11-22T09:30:00Z").toEpochMilli(),
            DateParsing.parseMillis("2026-11-22T09:30:00Z"),
        )
        assertEquals(
            Instant.parse("2026-11-22T09:30:00Z").toEpochMilli(),
            DateParsing.parseMillis("2026-11-22 09:30:00"),
        )
        assertEquals(null, DateParsing.parseMillis("not a date"))
        assertEquals(null, DateParsing.parseMillis(""))
        assertEquals(null, DateParsing.parseMillis(null))
    }
}
