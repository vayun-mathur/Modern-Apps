package com.vayunmathur.health.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.ui.HealthMetricConfig
import com.vayunmathur.health.ui.HistoryItem
import com.vayunmathur.library.util.Tuple3
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression tests for #1057: exclude future days (`date > today`) from current-week,
 * current-month, and current-year daily averages, active bar counts, and history rows.
 */
@RunWith(RobolectricTestRunner::class)
class HealthExcludeFutureDaysTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val mondayLocale = Locale.forLanguageTag("en-US-u-fw-mon")

    // Mon 2026-12-28 .. Sun 2027-01-03
    private val weekStartMon = LocalDate(2026, 12, 28)
    private val tueDec29 = LocalDate(2026, 12, 29)
    private val wedDec30 = LocalDate(2026, 12, 30)
    private val thuDec31 = LocalDate(2026, 12, 31)
    private val sunJan3 = LocalDate(2027, 1, 3)

    private fun historyOf(vararg values: Double): List<HistoryItem> =
        values.map { HistoryItem("bucket", it, null, "steps", false, false) }

    @Test
    fun `current week average on Monday day 1 divides by 1 and hides Tue through Sun`() {
        val rawPairs = listOf(Tuple3(weekStartMon.toEpochDays(), 9_000.0, 0.0))
        val (chart, _) =
            HealthChartData.mapChartSeries(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = weekStartMon,
                rawPairs = rawPairs,
                use24Hour = true,
                locale = mondayLocale,
                today = weekStartMon,
            )
        val history =
            HealthChartData.buildHistoryItems(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = weekStartMon,
                resources = context.resources,
                rawPairsHistory = rawPairs,
                locale = mondayLocale,
                today = weekStartMon,
            )
        val data =
            HealthChartData.buildDashboardData(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = weekStartMon,
                rawPairs = rawPairs,
                mappedChart = chart,
                mappedSecondaryChart = null,
                history = history,
                today = weekStartMon,
            )

        assertEquals(listOf("Monday"), history.map { it.label })
        assertEquals(9_000.0, data.totalValue)
        assertEquals(9_000.0, data.dailyAverage)
        assertEquals(7, data.totalBarCount)
        assertEquals(1, data.activeBarCount)
    }

    @Test
    fun `current week average on Wednesday day 3 divides by 3 and hides Thu through Sun`() {
        val rawPairs =
            listOf(
                Tuple3(weekStartMon.toEpochDays(), 8_000.0, 0.0),
                Tuple3(tueDec29.toEpochDays(), 10_000.0, 0.0),
                Tuple3(wedDec30.toEpochDays(), 6_000.0, 0.0),
            )
        val (chart, _) =
            HealthChartData.mapChartSeries(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = weekStartMon,
                rawPairs = rawPairs,
                use24Hour = true,
                locale = mondayLocale,
                today = wedDec30,
            )
        val history =
            HealthChartData.buildHistoryItems(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = weekStartMon,
                resources = context.resources,
                rawPairsHistory = rawPairs,
                locale = mondayLocale,
                today = wedDec30,
            )
        val data =
            HealthChartData.buildDashboardData(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = weekStartMon,
                rawPairs = rawPairs,
                mappedChart = chart,
                mappedSecondaryChart = null,
                history = history,
                today = wedDec30,
            )

        assertEquals(listOf("Wednesday", "Tuesday", "Monday"), history.map { it.label })
        assertEquals(24_000.0, data.totalValue)
        assertEquals(8_000.0, data.dailyAverage)
        assertEquals(7, data.totalBarCount)
        assertEquals(3, data.activeBarCount)
        assertEquals(listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"), chart.map { it.first })
        assertNull(chart[3].second)
        assertNull(chart[6].second)
    }

    @Test
    fun `current week average on Sunday day 7 divides by all 7 days and shows all 7 rows`() {
        val rawPairs =
            listOf(
                Tuple3(weekStartMon.toEpochDays(), 14_000.0, 0.0),
                Tuple3(sunJan3.toEpochDays(), 7_000.0, 0.0),
            )
        val (chart, _) =
            HealthChartData.mapChartSeries(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = weekStartMon,
                rawPairs = rawPairs,
                use24Hour = true,
                locale = mondayLocale,
                today = sunJan3,
            )
        val history =
            HealthChartData.buildHistoryItems(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = weekStartMon,
                resources = context.resources,
                rawPairsHistory = rawPairs,
                locale = mondayLocale,
                today = sunJan3,
            )
        val data =
            HealthChartData.buildDashboardData(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = weekStartMon,
                rawPairs = rawPairs,
                mappedChart = chart,
                mappedSecondaryChart = null,
                history = history,
                today = sunJan3,
            )

        assertEquals(7, history.size)
        assertEquals(21_000.0, data.totalValue)
        assertEquals(3_000.0, data.dailyAverage)
        assertEquals(7, data.activeBarCount)
    }

    @Test
    fun `future week returns zero average and no history rows`() {
        val futureWeekStart = LocalDate(2027, 1, 4)
        val rawPairs = listOf(Tuple3(futureWeekStart.toEpochDays(), 5_000.0, 0.0))
        val (chart, _) =
            HealthChartData.mapChartSeries(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = futureWeekStart,
                rawPairs = rawPairs,
                use24Hour = true,
                locale = mondayLocale,
                today = wedDec30,
            )
        val history =
            HealthChartData.buildHistoryItems(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = futureWeekStart,
                resources = context.resources,
                rawPairsHistory = rawPairs,
                locale = mondayLocale,
                today = wedDec30,
            )
        val data =
            HealthChartData.buildDashboardData(
                HealthMetricConfig.STEPS,
                selectedTab = 1,
                startDate = futureWeekStart,
                rawPairs = rawPairs,
                mappedChart = chart,
                mappedSecondaryChart = null,
                history = history,
                today = wedDec30,
            )

        assertTrue(history.isEmpty())
        assertTrue(chart.all { it.second == null })
        assertEquals(0.0, data.totalValue)
        assertEquals(0.0, data.dailyAverage)
        assertEquals(0, data.activeBarCount)
    }

    @Test
    fun `current month on Dec 10 divides by 10 elapsed days while past month divides by full month`() {
        val dec10 = LocalDate(2026, 12, 10)
        val currentMonthData =
            HealthChartData.buildDashboardData(
                HealthMetricConfig.STEPS,
                selectedTab = 2,
                startDate = LocalDate(2026, 12, 1),
                rawPairs = emptyList(),
                mappedChart = List(31) { "${it + 1}" to null },
                mappedSecondaryChart = null,
                history = historyOf(60_000.0, 40_000.0),
                today = dec10,
            )
        assertEquals(100_000.0, currentMonthData.totalValue)
        assertEquals(10_000.0, currentMonthData.dailyAverage)
        assertEquals(31, currentMonthData.totalBarCount)
        assertEquals(10, currentMonthData.activeBarCount)

        // Past month: November 2026 has 30 days -> full 30-day denominator.
        val pastMonthData =
            HealthChartData.buildDashboardData(
                HealthMetricConfig.STEPS,
                selectedTab = 2,
                startDate = LocalDate(2026, 11, 1),
                rawPairs = emptyList(),
                mappedChart = List(30) { "${it + 1}" to null },
                mappedSecondaryChart = null,
                history = historyOf(150_000.0, 150_000.0),
                today = dec10,
            )
        assertEquals(300_000.0, pastMonthData.totalValue)
        assertEquals(10_000.0, pastMonthData.dailyAverage)
        assertEquals(30, pastMonthData.activeBarCount)
    }

    @Test
    fun `current year divides by elapsed days while past leap and non-leap years use full year`() {
        // 2026 is non-leap: Jan (31) + Feb (28) + Mar 10 (10) = 69 elapsed days.
        val mar10 = LocalDate(2026, 3, 10)
        val currentYear =
            HealthChartData.buildDashboardData(
                HealthMetricConfig.STEPS,
                selectedTab = 3,
                startDate = LocalDate(2026, 1, 1),
                rawPairs = emptyList(),
                mappedChart = List(12) { "m$it" to null },
                mappedSecondaryChart = null,
                history = historyOf(310_000.0, 280_000.0, 100_000.0),
                today = mar10,
            )
        assertEquals(690_000.0, currentYear.totalValue)
        assertEquals(10_000.0, currentYear.dailyAverage)
        assertEquals(12, currentYear.totalBarCount)
        assertEquals(3, currentYear.activeBarCount)

        // Past non-leap year 2025: full 365 days.
        val pastNonLeap =
            HealthChartData.buildDashboardData(
                HealthMetricConfig.STEPS,
                selectedTab = 3,
                startDate = LocalDate(2025, 1, 1),
                rawPairs = emptyList(),
                mappedChart = List(12) { "m$it" to null },
                mappedSecondaryChart = null,
                history = historyOf(3_650_000.0),
                today = mar10,
            )
        assertEquals(10_000.0, pastNonLeap.dailyAverage)
        assertEquals(12, pastNonLeap.activeBarCount)

        // Past leap year 2024: full 366 days.
        val pastLeap =
            HealthChartData.buildDashboardData(
                HealthMetricConfig.STEPS,
                selectedTab = 3,
                startDate = LocalDate(2024, 1, 1),
                rawPairs = emptyList(),
                mappedChart = List(12) { "m$it" to null },
                mappedSecondaryChart = null,
                history = historyOf(3_660_000.0),
                today = mar10,
            )
        assertEquals(10_000.0, pastLeap.dailyAverage)
        assertEquals(12, pastLeap.activeBarCount)
    }

    @Test
    fun `month and year history omit future buckets and scale current bucket goal to elapsed days`() {
        val dec10 = LocalDate(2026, 12, 10)
        // Month tab (Dec 2026, Mon-start):
        // - Mon Nov 30 bucket intersects Dec 1..6 (6 days -> goal 60,000)
        // - Mon Dec 7 bucket intersects Dec 7..10 (4 elapsed days -> goal 40,000)
        // - Mon Dec 14 bucket is strictly in the future (> Dec 10) -> omitted!
        val monthPairs =
            listOf(
                Tuple3(LocalDate(2026, 11, 30).toEpochDays(), 55_000.0, 0.0),
                Tuple3(LocalDate(2026, 12, 7).toEpochDays(), 42_000.0, 0.0),
                Tuple3(LocalDate(2026, 12, 14).toEpochDays(), 10_000.0, 0.0),
            )
        val monthHistory =
            HealthChartData.buildHistoryItems(
                HealthMetricConfig.STEPS,
                selectedTab = 2,
                startDate = LocalDate(2026, 12, 1),
                resources = context.resources,
                rawPairsHistory = monthPairs,
                locale = mondayLocale,
                today = dec10,
            )
        assertEquals(2, monthHistory.size)
        // Reversed: Dec 7 bucket is first (42,000 >= 4 * 10,000 -> goal met).
        assertEquals(42_000.0, monthHistory[0].value)
        assertTrue(monthHistory[0].isGoalMet)
        // Nov 30 bucket is second (55,000 < 6 * 10,000 -> goal not met).
        assertEquals(55_000.0, monthHistory[1].value)
        assertFalse(monthHistory[1].isGoalMet)

        // Year tab on Mar 10, 2026: Jan (31d), Mar (10 elapsed days -> goal 100,000), Apr (future -> omitted).
        val mar10 = LocalDate(2026, 3, 10)
        val yearPairs =
            listOf(
                Tuple3(LocalDate(2026, 1, 1).toEpochDays(), 310_000.0, 0.0),
                Tuple3(LocalDate(2026, 3, 1).toEpochDays(), 105_000.0, 0.0),
                Tuple3(LocalDate(2026, 4, 1).toEpochDays(), 50_000.0, 0.0),
            )
        val yearHistory =
            HealthChartData.buildHistoryItems(
                HealthMetricConfig.STEPS,
                selectedTab = 3,
                startDate = LocalDate(2026, 1, 1),
                resources = context.resources,
                rawPairsHistory = yearPairs,
                locale = mondayLocale,
                today = mar10,
            )
        assertEquals(listOf("March", "January"), yearHistory.map { it.label })
        assertTrue(yearHistory[0].isGoalMet)
        assertTrue(yearHistory[1].isGoalMet)
    }

    @Test
    fun `line metric ignores future days and still averages recorded buckets only`() {
        val rawPairs =
            listOf(
                Tuple3(weekStartMon.toEpochDays(), 70.0, 0.0),
                Tuple3(wedDec30.toEpochDays(), 72.0, 0.0),
                Tuple3(thuDec31.toEpochDays(), 99.0, 0.0),
            )
        val (chart, _) =
            HealthChartData.mapChartSeries(
                HealthMetricConfig.WEIGHT,
                selectedTab = 1,
                startDate = weekStartMon,
                rawPairs = rawPairs,
                use24Hour = true,
                locale = mondayLocale,
                today = wedDec30,
            )
        val history =
            HealthChartData.buildHistoryItems(
                HealthMetricConfig.WEIGHT,
                selectedTab = 1,
                startDate = weekStartMon,
                resources = context.resources,
                rawPairsHistory = rawPairs,
                locale = mondayLocale,
                today = wedDec30,
            )
        val data =
            HealthChartData.buildDashboardData(
                HealthMetricConfig.WEIGHT,
                selectedTab = 1,
                startDate = weekStartMon,
                rawPairs = rawPairs,
                mappedChart = chart,
                mappedSecondaryChart = null,
                history = history,
                today = wedDec30,
            )

        assertEquals(listOf("Wednesday", "Monday"), history.map { it.label })
        assertEquals(71.0, data.dailyAverage)
        assertNull(chart[3].second)
    }
}
