package com.vayunmathur.library.intents.health

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The health IPC DTOs travel as JSON over the `AssistantIntent` binder.
 * These pin the aggregate-only contract: a summary round-trips unchanged
 * and its JSON carries no record-level keys (no ids, no per-record
 * timestamps or values, no lists).
 */
class HealthMetricDataTest {

    private val json = Json

    @Test
    fun query_roundTrips_withDefaultRange() {
        val original = HealthMetricQuery(metric = "steps")
        val decoded = json.decodeFromString(
            HealthMetricQuery.serializer(),
            json.encodeToString(HealthMetricQuery.serializer(), original),
        )
        assertEquals(original, decoded)
        assertEquals("7d", decoded.range)
    }

    @Test
    fun summary_roundTrips() {
        val original = HealthMetricSummaryData(
            metric = "steps",
            range = "7d",
            unit = "steps",
            cumulative = true,
            latestValue = 8200.0,
            average = 2000.0,
            min = 100.0,
            max = 9000.0,
            total = 14000.0,
            recordCount = 12,
            daysWithData = 5,
            windowStartMillis = 1_000L,
            windowEndMillis = 2_000L,
        )
        val decoded = json.decodeFromString(
            HealthMetricSummaryData.serializer(),
            json.encodeToString(HealthMetricSummaryData.serializer(), original),
        )
        assertEquals(original, decoded)
    }

    @Test
    fun summary_json_hasOnlyAggregateKeys() {
        val encoded = json.encodeToString(
            HealthMetricSummaryData.serializer(),
            HealthMetricSummaryData(
                metric = "weight", range = "30d", unit = "kg",
                latestValue = 72.5, average = 72.25, min = 71.0, max = 73.0,
                recordCount = 4, daysWithData = 4,
                windowStartMillis = 1_000L, windowEndMillis = 2_000L,
            ),
        )
        val keys = json.parseToJsonElement(encoded).jsonObject.keys
        // Default-valued fields are omitted from the wire; every present key
        // must be one of the aggregate keys below.
        val allowed = setOf(
            "metric", "range", "unit", "cumulative", "latestValue", "average",
            "min", "max", "total", "recordCount", "daysWithData",
            "windowStartMillis", "windowEndMillis", "error",
        )
        assertTrue(keys.all { it in allowed }, "unexpected keys: ${keys - allowed}")
        assertTrue("latestValue" in keys && "average" in keys)
        // No record-level surface: no ids, no per-record time/value fields, no lists.
        assertFalse(keys.any { it.contains("record") && it != "recordCount" })
        assertFalse(keys.any { it in setOf("id", "records", "values", "startTime", "endTime", "metadata") })
        assertTrue(encoded.length < 400, "summary JSON must stay small, was ${encoded.length}")
    }
}
