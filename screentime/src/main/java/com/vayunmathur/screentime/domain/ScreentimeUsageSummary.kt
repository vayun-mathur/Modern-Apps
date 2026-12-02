package com.vayunmathur.screentime.domain

import com.vayunmathur.library.intents.screentime.AppUsageData
import com.vayunmathur.library.intents.screentime.ScreentimeUsageData
import com.vayunmathur.library.intents.screentime.ScreentimeUsageQuery

/**
 * Builds the aggregates-only usage summary the assistant intent returns.
 *
 * Pure aggregation over per-package foreground totals: entries are filtered
 * to positive durations, sorted by duration (package name breaks ties, so
 * the order is deterministic), and capped at
 * [ScreentimeUsageQuery.MAX_TOP_APPS] however large [requestedLimit] is.
 * [totalMillis][ScreentimeUsageData.totalMillis] is today's total across
 * every package, not just the shown top apps. No timestamps, hour buckets,
 * or individual sessions are ever produced.
 */
fun buildUsageSummary(
    perAppMillis: Map<String, Long>,
    labelFor: (String) -> String,
    requestedLimit: Int,
    excludedPackage: String? = null,
): ScreentimeUsageData {
    val limit = requestedLimit.coerceIn(1, ScreentimeUsageQuery.MAX_TOP_APPS)
    val positive = perAppMillis.filterValues { it > 0 }
    val apps = positive.entries
        .filter { it.key != excludedPackage }
        .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
        .take(limit)
        .map { (packageName, millis) ->
            AppUsageData(
                packageName = packageName,
                label = labelFor(packageName)
                    .take(ScreentimeUsageQuery.MAX_LABEL_CHARS)
                    .ifBlank { packageName },
                totalMillis = millis,
            )
        }
    return ScreentimeUsageData(
        totalMillis = positive.values.sum(),
        apps = apps,
        hasUsageAccess = true,
    )
}

/** The typed empty summary returned when usage access is not granted. */
fun usageAccessDeniedSummary(): ScreentimeUsageData = ScreentimeUsageData(
    totalMillis = 0,
    apps = emptyList(),
    hasUsageAccess = false,
    error = "USAGE_ACCESS_NOT_GRANTED",
)
