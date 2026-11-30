package com.vayunmathur.health.util

import com.vayunmathur.health.platform.HealthChartData
import com.vayunmathur.health.ui.HealthMetricConfig
import com.vayunmathur.library.util.Tuple3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/**
 * Regression tests for #947 (day view displayed wrong values).
 *
 * Day-tab buckets are hourly: bar metrics hold hourly sums (the day value is their
 * sum) while line metrics hold hourly averages (the day value is their average).
 * Day ranges are local calendar days, not fixed 24-hour spans.
 */
class DayView947Test {

    @Test
    fun `weight day view averages hourly averages instead of summing them`() {
        val pairs = listOf(Tuple3(0L, 70.0, 0.0), Tuple3(1L, 80.0, 0.0))
        val data = HealthChartData.buildDashboardData(
            HealthMetricConfig.WEIGHT, 0, pairs,
            listOf("a" to 70.0, "b" to 80.0), null, emptyList(),
        )
        assertEquals(75.0, data.dailyAverage)
        assertEquals(75.0, data.totalValue)
    }

    @Test
    fun `blood pressure day view averages both series`() {
        val pairs = listOf(Tuple3(0L, 120.0, 80.0), Tuple3(1L, 130.0, 90.0))
        val data = HealthChartData.buildDashboardData(
            HealthMetricConfig.BLOOD_PRESSURE, 0, pairs,
            listOf("a" to 120.0, "b" to 130.0), listOf("a" to 80.0, "b" to 90.0), emptyList(),
        )
        assertEquals(125.0, data.dailyAverage)
        assertEquals(85.0, data.secondaryAverage)
    }

    @Test
    fun `height day view averages scaled centimetres`() {
        val scaled = HealthChartData.scaleForDisplay(
            HealthMetricConfig.HEIGHT,
            listOf(Tuple3(0L, 1.70, 0.0), Tuple3(1L, 1.80, 0.0)),
        )
        val data = HealthChartData.buildDashboardData(
            HealthMetricConfig.HEIGHT, 0, scaled,
            scaled.map { it.first.toString() to it.second }, null, emptyList(),
        )
        assertEquals(175.0, data.dailyAverage)
    }

    @Test
    fun `steps and hydration day views still sum hourly sums`() {
        val steps = HealthChartData.buildDashboardData(
            HealthMetricConfig.STEPS, 0,
            listOf(Tuple3(0L, 100.0, 0.0), Tuple3(1L, 50.0, 0.0)),
            listOf("a" to 100.0, "b" to 50.0), null, emptyList(),
        )
        assertEquals(150.0, steps.dailyAverage)
        val water = HealthChartData.buildDashboardData(
            HealthMetricConfig.HYDRATION, 0,
            listOf(Tuple3(0L, 0.25, 0.0), Tuple3(1L, 0.5, 0.0)),
            listOf("a" to 0.25, "b" to 0.5), null, emptyList(),
        )
        // Stored/displayed litres in the chart (Today converts the same sum to ml).
        assertEquals(0.75, water.dailyAverage)
    }

    @Test
    fun `basal metabolic rate is averaged not summed`() {
        assertTrue(HealthMetricConfig.BASAL_METABOLIC_RATE.isLineChart)
        val data = HealthChartData.buildDashboardData(
            HealthMetricConfig.BASAL_METABOLIC_RATE, 0,
            listOf(Tuple3(0L, 1800.0, 0.0), Tuple3(1L, 1900.0, 0.0)),
            listOf("a" to 1800.0, "b" to 1900.0), null, emptyList(),
        )
        assertEquals(1850.0, data.dailyAverage)
    }

    @Test
    fun `day range is a calendar day across DST`() {
        val denver = TimeZone.of("America/Denver")
        // 2026-03-08 spring forward: 23-hour local day.
        val spring = HealthChartData.dayRange(LocalDate(2026, 3, 8), denver)
        assertEquals(23L, (spring.second - spring.first).inWholeHours)
        // 2026-11-01 fall back: 25-hour local day.
        val fall = HealthChartData.dayRange(LocalDate(2026, 11, 1), denver)
        assertEquals(25L, (fall.second - fall.first).inWholeHours)
        // Ordinary day, and the end is the next day's start (half-open).
        val plain = HealthChartData.dayRange(LocalDate(2026, 3, 4), denver)
        assertEquals(24L, (plain.second - plain.first).inWholeHours)
        assertEquals(
            HealthChartData.dayRange(LocalDate(2026, 3, 5), denver).first,
            plain.second,
        )
    }

    @Test
    fun `unit round trips keep stored units`() {
        // Height: entered cm -> stored m -> displayed cm.
        assertEquals(1.75, com.vayunmathur.health.domain.Centimeters(175.0).toMeters().value)
        assertEquals(
            175.0,
            com.vayunmathur.health.domain.Meters(1.75).toCentimeters().value,
        )
    }
}
