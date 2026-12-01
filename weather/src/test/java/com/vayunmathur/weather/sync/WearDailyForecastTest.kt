package com.vayunmathur.weather.sync

import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.library.wearlink.weather.WearWeatherProtocol
import com.vayunmathur.library.wearlink.weather.buildWearWeatherSnapshot
import com.vayunmathur.weather.network.Daily
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WearDailyForecastTest {

    // Bundle daily window: 15 days, today (2026-07-15) at index 7.
    private val daily = Daily(
        time = (8..22).map { "2026-07-%02d".format(it) },
        weatherCode = (0 until 15).toList(),
        temperatureMax = (0 until 15).map { 20.0 + it },
        temperatureMin = (0 until 15).map { 10.0 + it },
        precipitationProbabilityMax = (0 until 15).map { it * 5 },
    )

    @Test
    fun dailyForecastStartsTodayNotSevenDaysAgo() {
        val days = wearDailyForecast(daily, "2026-07-15T14:00")
        assertEquals("2026-07-15", days.first().dateIso)
        assertEquals(8, days.size)
        // Fields stay attached to their own date: today is index 7.
        assertEquals(7, days.first().weatherCode)
        assertEquals(27.0, days.first().temperatureMaxC)
        assertEquals(17.0, days.first().temperatureMinC)
        assertEquals(35, days.first().precipitationProbabilityMaxPercent)
        assertEquals("2026-07-22", days.last().dateIso)
    }

    @Test
    fun snapshotPublishesUpcomingWeekNotPastWeek() {
        val location = WearWeatherLocation(
            locationId = 1L,
            name = "Loc",
            daily = wearDailyForecast(daily, "2026-07-15T14:00"),
        )
        val snapshot = buildWearWeatherSnapshot(listOf(location), 0L)
        val published = snapshot.locations.single().daily
        assertEquals(WearWeatherProtocol.MAX_DAILY, published.size)
        assertEquals("2026-07-15", published.first().dateIso)
        assertEquals("2026-07-21", published.last().dateIso)
        assertTrue(published.none { it.dateIso < "2026-07-15" })
    }

    @Test
    fun dailyForecastWithoutCurrentKeepsWholeListFromFallbackIndex() {
        // No current time: todayIndex centres the 15-day window at index 7.
        val days = wearDailyForecast(daily, null)
        assertEquals("2026-07-15", days.first().dateIso)
    }

    @Test
    fun dailyForecastMissingDailyIsEmpty() {
        assertEquals(emptyList(), wearDailyForecast(null, "2026-07-15T14:00"))
        assertEquals(emptyList(), wearDailyForecast(Daily(), "2026-07-15T14:00"))
    }
}
