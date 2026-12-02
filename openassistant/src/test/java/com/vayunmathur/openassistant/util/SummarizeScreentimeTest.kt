package com.vayunmathur.openassistant.util

import com.vayunmathur.library.intents.screentime.AppUsageData
import com.vayunmathur.library.intents.screentime.ScreentimeUsageData
import com.vayunmathur.openassistant.domain.ASSISTANT_TOOL_SPECS
import com.vayunmathur.openassistant.domain.ToolRisk
import com.vayunmathur.openassistant.platform.formatUsageDuration
import com.vayunmathur.openassistant.platform.summarizeScreentimeUsage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pins the aggregates-only host summary for `screentime_get_usage`. */
class SummarizeScreentimeTest {

    @Test fun specIsReadOnlySnakeCase() {
        val spec = ASSISTANT_TOOL_SPECS.first { it.name == "screentime_get_usage" }
        assertEquals(ToolRisk.READ, spec.risk)
        assertEquals(emptyList(), spec.params.map { it.name })
    }

    @Test fun summarizesTotalAndTopAppsWithDurations() {
        val text = summarizeScreentimeUsage(
            ScreentimeUsageData(
                totalMillis = 5_400_000,
                apps = listOf(
                    AppUsageData("com.a.one", "One", 3_600_000),
                    AppUsageData("com.b.two", "Two", 1_800_000),
                ),
            ),
        )
        assertTrue(text.startsWith("Today: 1h 30m total"), text)
        assertTrue("One (com.a.one): 1h 0m" in text, text)
        assertTrue("Two (com.b.two): 30m" in text, text)
    }

    @Test fun hostCapsAtFiveAppsEvenIfProviderSentMore() {
        val apps = (1..8).map { AppUsageData("com.app.$it", "App$it", it * 60_000L) }
        val text = summarizeScreentimeUsage(ScreentimeUsageData(totalMillis = 1_000, apps = apps))
        assertEquals(5, text.lines().count { "(" in it })
    }

    @Test fun deniedAndEmptyAreTypedAndShort() {
        val denied = summarizeScreentimeUsage(
            ScreentimeUsageData(hasUsageAccess = false, error = "USAGE_ACCESS_NOT_GRANTED"),
        )
        assertTrue("usage access is not granted" in denied, denied)
        assertEquals(
            "No screen time recorded today (0m total)",
            summarizeScreentimeUsage(ScreentimeUsageData()),
        )
        assertFalse(denied.contains("event", ignoreCase = true))
    }

    @Test fun durationFormatting() {
        assertEquals("2h 15m", formatUsageDuration(8_100_000))
        assertEquals("45m", formatUsageDuration(2_700_000))
        assertEquals("30s", formatUsageDuration(30_000))
    }
}
