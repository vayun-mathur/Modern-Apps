package com.vayunmathur.health.util

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.platform.HealthChartData
import com.vayunmathur.health.ui.HealthMetricConfig
import com.vayunmathur.health.ui.HistoryItem
import com.vayunmathur.library.util.Tuple3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression tests for the month/year chart tabs treating weekly/monthly
 * history buckets as if they were daily buckets.
 *
 * On those tabs a bar metric's history rows are weekly sums (month tab) or
 * monthly sums (year tab), but [HealthChartData] averaged them for the
 * "per day (avg)" header and compared them against the *daily* goal:
 * a 300,000-step June (10,000/day) showed ~60,000 steps per day, and a
 * 60,000-step week was flagged goal-met against a 10,000-steps-a-day goal.
 * Line metrics are unaffected: their buckets are averages, so averaging
 * them and comparing them to the daily goal stays correct.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MonthYearAggregationTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()

    private fun historyOf(vararg values: Double): List<HistoryItem> =
        values.map { HistoryItem("bucket", it, null, "steps", false, false) }

    @Test
    fun `month tab daily average divides the monthly total by the days in the month`() {
        // June 2024 has 30 days; weekly sums totalling 300,000 steps are 10,000/day,
        // not the ~60,000/day that averaging the five weekly buckets produced.
        val data = HealthChartData.buildDashboardData(
            HealthMetricConfig.STEPS, 2, LocalDate(2024, 6, 1),
            emptyList(), emptyList(), null,
            historyOf(70_000.0, 70_000.0, 70_000.0, 70_000.0, 20_000.0),
        )
        assertEquals(300_000.0, data.totalValue)
        assertEquals(10_000.0, data.dailyAverage)
    }

    @Test
    fun `year tab daily average divides the yearly total by the days in the year`() {
        // 2024 is a leap year (366 days); twelve monthly sums of 305,000 steps
        // are 10,000/day, not 305,000/day.
        val data = HealthChartData.buildDashboardData(
            HealthMetricConfig.STEPS, 3, LocalDate(2024, 1, 1),
            emptyList(), emptyList(), null,
            historyOf(*DoubleArray(12) { 305_000.0 }),
        )
        assertEquals(3_660_000.0, data.totalValue)
        assertEquals(10_000.0, data.dailyAverage)
    }

    @Test
    fun `month tab daily average for a line metric still averages the bucket averages`() {
        val data = HealthChartData.buildDashboardData(
            HealthMetricConfig.WEIGHT, 2, LocalDate(2024, 6, 1),
            emptyList(), emptyList(), null,
            historyOf(70.0, 72.0),
        )
        assertEquals(71.0, data.dailyAverage)
    }

    @Test
    fun `month history goal scales by the days in each weekly bucket`() {
        // Weeks starting Sun Jun 2 (full 7 days in June) and Sun Jun 30 (only
        // Jun 30 in June). Steps' daily goal is 10,000.
        val pairs = listOf(
            Tuple3(LocalDate(2024, 6, 2).toEpochDays(), 60_000.0, 0.0),
            Tuple3(LocalDate(2024, 6, 30).toEpochDays(), 12_000.0, 0.0),
        )
        val history = HealthChartData.buildHistoryItems(
            HealthMetricConfig.STEPS, 2, LocalDate(2024, 6, 1), context.resources, pairs,
        )
        // 60,000 in a full week is under 7 x 10,000: not goal-met (was met before).
        assertFalse(history.first { it.value == 60_000.0 }.isGoalMet)
        // 12,000 on the single June day of the last week is over 1 x 10,000: met.
        assertTrue(history.first { it.value == 12_000.0 }.isGoalMet)
    }

    @Test
    fun `year history goal scales by the days in each month`() {
        // Jan 2024 has 31 days (goal 310,000 steps); Feb 2024 has 29 (goal 290,000).
        val pairs = listOf(
            Tuple3(LocalDate(2024, 1, 1).toEpochDays(), 200_000.0, 0.0),
            Tuple3(LocalDate(2024, 2, 1).toEpochDays(), 300_000.0, 0.0),
        )
        val history = HealthChartData.buildHistoryItems(
            HealthMetricConfig.STEPS, 3, LocalDate(2024, 1, 1), context.resources, pairs,
        )
        assertFalse(history.first { it.value == 200_000.0 }.isGoalMet)
        assertTrue(history.first { it.value == 300_000.0 }.isGoalMet)
    }

    @Test
    fun `month history goal for a line metric still compares the average to the daily goal`() {
        // Blood pressure's daily goal is 120 mmHg; a weekly average of 125 meets it
        // and must not be scaled up to a weekly target.
        val pairs = listOf(
            Tuple3(LocalDate(2024, 6, 2).toEpochDays(), 125.0, 80.0),
        )
        val history = HealthChartData.buildHistoryItems(
            HealthMetricConfig.BLOOD_PRESSURE, 2, LocalDate(2024, 6, 1), context.resources, pairs,
        )
        assertTrue(history.single().isGoalMet)
    }
}
