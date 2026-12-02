package com.vayunmathur.screentime.domain

import com.vayunmathur.library.intents.screentime.ScreentimeUsageData
import com.vayunmathur.library.intents.screentime.ScreentimeUsageQuery
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pins the aggregates-only contract of the assistant usage summary: today's
 * total plus at most five apps with durations — never per-event raw data.
 */
class ScreentimeUsageSummaryTest {

    private val perApp = mapOf(
        "com.a.one" to 3_600_000L,
        "com.b.two" to 1_800_000L,
        "com.c.three" to 900_000L,
        "com.d.four" to 600_000L,
        "com.e.five" to 300_000L,
        "com.f.six" to 60_000L,
        "com.g.zero" to 0L,
        "com.h.negative" to -5L,
    )

    @Test fun capsTopAppsAtFiveHoweverLargeTheRequest() {
        val summary = buildUsageSummary(perApp, { it }, requestedLimit = 100)
        assertEquals(ScreentimeUsageQuery.MAX_TOP_APPS, summary.apps.size)
        assertEquals(
            listOf("com.a.one", "com.b.two", "com.c.three", "com.d.four", "com.e.five"),
            summary.apps.map { it.packageName },
        )
    }

    @Test fun totalIsTodaysTotalAcrossAllAppsNotJustTopFive() {
        val summary = buildUsageSummary(perApp, { it }, requestedLimit = 5)
        assertEquals(3_600_000L + 1_800_000L + 900_000L + 600_000L + 300_000L + 60_000L, summary.totalMillis)
    }

    @Test fun limitClampsToAtLeastOneAndLabelsTruncate() {
        val one = buildUsageSummary(perApp, { "x".repeat(100) }, requestedLimit = 0)
        assertEquals(1, one.apps.size)
        assertEquals(ScreentimeUsageQuery.MAX_LABEL_CHARS, one.apps[0].label.length)
        val blank = buildUsageSummary(mapOf("com.a.one" to 1L), { "" }, requestedLimit = 5)
        assertEquals("com.a.one", blank.apps[0].label)
    }

    @Test fun excludesSelfAndDropsNonPositiveDurations() {
        val summary = buildUsageSummary(perApp, { it }, requestedLimit = 5, excludedPackage = "com.a.one")
        assertFalse(summary.apps.any { it.packageName == "com.a.one" })
        assertFalse(summary.apps.any { it.totalMillis <= 0 })
        // Total still counts every app's real use, including the excluded one.
        assertTrue(summary.totalMillis > summary.apps.sumOf { it.totalMillis })
    }

    @Test fun wireShapeHasOnlyAggregateFields() {
        val summary = buildUsageSummary(perApp, { "App" }, requestedLimit = 5)
        val root = Json.encodeToJsonElement(
            ScreentimeUsageData.serializer(), summary,
        ).jsonObject
        assertTrue(root.keys.all { it in setOf("totalMillis", "apps", "hasUsageAccess", "error") }, "${root.keys}")
        assertEquals(setOf("totalMillis", "apps"), root.keys intersect setOf("totalMillis", "apps"))
        val app = root.getValue("apps").let {
            (it as kotlinx.serialization.json.JsonArray)[0].jsonObject
        }
        assertEquals(setOf("packageName", "label", "totalMillis"), app.keys)
        // No raw-data field names may ever appear in the wire shape.
        val wire = root.toString()
        for (banned in listOf("event", "timestamp", "startMillis", "endMillis", "hour", "session")) {
            assertFalse(banned in wire.lowercase(), "wire leaks '$banned': $wire")
        }
    }

    @Test fun deniedSummaryIsTypedAndEmpty() {
        val denied = usageAccessDeniedSummary()
        assertFalse(denied.hasUsageAccess)
        assertEquals("USAGE_ACCESS_NOT_GRANTED", denied.error)
        assertEquals(0L, denied.totalMillis)
        assertTrue(denied.apps.isEmpty())
    }
}
