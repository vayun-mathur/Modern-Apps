package com.vayunmathur.health.platform

import android.content.res.Configuration
import android.content.res.Resources
import com.vayunmathur.health.R
import com.vayunmathur.health.data.HealthAPI
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.NutritionData
import com.vayunmathur.health.data.Record
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.health.data.plus
import com.vayunmathur.health.data.scaledBy
import com.vayunmathur.health.ui.HealthMetricConfig
import com.vayunmathur.health.ui.HistoryItem
import com.vayunmathur.health.ui.MetricDashboardData
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.Tuple3
import com.vayunmathur.library.util.Tuple4
import com.vayunmathur.library.util.localeFirstDayOfWeek
import com.vayunmathur.library.util.localizedDayOfWeekNames
import com.vayunmathur.library.util.localizedMonthNames
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import java.util.Locale

/**
 * Pure chart/nutrition math behind [HealthViewModel]'s dashboard.
 *
 * Split out so the ViewModel stays a thin orchestration layer over repository flows:
 * everything here is a deterministic function of its arguments with no Android
 * framework access except formatted strings, which callers pass in.
 */
internal object HealthChartData {
    private const val METERS_TO_CM = 100.0

    /** Full-week slot count for the week tab. */
    internal const val DAYS_PER_WEEK = 7

    private const val TAB_DAY = 0
    private const val TAB_WEEK = 1
    private const val TAB_MONTH = 2
    private const val TAB_YEAR = 3
    private const val MONTHS_PER_YEAR = 12

    /** Primary locale from [configuration], falling back to [Locale.getDefault] when empty. */
    internal fun localeFrom(configuration: Configuration): Locale =
        if (configuration.locales.isEmpty) Locale.getDefault() else configuration.locales[0]

    /** Days elapsed since [locale]'s first day of the week (0..6), matching `:calendar`. */
    internal fun firstDayOfWeekOffset(
        date: LocalDate,
        locale: Locale = Locale.getDefault(),
    ): Int {
        val firstDayOfWeek = localeFirstDayOfWeek(locale)
        return (date.dayOfWeek.isoDayNumber - firstDayOfWeek + DAYS_PER_WEEK) % DAYS_PER_WEEK
    }

    /** First calendar date of [locale]'s week containing [date]. */
    internal fun startOfWeek(
        date: LocalDate,
        locale: Locale = Locale.getDefault(),
    ): LocalDate = date.minus(firstDayOfWeekOffset(date, locale), DateTimeUnit.DAY)

    /** Hours shown per day-tab slot key; labels land on quarter-days. */
    private const val HOURS_PER_DAY = 24
    private const val LABEL_EVERY_HOURS = 6

    /** Month-tab day labels land on the 1st, 8th, 15th, 22nd and 29th. */
    private const val LABEL_EVERY_DAYS = 7

    /** Width of a chart range whose values are all equal, so the axis has span. */
    private const val EQUAL_RANGE_WIDTH = 1.0

    /** Nutrition facts are quoted per this many grams. */
    private const val GRAMS_PER_100G = 100.0

    /**
     * The half-open local-calendar day range [start of [day], start of next day) in [tz].
     * Calendar arithmetic, not `start + 24h`: DST days are 23/25 hours long, and a fixed
     * 24-hour span leaks the next day's first hour (spring) or drops the day's last hour
     * (fall) from Today/Nutrition day views (#947).
     */
    internal fun dayRange(
        day: LocalDate,
        tz: TimeZone,
    ): Pair<kotlin.time.Instant, kotlin.time.Instant> =
        day.atStartOfDayIn(tz) to day.plus(1, DateTimeUnit.DAY).atStartOfDayIn(tz)

    /** Date range and aggregation periods for each chart tab. */
    internal fun resolveChartRange(
        anchorDate: LocalDate,
        selectedTab: Int,
        locale: Locale = Locale.getDefault(),
    ): Tuple4<LocalDate, LocalDate, HealthAPI.PeriodType, HealthAPI.PeriodType> =
        when (selectedTab) {
            0 ->
                Tuple4(
                    anchorDate,
                    anchorDate.plus(1, DateTimeUnit.DAY),
                    HealthAPI.PeriodType.Hourly,
                    HealthAPI.PeriodType.Hourly,
                )
            1 -> {
                val start = startOfWeek(anchorDate, locale)
                Tuple4(
                    start,
                    start.plus(DAYS_PER_WEEK, DateTimeUnit.DAY),
                    HealthAPI.PeriodType.Daily,
                    HealthAPI.PeriodType.Daily,
                )
            }
            2 -> {
                val start = LocalDate(anchorDate.year, anchorDate.month, 1)
                val end = start.plus(1, DateTimeUnit.MONTH)
                Tuple4(start, end, HealthAPI.PeriodType.Daily, HealthAPI.PeriodType.Weekly)
            }
            else -> {
                val start = LocalDate(anchorDate.year, 1, 1)
                val end = start.plus(1, DateTimeUnit.YEAR)
                Tuple4(start, end, HealthAPI.PeriodType.Monthly, HealthAPI.PeriodType.Monthly)
            }
        }

    /**
     * Anchor date for stepping one period forward from [anchorDate] on [selectedTab],
     * or null when the next period starts strictly after [today]. Clamps to [today] so
     * switching from an earlier day/week/month into a wider tab never strands the user
     * behind the current period.
     */
    internal fun nextPeriodAnchor(
        anchorDate: LocalDate,
        selectedTab: Int,
        today: LocalDate,
        locale: Locale = Locale.getDefault(),
    ): LocalDate? {
        val unit =
            when (selectedTab) {
                0 -> DateTimeUnit.DAY
                1 -> DateTimeUnit.WEEK
                2 -> DateTimeUnit.MONTH
                else -> DateTimeUnit.YEAR
            }
        val candidate = anchorDate.plus(1, unit)
        val nextStart = resolveChartRange(candidate, selectedTab, locale).first
        return if (nextStart <= today) minOf(candidate, today) else null
    }

    internal suspend fun queryChartPairs(
        config: HealthMetricConfig,
        repository: HealthRepository,
        startTime: kotlin.time.Instant,
        endTimeNow: kotlin.time.Instant,
        periodType: HealthAPI.PeriodType,
        periodType2: HealthAPI.PeriodType,
        locale: Locale = Locale.getDefault(),
    ): Pair<List<Tuple3<Long, Double, Double>>, List<Tuple3<Long, Double, Double>>> {
        val rawPairs =
            if (config.isLineChart) {
                HealthAPI.getListOfAverages(repository, config.recordType, startTime, endTimeNow, periodType, locale)
            } else {
                HealthAPI.getListOfSums(repository, config.recordType, startTime, endTimeNow, periodType, locale)
            }
        val rawPairsHistory =
            if (config.isLineChart) {
                HealthAPI.getListOfAverages(repository, config.recordType, startTime, endTimeNow, periodType2, locale)
            } else {
                HealthAPI.getListOfSums(repository, config.recordType, startTime, endTimeNow, periodType2, locale)
            }
        // Height is stored in meters but its config/goal/unit are centimeters
        // (175 cm); every other metric stores in its display unit already.
        return scaleForDisplay(config, rawPairs) to scaleForDisplay(config, rawPairsHistory)
    }

    /** Converts stored values to the metric's display unit (height m -> cm only). */
    internal fun scaleForDisplay(
        config: HealthMetricConfig,
        pairs: List<Tuple3<Long, Double, Double>>,
    ): List<Tuple3<Long, Double, Double>> {
        if (config.recordType != com.vayunmathur.health.data.RecordType.Height) return pairs
        return pairs.map { Tuple3(it.first, it.second * METERS_TO_CM, it.third * METERS_TO_CM) }
    }

    /**
     * Chart series with one slot per weekday on the week tab.
     *
     * The DAO only returns days that have records, so mapping it directly collapses
     * the series left: Tuesday's bar lands in Sunday's slot (#727). Missing days become
     * null (bar chart renders zero, line chart a gap) so each value keeps its own slot.
     */
    internal fun mapChartSeries(
        config: HealthMetricConfig,
        selectedTab: Int,
        startDate: LocalDate,
        rawPairs: List<Tuple3<Long, Double, Double>>,
        use24Hour: Boolean,
        locale: Locale = Locale.getDefault(),
        today: LocalDate? = null,
    ): Pair<List<Pair<String, Double?>>, List<Pair<String, Double?>>?> {
        val slots = fillChartSlots(selectedTab, startDate, rawPairs, today)
        val mappedChart = slots.map { (key, value, _) -> labelFor(selectedTab, key, use24Hour, locale) to value }
        val mappedSecondaryChart =
            if (config.isDualSeries) {
                slots.map { (key, _, secondary) -> labelFor(selectedTab, key, use24Hour, locale) to secondary }
            } else {
                null
            }
        return mappedChart to mappedSecondaryChart
    }

    private fun fillChartSlots(
        selectedTab: Int,
        startDate: LocalDate,
        rawPairs: List<Tuple3<Long, Double, Double>>,
        today: LocalDate?,
    ): List<Triple<Long, Double?, Double?>> {
        val byKey = rawPairs.associate { it.first to (it.second to it.third) }
        if (selectedTab == TAB_WEEK) {
            return HealthViewModel.fillWeekSeries(startDate, byKey).map { (date, value, secondary) ->
                val isFuture = today != null && date > today
                Triple(date.toEpochDays(), if (isFuture) null else value, if (isFuture) null else secondary)
            }
        }
        val slotKeys =
            when (selectedTab) {
                TAB_DAY -> (0 until HOURS_PER_DAY).map { startDate.toEpochDays() * HOURS_PER_DAY + it }
                TAB_MONTH -> {
                    val monthStart = LocalDate(startDate.year, startDate.month, 1)
                    val days = (monthStart.plus(1, DateTimeUnit.MONTH).toEpochDays() - monthStart.toEpochDays()).toInt()
                    (0 until days).map { monthStart.plus(it, DateTimeUnit.DAY).toEpochDays() }
                }
                TAB_YEAR ->
                    (0 until MONTHS_PER_YEAR).map {
                        LocalDate(startDate.year, 1, 1).plus(it, DateTimeUnit.MONTH).toEpochDays()
                    }
                else -> null
            } ?: return rawPairs.map { Triple(it.first, it.second, it.third) }
        return slotKeys.map { key ->
            val isFuture =
                today != null &&
                    if (selectedTab == TAB_DAY) startDate > today else bucketDate(key) > today
            val pair = if (isFuture) null else byKey[key]
            Triple(key, pair?.first, pair?.second)
        }
    }

    /**
     * History rows below the chart, labelled by each row's own date rather than position.
     *
     * Bar metrics show elapsed days up through [today] (missing = 0, future days omitted so
     * incomplete periods never render trailing zero rows); line metrics list only non-future
     * days with readings so gaps don't drag the average to zero.
     */
    internal fun buildHistoryItems(
        config: HealthMetricConfig,
        selectedTab: Int,
        startDate: LocalDate,
        resources: Resources,
        rawPairsHistory: List<Tuple3<Long, Double, Double>>,
        locale: Locale = Locale.getDefault(),
        today: LocalDate? = null,
    ): List<HistoryItem> =
        when (selectedTab) {
            TAB_DAY -> emptyList()
            TAB_WEEK -> buildWeekHistoryItems(config, startDate, rawPairsHistory, locale, today)
            else -> {
                val monthStart = if (selectedTab == TAB_MONTH) LocalDate(startDate.year, startDate.month, 1) else null
                rawPairsHistory
                    .mapNotNull { triple ->
                        val bucketStart = bucketDate(triple.first)
                        val effectiveStart = if (monthStart != null) maxOf(bucketStart, monthStart) else bucketStart
                        if (today != null && effectiveStart > today) return@mapNotNull null
                        HistoryItem(
                            label = historyLabelForKey(selectedTab, triple.first, resources, locale),
                            value = triple.second,
                            secondaryValue = if (config.isDualSeries) triple.third else null,
                            unit = config.unit,
                            isGoalMet =
                                triple.second >= historyGoal(config, selectedTab, startDate, triple.first, today),
                            useDecimals = config.useDecimals,
                        )
                    }.reversed()
            }
        }

    private fun buildWeekHistoryItems(
        config: HealthMetricConfig,
        startDate: LocalDate,
        rawPairsHistory: List<Tuple3<Long, Double, Double>>,
        locale: Locale,
        today: LocalDate?,
    ): List<HistoryItem> {
        val weekHistorySeries =
            HealthViewModel.fillWeekSeries(
                startDate,
                rawPairsHistory.associate { it.first to (it.second to it.third) },
            )
        val fullDayNames = localizedDayOfWeekNames(DateNameStyle.FULL, locale)
        return weekHistorySeries
            .mapNotNull { (date, value, secondary) ->
                if (today != null && date > today) return@mapNotNull null
                if (value == null && config.isLineChart) return@mapNotNull null
                val label = fullDayNames[date.dayOfWeek.isoDayNumber - 1]
                HistoryItem(
                    label = label,
                    value = value ?: 0.0,
                    secondaryValue = if (config.isDualSeries) secondary else null,
                    unit = config.unit,
                    isGoalMet = (value ?: 0.0) >= config.dailyGoal,
                    useDecimals = config.useDecimals,
                )
            }.reversed()
    }

    /**
     * The goal a history row must reach. Daily rows (week tab) and line-chart rows
     * (bucket averages on every tab) compare against the daily goal directly. Bar-chart
     * rows on the month/year tabs are weekly/monthly *sums*, so their goal is the daily
     * goal scaled by the number of elapsed days the bucket covers (up through [today] when
     * viewing the current period): a 60,000-step week has not met a 10,000-steps-a-day goal,
     * even though 60,000 >= 10,000.
     */
    private fun historyGoal(
        config: HealthMetricConfig,
        selectedTab: Int,
        startDate: LocalDate,
        bucketKey: Long,
        today: LocalDate? = null,
    ): Double {
        if (config.isLineChart) return config.dailyGoal
        return when (selectedTab) {
            TAB_MONTH -> {
                val bucketStart = bucketDate(bucketKey).toEpochDays()
                val monthStart = LocalDate(startDate.year, startDate.month, 1)
                val from = maxOf(bucketStart, monthStart.toEpochDays())
                val monthEnd = monthStart.plus(1, DateTimeUnit.MONTH).toEpochDays()
                val periodCap = if (today != null) minOf(monthEnd, today.toEpochDays() + 1) else monthEnd
                val to = minOf(bucketStart + DAYS_PER_WEEK, periodCap)
                config.dailyGoal * (to - from).coerceAtLeast(1)
            }
            TAB_YEAR -> {
                val bucketStart = bucketDate(bucketKey)
                val monthStart = LocalDate(bucketStart.year, bucketStart.month, 1)
                val monthEnd = monthStart.plus(1, DateTimeUnit.MONTH).toEpochDays()
                val periodCap = if (today != null) minOf(monthEnd, today.toEpochDays() + 1) else monthEnd
                val days = (periodCap - monthStart.toEpochDays()).coerceAtLeast(1)
                config.dailyGoal * days
            }
            else -> config.dailyGoal
        }
    }

    /**
     * Calendar days elapsed in the period starting at [startDate] relative to [today].
     *
     * Past periods (or null [today]) return the full period length; the current period returns
     * inclusive elapsed days up through [today] (`1..fullDays`); future periods return `0`.
     */
    internal fun elapsedDaysInPeriod(
        selectedTab: Int,
        startDate: LocalDate,
        today: LocalDate?,
    ): Int {
        val (periodStart, periodEnd) =
            when (selectedTab) {
                TAB_WEEK -> startDate to startDate.plus(DAYS_PER_WEEK, DateTimeUnit.DAY)
                TAB_MONTH -> {
                    val monthStart = LocalDate(startDate.year, startDate.month, 1)
                    monthStart to monthStart.plus(1, DateTimeUnit.MONTH)
                }
                TAB_YEAR -> {
                    val yearStart = LocalDate(startDate.year, 1, 1)
                    yearStart to yearStart.plus(1, DateTimeUnit.YEAR)
                }
                else -> startDate to startDate.plus(1, DateTimeUnit.DAY)
            }
        val fullDays = (periodEnd.toEpochDays() - periodStart.toEpochDays()).toInt()
        if (today == null || today >= periodEnd) return fullDays
        if (today < periodStart) return 0
        return (today.toEpochDays() - periodStart.toEpochDays() + 1).toInt()
    }

    /** Non-future chart slots in the period starting at [startDate] relative to [today]. */
    internal fun activeSlotCount(
        selectedTab: Int,
        startDate: LocalDate,
        today: LocalDate?,
        totalSlots: Int,
    ): Int {
        if (today == null) return totalSlots
        return when (selectedTab) {
            TAB_DAY -> if (startDate > today) 0 else totalSlots
            TAB_WEEK, TAB_MONTH -> elapsedDaysInPeriod(selectedTab, startDate, today).coerceAtMost(totalSlots)
            else -> {
                val yearStart = LocalDate(startDate.year, 1, 1)
                val yearEnd = yearStart.plus(1, DateTimeUnit.YEAR)
                when {
                    today < yearStart -> 0
                    today >= yearEnd -> totalSlots
                    else -> today.month.number.coerceAtMost(totalSlots)
                }
            }
        }
    }

    /** The calendar date a bucket key names (pure; label rendering needs Resources). */
    internal fun bucketDate(epochDay: Long): LocalDate = LocalDate.fromEpochDays(epochDay.toInt())

    /** History label from a bucket's epoch-day key (week/month start for tabs 2/3). */
    internal fun historyLabelForKey(
        selectedTab: Int,
        epochDay: Long,
        resources: Resources,
        locale: Locale = Locale.getDefault(),
    ): String {
        val date = bucketDate(epochDay)
        return when (selectedTab) {
            2 ->
                resources.getString(
                    R.string.month_year_format,
                    localizedMonthNames(DateNameStyle.SHORT, locale)[date.month.number - 1],
                    date.day,
                )
            else -> localizedMonthNames(DateNameStyle.FULL, locale)[date.month.number - 1]
        }
    }

    internal fun buildDashboardData(
        config: HealthMetricConfig,
        selectedTab: Int,
        rawPairs: List<Tuple3<Long, Double, Double>>,
        mappedChart: List<Pair<String, Double?>>,
        mappedSecondaryChart: List<Pair<String, Double?>>?,
        history: List<HistoryItem>,
    ): MetricDashboardData =
        buildDashboardData(config, selectedTab, null, rawPairs, mappedChart, mappedSecondaryChart, history, null)

    internal fun buildDashboardData(
        config: HealthMetricConfig,
        selectedTab: Int,
        startDate: LocalDate?,
        rawPairs: List<Tuple3<Long, Double, Double>>,
        mappedChart: List<Pair<String, Double?>>,
        mappedSecondaryChart: List<Pair<String, Double?>>?,
        history: List<HistoryItem>,
        today: LocalDate? = null,
    ): MetricDashboardData {
        val primaryValues = if (selectedTab == TAB_DAY) rawPairs.map { it.second } else history.map { it.value }
        val total = primaryValues.sum()
        val avg = if (primaryValues.isEmpty()) 0.0 else primaryValues.average()
        val dayPrimary = if (config.isLineChart) avg else total
        val periodDays =
            if (!config.isLineChart && startDate != null && selectedTab in TAB_WEEK..TAB_YEAR) {
                elapsedDaysInPeriod(selectedTab, startDate, today)
            } else {
                null
            }
        val activeBarCount =
            startDate?.let { activeSlotCount(selectedTab, it, today, mappedChart.size) } ?: mappedChart.size
        val dailyAverage =
            when {
                selectedTab == TAB_DAY -> dayPrimary
                periodDays != null -> if (periodDays > 0) total / periodDays else 0.0
                else -> avg
            }
        return MetricDashboardData(
            totalValue = if (selectedTab == TAB_DAY) dayPrimary else total,
            dailyAverage = dailyAverage,
            secondaryAverage = computeSecondaryAverage(config, selectedTab, rawPairs, history),
            chartData = mappedChart,
            secondaryChartData = mappedSecondaryChart,
            historyItems = history,
            totalBarCount = mappedChart.size,
            activeBarCount = activeBarCount,
            primaryRange = chartRange(mappedChart),
        )
    }

    private fun computeSecondaryAverage(
        config: HealthMetricConfig,
        selectedTab: Int,
        rawPairs: List<Tuple3<Long, Double, Double>>,
        history: List<HistoryItem>,
    ): Double? {
        if (!config.isDualSeries) return null
        val values = if (selectedTab == TAB_DAY) rawPairs.map { it.third } else history.mapNotNull { it.secondaryValue }
        if (values.isEmpty()) return null
        return if (selectedTab == TAB_DAY && !config.isLineChart) values.sum() else values.average()
    }

    /** Min..max of the plotted values, widened when every value is equal. */
    private fun chartRange(mappedChart: List<Pair<String, Double?>>): ClosedFloatingPointRange<Double>? {
        val vals = mappedChart.mapNotNull { it.second }
        if (vals.isEmpty()) return null
        val min = vals.minOrNull() ?: return null
        val max = vals.maxOrNull() ?: return null
        if (min < max) return min..max
        if (min > max) return max..min
        return min..min + EQUAL_RANGE_WIDTH
    }

    private fun labelFor(
        selectedTab: Int,
        firstKey: Long,
        use24Hour: Boolean,
        locale: Locale = Locale.getDefault(),
    ): String =
        when (selectedTab) {
            0 -> {
                val hour = (firstKey % HOURS_PER_DAY).toInt()
                if (hour % LABEL_EVERY_HOURS == 0) {
                    DateString.hourLabel(hour, use24Hour)
                } else {
                    ""
                }
            }
            1 -> {
                val date = LocalDate.fromEpochDays(firstKey.toInt())
                localizedDayOfWeekNames(DateNameStyle.SHORT, locale)[date.dayOfWeek.isoDayNumber - 1]
            }
            2 -> {
                val date = LocalDate.fromEpochDays(firstKey.toInt())
                if (date.day % LABEL_EVERY_DAYS == 1) date.day.toString() else ""
            }
            else -> {
                val date = LocalDate.fromEpochDays(firstKey.toInt())
                localizedMonthNames(DateNameStyle.SHORT, locale)[date.month.number - 1]
            }
        }

    /** Converts the latest [RecordType.Sleep] record to last-night minutes, or null if older than [lookback]. */
    internal fun lastNightSleepMinutes(
        latestSleep: Record?,
        lookback: java.time.Duration,
        hoursToMinutes: Long,
    ): Long? =
        latestSleep?.let { record ->
            val todayStart =
                java.time.LocalDate
                    .now()
                    .atStartOfDay(java.time.ZoneId.systemDefault())
                    .toInstant()
            if (record.endTime.isAfter(todayStart.minus(lookback))) {
                kotlin.math.round(record.value * hoursToMinutes).toLong()
            } else {
                null
            }
        }

    /** Last night's sleep in minutes, or null when the latest record is older than that. */
    internal suspend fun lastNightSleepMinutes(
        repository: HealthRepository,
        lookback: java.time.Duration,
        hoursToMinutes: Long,
    ): Long? = lastNightSleepMinutes(repository.getLastRecord(RecordType.Sleep), lookback, hoursToMinutes)

    /** Scales per-100g ingredient nutrition to the grams used in a recipe. */
    internal suspend fun computeRecipeNutrition(
        repository: HealthRepository,
        recipeId: String,
        quantity: Double,
    ): NutritionData {
        val ingredients = repository.getIngredientsForRecipe(recipeId)
        var total = NutritionData()
        ingredients.forEach { ri ->
            val ing = repository.getIngredient(ri.ingredientId) ?: return@forEach
            val units = repository.getUnitsForIngredient(ing.id)
            val unit = units.find { it.id == ri.unitId }
            val grams = unit?.grams ?: 1.0
            val totalGrams = ri.quantity * grams * quantity
            // Nutrition facts are per 100g; scale every field to the actual
            // grams in the recipe (scaledBy owns the field list, so
            // micronutrients are not dropped here).
            total += ing.nutritionData.scaledBy(totalGrams / GRAMS_PER_100G)
        }
        return total
    }
}
