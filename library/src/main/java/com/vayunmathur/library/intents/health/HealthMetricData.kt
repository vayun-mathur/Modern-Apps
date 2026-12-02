package com.vayunmathur.library.intents.health

import kotlinx.serialization.Serializable

/**
 * Query for the Health app's `GetMetricSummaryIntent`: one metric over one
 * recent window. [metric] is a dashboard metric name (`steps`, `sleep`,
 * `weight`, `heart_rate`, `hydration`, …) and [range] is `today`, `7d` or
 * `30d`; both are validated and normalised provider-side in Health, where an
 * unknown value comes back as [HealthMetricSummaryData.error] rather than a
 * best-effort guess.
 */
@Serializable
data class HealthMetricQuery(
    val metric: String,
    val range: String = "7d",
)

/**
 * Aggregate-only health summary returned by the Health app's
 * `GetMetricSummaryIntent` to OpenAssistant's `health_get_metric_summary`
 * tool.
 *
 * This DTO deliberately carries no record-level data: no record ids, no
 * timestamps of individual records, no per-record values and no lists at
 * all. The only numbers are window aggregates — [latestValue] (the single
 * most recent value inside the window), [average] (mean recorded value for
 * point metrics, mean daily total for cumulative metrics such as steps),
 * [min]/[max], [total] (cumulative metrics only) — plus the [recordCount]
 * and [daysWithData] that say how much data those aggregates summarise.
 *
 * [error] is non-null only when the query was invalid or no summary could
 * be produced; the other fields are then at their defaults and callers
 * should check [error] first.
 */
@Serializable
data class HealthMetricSummaryData(
    val metric: String,
    val range: String,
    val unit: String,
    /** True when [total] is meaningful and [average] is a per-day average. */
    val cumulative: Boolean = false,
    val latestValue: Double? = null,
    val average: Double? = null,
    val min: Double? = null,
    val max: Double? = null,
    val total: Double? = null,
    val recordCount: Int = 0,
    val daysWithData: Int = 0,
    val windowStartMillis: Long = 0,
    val windowEndMillis: Long = 0,
    val error: String? = null,
)
