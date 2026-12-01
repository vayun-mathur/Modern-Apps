package com.vayunmathur.weather.domain

import com.vayunmathur.weather.network.ForecastResponse
import com.vayunmathur.weather.network.Hourly
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Fall-back day alignment for [metricSeries].
 *
 * On 2026-11-01 in America/New_York the wall hour 01:00 occurs twice
 * (01:00 EDT = 05:00Z, then 01:00 EST = 06:00Z), so the bundle mapper
 * emits the naive local string "2026-11-01T01:00" for two consecutive
 * hourly rows. Resolving each string independently through the zone
 * maps both rows to the earlier (EDT) instant: the second 01:00 row's
 * value lands on the first row's epoch, and 06:00Z gets no point at
 * all. The day's graph must keep the rows in chronological order, one
 * hour apart.
 */
class MetricSeriesDstTest {

    @Test
    fun fallBackDay_repeatedHourKeepsChronologicalEpochs() {
        val forecast = ForecastResponse(
            latitude = 40.71,
            longitude = -74.01,
            timezone = "America/New_York",
            utcOffsetSeconds = -4 * 3600,
            hourly = Hourly(
                time = listOf(
                    "2026-11-01T00:00",
                    "2026-11-01T01:00",
                    "2026-11-01T01:00",
                    "2026-11-01T02:00",
                    "2026-11-01T03:00",
                ),
                temperature = listOf(10.0, 11.0, 12.0, 13.0, 14.0),
            ),
        )

        val points = metricSeries(
            forecast,
            WeatherMetric.Temperature,
            SelectedDateOrTime.Day("2026-11-01"),
        )

        assertEquals(listOf(10.0, 11.0, 12.0, 13.0, 14.0), points.map { it.value })
        assertEquals(
            listOf(
                1793505600L, // 00:00 EDT = 04:00Z
                1793509200L, // 01:00 EDT = 05:00Z
                1793512800L, // 01:00 EST = 06:00Z (the repeated hour)
                1793516400L, // 02:00 EST = 07:00Z
                1793520000L, // 03:00 EST = 08:00Z
            ),
            points.map { it.epochSec },
        )
    }
}
