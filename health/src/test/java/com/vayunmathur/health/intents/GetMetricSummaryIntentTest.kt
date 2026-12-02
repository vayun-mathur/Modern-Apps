package com.vayunmathur.health.intents

import com.vayunmathur.health.data.RecordType
import com.vayunmathur.library.intents.health.HealthMetricSummaryData
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the validated, aggregate-only contract of `health_get_metric_summary`:
 * metric/range validation, cumulative-vs-point aggregation, display scaling
 * and rounding, the window arithmetic, and that the produced DTO has no
 * record-level fields.
 */
class GetMetricSummaryIntentTest {

    @Test
    fun parsesKnownMetricsCaseAndSeparatorInsensitively() {
        assertEquals(RecordType.Steps, parseHealthMetric("steps")?.recordType)
        assertEquals(RecordType.Sleep, parseHealthMetric(" Sleep ")?.recordType)
        assertEquals(RecordType.HeartRate, parseHealthMetric("heart-rate")?.recordType)
        assertEquals(RecordType.Weight, parseHealthMetric("WEIGHT")?.recordType)
        assertEquals(RecordType.Hydration, parseHealthMetric("hydration")?.recordType)
        assertNotNull(parseHealthMetric("calories_total"))
    }

    @Test
    fun rejectsUnknownAndDualSeriesMetrics() {
        assertNull(parseHealthMetric("blood_pressure"))
        assertNull(parseHealthMetric("fhir_records"))
        assertNull(parseHealthMetric(""))
        assertNull(parseHealthMetric("medications"))
    }

    @Test
    fun parsesRangesStrictly() {
        assertEquals(1, parseHealthRangeDays("today"))
        assertEquals(7, parseHealthRangeDays("7D"))
        assertEquals(30, parseHealthRangeDays(" 30d "))
        assertNull(parseHealthRangeDays("year"))
        assertNull(parseHealthRangeDays("all"))
        assertNull(parseHealthRangeDays(""))
    }

    @Test
    fun windowCoversRangeDaysEndingTomorrow() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 2)
        val (start, end) = healthWindowMillis(7, today, zone)
        assertEquals(LocalDate.of(2026, 11, 26).atStartOfDay(zone).toInstant().toEpochMilli(), start)
        assertEquals(LocalDate.of(2026, 12, 3).atStartOfDay(zone).toInstant().toEpochMilli(), end)
        val (todayStart, todayEnd) = healthWindowMillis(1, today, zone)
        assertEquals(today.atStartOfDay(zone).toInstant().toEpochMilli(), todayStart)
        assertEquals(end, todayEnd)
    }

    @Test
    fun cumulativeSummaryReportsTotalAndPerDayAverage() {
        val spec = parseHealthMetric("steps")!!
        val summary = buildHealthMetricSummary(
            spec = spec, range = "7d",
            windowStartMillis = 1_000L, windowEndMillis = 2_000L, windowDays = 7,
            aggregates = HealthWindowAggregates(
                latestValue = 8200.0, min = 100.0, max = 9000.0,
                total = 14000.0, recordCount = 12, daysWithData = 5,
            ),
        )
        assertTrue(summary.cumulative)
        assertEquals(14000.0, summary.total)
        assertEquals(2000.0, summary.average)
        assertEquals(8200.0, summary.latestValue)
        assertEquals(12, summary.recordCount)
        assertEquals(5, summary.daysWithData)
        assertNull(summary.error)
    }

    @Test
    fun pointSummaryReportsMeanAndNoTotal() {
        val spec = parseHealthMetric("weight")!!
        val summary = buildHealthMetricSummary(
            spec = spec, range = "30d",
            windowStartMillis = 1_000L, windowEndMillis = 2_000L, windowDays = 30,
            aggregates = HealthWindowAggregates(
                latestValue = 72.567, average = 72.251, min = 71.0, max = 73.0,
                total = 999.0, recordCount = 4, daysWithData = 4,
            ),
        )
        assertFalse(summary.cumulative)
        assertNull(summary.total)
        assertEquals(72.25, summary.average)
        assertEquals(72.57, summary.latestValue)
        assertEquals("kg", summary.unit)
    }

    @Test
    fun heightIsScaledFromMetresToCentimetres() {
        val spec = parseHealthMetric("height")!!
        val summary = buildHealthMetricSummary(
            spec = spec, range = "today",
            windowStartMillis = 1_000L, windowEndMillis = 2_000L, windowDays = 1,
            aggregates = HealthWindowAggregates(latestValue = 1.75, average = 1.75, recordCount = 1, daysWithData = 1),
        )
        assertEquals(175.0, summary.latestValue)
        assertEquals("cm", summary.unit)
    }

    @Test
    fun emptyWindowStaysAggregateOnlyAndSmall() {
        val spec = parseHealthMetric("sleep")!!
        val summary: HealthMetricSummaryData = buildHealthMetricSummary(
            spec = spec, range = "7d",
            windowStartMillis = 1_000L, windowEndMillis = 2_000L, windowDays = 7,
            aggregates = HealthWindowAggregates(total = 0.0),
        )
        assertEquals(0, summary.recordCount)
        val encoded = Json.encodeToString(HealthMetricSummaryData.serializer(), summary)
        val keys = Json.parseToJsonElement(encoded).jsonObject.keys
        assertFalse(keys.any { it in setOf("id", "records", "values", "startTime", "endTime", "metadata") })
        assertTrue(encoded.length < 400)
    }
}
