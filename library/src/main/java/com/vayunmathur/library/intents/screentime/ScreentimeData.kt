package com.vayunmathur.library.intents.screentime

import kotlinx.serialization.Serializable

/**
 * Cross-app payload for the Screentime app's usage-summary intent.
 *
 * Aggregates only, by design: today's total foreground time plus the top
 * apps by duration. There is deliberately no per-event, per-hour, or
 * per-session field anywhere in this contract — raw usage events never
 * cross to another app.
 */

/** Query for [ScreentimeUsageData]: how many top apps to return (clamped provider-side). */
@Serializable
data class ScreentimeUsageQuery(
    /** Requested top-app count; the provider clamps this to 1..5. */
    val limit: Int = MAX_TOP_APPS,
) {
    /** Bounds for [limit]. */
    companion object {
        /** Hard cap on returned apps, whatever the caller asks for. */
        const val MAX_TOP_APPS = 5

        /** Default and maximum label length the provider emits. */
        const val MAX_LABEL_CHARS = 60
    }
}

/** One app's aggregated foreground time for today. */
@Serializable
data class AppUsageData(
    val packageName: String,
    /** Display label, truncated provider-side to [ScreentimeUsageQuery.MAX_LABEL_CHARS]. */
    val label: String,
    /** Total foreground milliseconds today (aggregate, not individual sessions). */
    val totalMillis: Long,
)

/** Today's screen-time summary: one total plus at most [ScreentimeUsageQuery.MAX_TOP_APPS] apps. */
@Serializable
data class ScreentimeUsageData(
    /** Total foreground milliseconds today across all apps. */
    val totalMillis: Long = 0,
    /** Top apps by [AppUsageData.totalMillis], descending; at most 5 entries. */
    val apps: List<AppUsageData> = emptyList(),
    /** False when usage access is not granted; [apps] and [totalMillis] are then empty/zero. */
    val hasUsageAccess: Boolean = true,
    /** Typed failure (e.g. `USAGE_ACCESS_NOT_GRANTED`), or null on success. */
    val error: String? = null,
)
