package com.vayunmathur.openassistant.platform

import com.vayunmathur.library.intents.health.HealthMetricSummaryData
import com.vayunmathur.openassistant.domain.ASSISTANT_TOOL_SPECS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Pins the host side of `health_get_metric_summary`: the tool is catalogued
 * as a read, and its summarizer renders aggregates only — one short line, no
 * record-level fields, typed errors and empty windows.
 */
class HealthMetricSummaryTest {

    @Test
    fun toolIsCatalogued() {
        val spec = ASSISTANT_TOOL_SPECS.firstOrNull { it.name == "health_get_metric_summary" }
        assertNotNull(spec)
        assertEquals(listOf("metric", "range"), spec.params.map { it.name })
        assertTrue(spec.params.first().required)
        assertFalse(spec.params.last().required)
    }

    @Test
    fun summarizesCumulativeMetricInOneShortLine() {
        val out = summarizeHealthMetric(
            HealthMetricSummaryData(
                metric = "steps", range = "7d", unit = "steps", cumulative = true,
                latestValue = 8200.0, average = 2000.0, min = 100.0, max = 9000.0,
                total = 14000.0, recordCount = 12, daysWithData = 5,
            ),
        )
        assertTrue(out.startsWith("steps (last 7 days):"), out)
        assertTrue("latest 8200 steps" in out, out)
        assertTrue("avg/day 2000 steps" in out, out)
        assertTrue("total 14000 steps" in out, out)
        assertTrue("12 records over 5 day(s)" in out, out)
        assertTrue(out.length <= 300, "was ${out.length}")
    }

    @Test
    fun summarizesPointMetricWithoutTotal() {
        val out = summarizeHealthMetric(
            HealthMetricSummaryData(
                metric = "weight", range = "30d", unit = "kg",
                latestValue = 72.57, average = 72.25, min = 71.0, max = 73.0,
                recordCount = 4, daysWithData = 4,
            ),
        )
        assertTrue("latest 72.57 kg" in out, out)
        assertTrue("avg 72.25 kg" in out, out)
        assertFalse("total" in out, out)
        assertTrue(out.length <= 300)
    }

    @Test
    fun emptyAndErrorSummariesAreTyped() {
        assertEquals(
            "No sleep data in the last 7 days.",
            summarizeHealthMetric(HealthMetricSummaryData(metric = "sleep", range = "7d", unit = "hr")),
        )
        val error = summarizeHealthMetric(
            HealthMetricSummaryData(metric = "x", range = "7d", unit = "", error = "unknown health metric 'x'"),
        )
        assertTrue(error.startsWith("Error: health summary unavailable"), error)
        assertTrue(error.length <= 300)
    }

    @Test
    fun formatsValuesWithoutTrailingZeros() {
        assertEquals("8000", formatHealthValue(8000.0))
        assertEquals("7.5", formatHealthValue(7.5))
        assertEquals("72.25", formatHealthValue(72.25))
        assertEquals("0", formatHealthValue(0.0))
    }
}
