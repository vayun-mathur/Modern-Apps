package com.vayunmathur.astronomy.intents

import com.vayunmathur.astronomy.data.BuiltInCatalogs
import com.vayunmathur.library.intents.astronomy.MAX_TONIGHT_SUMMARY_CHARS
import com.vayunmathur.library.intents.astronomy.TonightQuery
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TonightSummaryTest {
    private val formatter = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneOffset.UTC)
    private val formatTime: (Long) -> String = { formatter.format(Instant.ofEpochMilli(it)) }

    @Test
    fun summaryShapeIsSingleLineCappedText() {
        val earth = BuiltInCatalogs.orbital.first { it.id == "EARTH" }
        val summary =
            buildTonightSummary(
                latDeg = 40.7128,
                lonDeg = -74.0060,
                nowMillis = Instant.parse("2025-06-21T12:00:00Z").toEpochMilli(),
                planets = BuiltInCatalogs.orbital,
                earth = earth,
                formatTime = formatTime,
            )
        assertTrue(summary.startsWith("Tonight: Sun: sunrise "), summary)
        assertTrue(summary.contains("sunset "), summary)
        assertTrue(summary.contains("Moon: "), summary)
        assertTrue(summary.contains("% lit"), summary)
        assertFalse(summary.contains("\n"), summary)
        assertTrue(summary.length <= MAX_TONIGHT_SUMMARY_CHARS, "len=${summary.length}")
        // No ephemeris table: at most the capped highlight planets are named.
        val planetSegment = summary.substringAfter("Visible planets: ", "")
        if (planetSegment.isNotBlank()) {
            assertTrue(planetSegment.count { it == ',' } <= MAX_TONIGHT_PLANETS - 1, summary)
            assertTrue(planetSegment.contains("mag "), summary)
        }
    }

    @Test
    fun capTruncatesLongText() {
        val capped = capTonightSummary("x".repeat(MAX_TONIGHT_SUMMARY_CHARS + 500))
        assertEquals(MAX_TONIGHT_SUMMARY_CHARS, capped.length)
        assertTrue(capped.endsWith("..."))
        assertEquals("short", capTonightSummary("short"))
    }

    @Test
    fun locationValidationRejectsPartialAndOutOfRange() {
        assertTrue(
            resolveTonightLocation(TonightQuery(latitude = 10.0), null, null)
                is TonightLocationResult.Rejected,
        )
        assertTrue(
            resolveTonightLocation(TonightQuery(91.0, 0.0), null, null)
                is TonightLocationResult.Rejected,
        )
        assertTrue(
            resolveTonightLocation(TonightQuery(0.0, -181.0), null, null)
                is TonightLocationResult.Rejected,
        )
        assertTrue(
            resolveTonightLocation(TonightQuery(Double.NaN, 0.0), null, null)
                is TonightLocationResult.Rejected,
        )
        assertTrue(
            resolveTonightLocation(TonightQuery(), null, null)
                is TonightLocationResult.Rejected,
        )
    }

    @Test
    fun locationFallsBackToSavedAndExplicitWins() {
        val saved = resolveTonightLocation(TonightQuery(), 40.0, -74.0)
        assertEquals(TonightLocationResult.Resolved(40.0, -74.0), saved)
        val explicit = resolveTonightLocation(TonightQuery(1.0, 2.0), 40.0, -74.0)
        assertEquals(TonightLocationResult.Resolved(1.0, 2.0), explicit)
        assertEquals(
            TonightLocationResult.Resolved(-90.0, 180.0),
            resolveTonightLocation(TonightQuery(-90.0, 180.0), null, null),
        )
    }
}
