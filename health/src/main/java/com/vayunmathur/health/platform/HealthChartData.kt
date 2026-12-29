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
    ): Pair<List<Pair<String, Double?>>, List<Pair<String, Double?>>?> {
        // Week tab must always show 7 consecutive slots starting at the locale's week start.
        val weekSeries =
            if (selectedTab == 1) {
                HealthViewModel.fillWeekSeries(
                    startDate,
                    rawPairs.associate { it.first to (it.second to it.third) },
                )
            } else {
                null
            }
        // Every other tab fills its slots too, for the same reason: mapping
        // only the buckets that have records collapses the series left, so
        // each value would land in an earlier slot than its own. Missing
        // slots become null, which the bar chart renders as zero and the
        // line chart as a gap.
        val slotKeys: List<Long>? =
            when (selectedTab) {
                0 ->
                    (0 until HOURS_PER_DAY).map {
                        startDate.toEpochDays() * HOURS_PER_DAY + it
                    }
                2 -> {
                    val monthStart = LocalDate(startDate.year, startDate.month, 1)
                    (0 until daysInMonth(monthStart)).map {
                        monthStart.plus(it, DateTimeUnit.DAY).toEpochDays()
                    }
                }
                3 ->
                    (0 until 12).map {
                        LocalDate(startDate.year, 1, 1)
                            .plus(it, DateTimeUnit.MONTH)
                            .toEpochDays()
                    }
                else -> null
            }
        val byKey = rawPairs.associate { it.first to (it.second to it.third) }
        val filled: List<Triple<Long, Double?, Double?>>? =
            slotKeys?.map { key ->
                val pair = byKey[key]
                Triple(key, pair?.first, pair?.second)
            }
        val mappedChart: List<Pair<String, Double?>> =
            weekSeries?.map { (date, value, _) ->
                labelFor(selectedTab, date.toEpochDays().toLong(), use24Hour, locale) to value
            } ?: filled?.map { (key, value, _) ->
                labelFor(selectedTab, key, use24Hour, locale) to value
            } ?: rawPairs.map { p ->
                labelFor(selectedTab, p.first, use24Hour, locale) to p.second
            }
        val mappedSecondaryChart: List<Pair<String, Double?>>? =
            if (config.isDualSeries) {
                weekSeries?.map { (date, _, secondary) ->
                    labelFor(selectedTab, date.toEpochDays().toLong(), use24Hour, locale) to secondary
                } ?: filled?.map { (key, _, secondary) ->
                    labelFor(selectedTab, key, use24Hour, locale) to secondary
                } ?: rawPairs.map { p -> labelFor(selectedTab, p.first, use24Hour, locale) to p.third }
            } else {
                null
            }
        return mappedChart to mappedSecondaryChart
    }

    /**
     * History rows below the chart, labelled by each row's own date rather than position.
     *
     * Bar metrics show all 7 days (missing = 0); line metrics list only days with readings
     * so gaps don't drag the average to zero.
     */
    internal fun buildHistoryItems(
        config: HealthMetricConfig,
        selectedTab: Int,
        startDate: LocalDate,
        resources: Resources,
        rawPairsHistory: List<Tuple3<Long, Double, Double>>,
        locale: Locale = Locale.getDefault(),
    ): List<HistoryItem> {
        val weekHistorySeries =
            if (selectedTab == 1) {
                HealthViewModel.fillWeekSeries(
                    startDate,
                    rawPairsHistory.associate { it.first to (it.second to it.third) },
                )
            } else {
                null
            }
        return if (selectedTab == 1 && weekHistorySeries != null) {
            val fullDayNames = localizedDayOfWeekNames(DateNameStyle.FULL, locale)
            weekHistorySeries
                .mapNotNull { (date, value, secondary) ->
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
        } else if (selectedTab != 0) {
            // Label from the row's own bucket key, not its position: DAO rows
            // only exist for periods with data, so position mislabels sparse
            // months/years (same class as the fixed week bug #727).
            rawPairsHistory
                .map { triple ->
                    HistoryItem(
                        label = historyLabelForKey(selectedTab, triple.first, resources, locale),
                        value = triple.second,
                        secondaryValue = if (config.isDualSeries) triple.third else null,
                        unit = config.unit,
                        isGoalMet = triple.second >= historyGoal(config, selectedTab, startDate, triple.first),
                        useDecimals = config.useDecimals,
                    )
                }.reversed()
        } else {
            listOf()
        }
    }

    /**
     * The goal a history row must reach. Daily rows (week tab) and line-chart rows
     * (bucket averages on every tab) compare against the daily goal directly. Bar-chart
     * rows on the month/year tabs are weekly/monthly *sums*, so their goal is the daily
     * goal scaled by the number of days the bucket covers: a 60,000-step week has not
     * met a 10,000-steps-a-day goal, even though 60,000 >= 10,000.
     */
    private fun historyGoal(
        config: HealthMetricConfig,
        selectedTab: Int,
        startDate: LocalDate,
        bucketKey: Long,
    ): Double {
        if (config.isLineChart) return config.dailyGoal
        return when (selectedTab) {
            2 -> {
                // Weekly bucket intersected with the displayed month: the first and
                // last weeks of a month are usually partial (e.g. only Jun 30 falls
                // in the week starting Jun 30), so they carry proportionally fewer days.
                val bucketStart = bucketDate(bucketKey).toEpochDays()
                val monthStart = LocalDate(startDate.year, startDate.month, 1)
                val from = maxOf(bucketStart, monthStart.toEpochDays())
                val to =
                    minOf(
                        bucketStart + DAYS_PER_WEEK,
                        monthStart.plus(1, DateTimeUnit.MONTH).toEpochDays(),
                    )
                config.dailyGoal * (to - from).coerceAtLeast(1)
            }
            3 -> {
                val bucketStart = bucketDate(bucketKey)
                val monthStart = LocalDate(bucketStart.year, bucketStart.month, 1)
                val days =
                    monthStart.plus(1, DateTimeUnit.MONTH).toEpochDays() -
                        monthStart.toEpochDays()
                config.dailyGoal * days
            }
            else -> config.dailyGoal
        }
    }

    /** Days in the calendar month containing [date]. */
    private fun daysInMonth(date: LocalDate): Int {
        val monthStart = LocalDate(date.year, date.month, 1)
        return (monthStart.plus(1, DateTimeUnit.MONTH).toEpochDays() - monthStart.toEpochDays()).toInt()
    }

    /** Days in the calendar year containing [date] (366 in a leap year). */
    private fun daysInYear(date: LocalDate): Int {
        val yearStart = LocalDate(date.year, 1, 1)
        return (yearStart.plus(1, DateTimeUnit.YEAR).toEpochDays() - yearStart.toEpochDays()).toInt()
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
        buildDashboardData(config, selectedTab, null, rawPairs, mappedChart, mappedSecondaryChart, history)

    internal fun buildDashboardData(
        config: HealthMetricConfig,
        selectedTab: Int,
        startDate: LocalDate?,
        rawPairs: List<Tuple3<Long, Double, Double>>,
        mappedChart: List<Pair<String, Double?>>,
        mappedSecondaryChart: List<Pair<String, Double?>>?,
        history: List<HistoryItem>,
    ): MetricDashboardData {
        val nonNullPrimary =
            if (selectedTab == 0) rawPairs.map { it.second } else history.map { it.value }
        val nonNullSecondary =
            if (selectedTab == 0) {
                if (config.isDualSeries) rawPairs.map { it.third } else emptyList()
            } else {
                if (config.isDualSeries) history.mapNotNull { it.secondaryValue } else emptyList()
            }
        // Day tab: rawPairs are hourly buckets. Bar metrics bucket hourly *sums*, so the
        // day value is their sum; line metrics bucket hourly *averages*, so the day value
        // must average them — summing averaged weight/heart-rate/BP hourly values showed
        // e.g. a whole day of hourly weights added together (#947).
        val dayPrimary =
            when {
                nonNullPrimary.isEmpty() -> 0.0
                config.isLineChart -> nonNullPrimary.average()
                else -> nonNullPrimary.sum()
            }
        val daySecondary =
            when {
                nonNullSecondary.isEmpty() -> null
                config.isLineChart -> nonNullSecondary.average()
                else -> nonNullSecondary.sum()
            }
        // Month/year tabs: history buckets are weekly (tab 2) / monthly (tab 3) sums
        // for bar metrics, so averaging the buckets gives a per-week/per-month figure,
        // not the per-day average the header labels it as (a 300,000-step June showed
        // ~60,000 steps per day). Divide the period total by its calendar days
        // instead, matching the week tab, whose filled 7 daily rows (missing = 0)
        // already average over the whole week. Line metrics keep averaging their
        // bucket averages, as on the day tab (#947).
        val periodDays =
            when {
                config.isLineChart || startDate == null -> null
                selectedTab == 2 -> daysInMonth(startDate)
                selectedTab == 3 -> daysInYear(startDate)
                else -> null
            }
        return MetricDashboardData(
            totalValue = if (selectedTab == 0) dayPrimary else nonNullPrimary.sum(),
            dailyAverage =
                when {
                    nonNullPrimary.isEmpty() -> 0.0
                    selectedTab == 0 -> dayPrimary
                    periodDays != null -> nonNullPrimary.sum() / periodDays
                    else -> nonNullPrimary.average()
                },
            secondaryAverage =
                if (selectedTab == 0) {
                    daySecondary
                } else if (nonNullSecondary.isEmpty()) {
                    null
                } else {
                    nonNullSecondary.average()
                },
            chartData = mappedChart,
            secondaryChartData = mappedSecondaryChart,
            historyItems = history,
            // Spacing math must divide by every slot the tab shows (24
            // hours, 7 days, the days in the month, 12 months), even when
            // only some slots have data: that is the filled chart's size.
            totalBarCount = mappedChart.size,
            primaryRange = chartRange(mappedChart),
        )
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
