package com.vayunmathur.health.util

import com.vayunmathur.health.platform.HealthChartData
import com.vayunmathur.health.ui.HealthMetricConfig
import com.vayunmathur.library.util.Tuple3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression tests: sparse chart buckets collapsed left on the day, month and
 * year tabs. The DAO only returns buckets that have records, and
 * [HealthChartData.mapChartSeries] mapped them in order, so a lone 23:00
 * reading plotted in the midnight slot, a lone Jun 30 bar in the Jun 1 slot,
 * and a lone December bar in the January slot — the same collapse the week
 * tab fixed with filled slots (#727). Each value must keep its own slot.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SparseChartSlotsTest {

    @Test
    fun `day tab keeps a lone late-hour value in its own hour slot`() {
        val day = LocalDate(2026, 3, 4)
        val key = day.toEpochDays() * 24L + 23
        val (mapped, _) = HealthChartData.mapChartSeries(
            HealthMetricConfig.STEPS, 0, day,
            listOf(Tuple3(key, 5000.0, 0.0)), use24Hour = true,
        )
        assertEquals(24, mapped.size)
        assertNull(mapped[0].second)
        assertEquals(5000.0, mapped[23].second)
    }

    @Test
    fun `month tab keeps a lone last-day value in its own day slot`() {
        // June 2024 has 30 days; only Jun 30 has records.
        val pair = Tuple3(LocalDate(2024, 6, 30).toEpochDays(), 5000.0, 0.0)
        val (mapped, _) = HealthChartData.mapChartSeries(
            HealthMetricConfig.STEPS, 2, LocalDate(2024, 6, 1),
            listOf(pair), use24Hour = true,
        )
        assertEquals(30, mapped.size)
        assertNull(mapped[0].second)
        assertEquals(5000.0, mapped[29].second)
    }

    @Test
    fun `year tab keeps a lone december value in its own month slot`() {
        val pair = Tuple3(LocalDate(2024, 12, 1).toEpochDays(), 9000.0, 0.0)
        val (mapped, _) = HealthChartData.mapChartSeries(
            HealthMetricConfig.STEPS, 3, LocalDate(2024, 1, 1),
            listOf(pair), use24Hour = true,
        )
        assertEquals(12, mapped.size)
        assertNull(mapped[0].second)
        assertEquals(9000.0, mapped[11].second)
    }

    @Test
    fun `dashboard bar count counts filled slots not sparse rows`() {
        val day = LocalDate(2026, 3, 4)
        val key = day.toEpochDays() * 24L + 23
        val (mapped, secondary) = HealthChartData.mapChartSeries(
            HealthMetricConfig.STEPS, 0, day,
            listOf(Tuple3(key, 5000.0, 0.0)), use24Hour = true,
        )
        val data = HealthChartData.buildDashboardData(
            HealthMetricConfig.STEPS, 0,
            listOf(Tuple3(key, 5000.0, 0.0)), mapped, secondary, emptyList(),
        )
        assertEquals(24, data.totalBarCount)
    }
}
