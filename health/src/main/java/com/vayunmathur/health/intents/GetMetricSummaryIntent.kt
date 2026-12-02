package com.vayunmathur.health.intents

import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.health.ui.HealthMetricConfig
import com.vayunmathur.library.intents.health.HealthMetricQuery
import com.vayunmathur.library.intents.health.HealthMetricSummaryData
import com.vayunmathur.library.util.AssistantIntent
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong
import kotlinx.coroutines.flow.first
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

/** One dashboard metric as the assistant may query it. */
internal data class HealthMetricSpec(
    val key: String,
    val recordType: RecordType,
    val unit: String,
    /** Cumulative metrics sum per day (steps, sleep); point metrics average recorded values. */
    val cumulative: Boolean,
    /** Stored-to-display scale (height is stored in metres, displayed in centimetres). */
    val scale: Double = 1.0,
)

/**
 * Every dashboard metric except blood pressure, which is a dual systolic /
 * diastolic series and has no single aggregate value. Keys are the
 * lower-cased [HealthMetricConfig] names (`steps`, `heart_rate`, …).
 */
internal val HEALTH_METRIC_SPECS: List<HealthMetricSpec> =
    HealthMetricConfig.entries
        .filter { it != HealthMetricConfig.BLOOD_PRESSURE }
        .map { config ->
            HealthMetricSpec(
                key = config.name.lowercase(),
                recordType = config.recordType,
                unit = config.unit,
                cumulative = !config.isLineChart,
                scale = if (config.recordType == RecordType.Height) 100.0 else 1.0,
            )
        }

private val HEALTH_METRIC_ALIASES = mapOf(
    "calories" to "energy",
    "calories_total" to "energy",
    "total_calories" to "energy",
    "exercise" to "exercise_duration",
)

/** Normalises a model-supplied metric name to a [HealthMetricSpec], or null when unknown. */
internal fun parseHealthMetric(raw: String): HealthMetricSpec? {
    val normalised = raw.trim().lowercase().replace('-', '_').replace(' ', '_')
    val key = HEALTH_METRIC_ALIASES[normalised] ?: normalised
    return HEALTH_METRIC_SPECS.firstOrNull { it.key == key }
}

/** Days covered by a range name (`today` / `7d` / `30d`), or null when unknown. */
internal fun parseHealthRangeDays(raw: String): Int? = when (raw.trim().lowercase()) {
    "today" -> 1
    "7d" -> 7
    "30d" -> 30
    else -> null
}

/** Half-open local-calendar window `[start, end)` in epoch millis ending tomorrow. */
internal fun healthWindowMillis(rangeDays: Int, today: LocalDate, zone: ZoneId): Pair<Long, Long> {
    val start = today.minusDays((rangeDays - 1).toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
    val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    return start to end
}

/** Raw window aggregates as read from the repository, before scaling and rounding. */
internal data class HealthWindowAggregates(
    val latestValue: Double? = null,
    val average: Double? = null,
    val min: Double? = null,
    val max: Double? = null,
    val total: Double? = null,
    val recordCount: Int = 0,
    val daysWithData: Int = 0,
)

private fun scaled(value: Double, spec: HealthMetricSpec): Double =
    (value * spec.scale * 100).roundToLong() / 100.0

/**
 * Builds the aggregate-only DTO: cumulative metrics keep [HealthWindowAggregates.total]
 * and report a per-day average over the whole window; point metrics keep the
 * mean recorded value and never report a total. Values are display-scaled and
 * rounded to two decimals so the result stays a few hundred characters.
 */
internal fun buildHealthMetricSummary(
    spec: HealthMetricSpec,
    range: String,
    windowStartMillis: Long,
    windowEndMillis: Long,
    windowDays: Int,
    aggregates: HealthWindowAggregates,
): HealthMetricSummaryData {
    val total = if (spec.cumulative) aggregates.total?.let { scaled(it, spec) } else null
    val average = if (spec.cumulative) {
        if (total != null && windowDays > 0) (total / windowDays * 100).roundToLong() / 100.0 else null
    } else {
        aggregates.average?.let { scaled(it, spec) }
    }
    return HealthMetricSummaryData(
        metric = spec.key,
        range = range.trim().lowercase(),
        unit = spec.unit,
        cumulative = spec.cumulative,
        latestValue = aggregates.latestValue?.let { scaled(it, spec) },
        average = average,
        min = aggregates.min?.let { scaled(it, spec) },
        max = aggregates.max?.let { scaled(it, spec) },
        total = total,
        recordCount = aggregates.recordCount,
        daysWithData = aggregates.daysWithData,
        windowStartMillis = windowStartMillis,
        windowEndMillis = windowEndMillis,
    )
}

private fun errorSummary(input: HealthMetricQuery, error: String) = HealthMetricSummaryData(
    metric = input.metric.take(80),
    range = input.range.take(20),
    unit = "",
    error = error,
)

/**
 * "Headless" activity launched by OpenAssistant's `health_get_metric_summary`
 * tool. Reads only SQL aggregates (sum / average / min / max / count, daily
 * buckets and the single latest value) from [HealthRepository] over a recent
 * local-calendar window and returns them as a [HealthMetricSummaryData]. No
 * raw record ever crosses to the caller. No UI — the activity finishes
 * immediately as dictated by the [AssistantIntent] base class.
 */
@OptIn(InternalSerializationApi::class)
class GetMetricSummaryIntent : AssistantIntent<HealthMetricQuery, HealthMetricSummaryData>(
    inputSerializer = serializer<HealthMetricQuery>(),
    outputSerializer = serializer<HealthMetricSummaryData>(),
) {
    // Broad catch is deliberate: a headless assistant intent must return a payload, never throw.
    @Suppress("TooGenericExceptionCaught")
    override suspend fun performCalculation(input: HealthMetricQuery): HealthMetricSummaryData {
        val spec = parseHealthMetric(input.metric) ?: return errorSummary(
            input,
            "unknown health metric '${input.metric.take(40)}'; " +
                "use steps, sleep, weight, heart_rate, hydration or another dashboard metric",
        )
        val days = parseHealthRangeDays(input.range) ?: return errorSummary(
            input,
            "unknown range '${input.range.take(20)}'; use today, 7d or 30d",
        )
        return try {
            val repository = HealthRepository.get(this)
            val zone = ZoneId.systemDefault()
            val (startMillis, endMillis) = healthWindowMillis(days, LocalDate.now(zone), zone)
            val start = kotlin.time.Instant.fromEpochMilliseconds(startMillis)
            val end = kotlin.time.Instant.fromEpochMilliseconds(endMillis)
            val daily = if (spec.cumulative) {
                repository.getDailySums(spec.recordType, start, end)
            } else {
                repository.getDailyAvgs(spec.recordType, start, end)
            }
            val last = repository.getLastRecord(spec.recordType)
            val lastMillis = last?.startTime?.toEpochMilli()
            buildHealthMetricSummary(
                spec = spec,
                range = input.range,
                windowStartMillis = startMillis,
                windowEndMillis = endMillis,
                windowDays = days,
                aggregates = HealthWindowAggregates(
                    latestValue = if (last != null && lastMillis != null &&
                        lastMillis >= startMillis && lastMillis < endMillis
                    ) {
                        last.value
                    } else {
                        null
                    },
                    average = if (spec.cumulative) {
                        null
                    } else {
                        repository.avgInRange(spec.recordType, start, end)
                    },
                    min = repository.minInRange(spec.recordType, start, end).first(),
                    max = repository.maxInRange(spec.recordType, start, end).first(),
                    total = if (spec.cumulative) {
                        repository.sumInRange(spec.recordType, start, end).first()
                    } else {
                        null
                    },
                    recordCount = repository.countInRange(spec.recordType, start, end),
                    daysWithData = daily.size,
                ),
            )
        } catch (e: Exception) {
            errorSummary(input, e.message ?: "failed to read health summary")
        }
    }
}
