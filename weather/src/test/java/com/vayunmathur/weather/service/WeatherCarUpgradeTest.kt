package com.vayunmathur.weather.service

import android.content.Context
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.testing.TestCarContext
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.domain.TemperatureUnit
import com.vayunmathur.weather.domain.WeatherCondition
import com.vayunmathur.weather.network.Current
import com.vayunmathur.weather.network.Daily
import com.vayunmathur.weather.network.ForecastResponse
import com.vayunmathur.weather.network.Hourly
import com.vayunmathur.weather.service.car.CarForecast
import com.vayunmathur.weather.service.car.WeatherCarDetailScreen
import com.vayunmathur.weather.service.car.WeatherCarIcons
import com.vayunmathur.weather.service.car.WeatherCarLocationsScreen
import com.vayunmathur.weather.service.car.WeatherCarState
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WeatherCarUpgradeTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun carContext(apiLevel: Int = 7): TestCarContext {
        val c = TestCarContext.createCarContext(ctx)
        val field = androidx.car.app.CarContext::class.java.getDeclaredField("mCarAppApiLevel")
        field.isAccessible = true
        field.setInt(c, apiLevel)
        return c
    }

    @Test
    fun conditionBadgesAreColorCodedByWeatherAndTimeOfDay() {
        val clearDay = WeatherCarIcons.badgeColorFor(WeatherCondition.Clear, isDay = true)
        val clearNight = WeatherCarIcons.badgeColorFor(WeatherCondition.Clear, isDay = false)
        val rain = WeatherCarIcons.badgeColorFor(WeatherCondition.Rain, isDay = true)
        val snow = WeatherCarIcons.badgeColorFor(WeatherCondition.Snow, isDay = true)
        val storm = WeatherCarIcons.badgeColorFor(WeatherCondition.Thunderstorm, isDay = true)

        assertNotEquals(clearDay, clearNight)
        assertEquals(5, setOf(clearDay, clearNight, rain, snow, storm).size)
        val bmp = WeatherCarIcons.badgeBitmap(ctx, weatherCode = 0, isDay = true)
        assertEquals(128, bmp.width)
        assertEquals(128, bmp.height)
        assertNotNull(WeatherCarIcons.conditionBadge(ctx, weatherCode = 95, isDay = true))
    }

    @Test
    fun locationsScreenShowsTempConditionHighLowAndColoredBadge() {
        val state = WeatherCarState()
        val loc = SavedLocation(1L, "San Francisco", "United States", 37.77, -122.41, isCurrent = true)
        state.locations = listOf(loc)
        state.putForecast(1L, CarForecast(richForecast()))

        val template = WeatherCarLocationsScreen(carContext(apiLevel = 7), state).onGetTemplate() as ListTemplate
        val row = template.singleList!!.items.first() as Row
        val title = row.title?.toString().orEmpty()
        assertTrue(title.contains("San Francisco · Here"), "title was $title")
        assertTrue(title.contains("°"), "expected temp in title, was $title")
        val line1 = row.texts.first().toString()
        assertTrue(line1.contains("H:") && line1.contains("L:"), "expected high/low in $line1")
        assertNotNull(row.image)
    }

    @Test
    fun detailScreenIncludesHeroBadgeSummaryMetricsNextHoursAndFiveDayCap() {
        val state = WeatherCarState()
        val loc = SavedLocation(1L, "Berlin", "Germany", 52.5, 13.4, isCurrent = false)
        state.locations = listOf(loc)
        state.putForecast(1L, CarForecast(richForecast()))

        val template = WeatherCarDetailScreen(carContext(apiLevel = 7), 1L, state).onGetTemplate() as PaneTemplate
        assertNotNull(template.pane.image)
        val rows = template.pane.rows
        // Now + Next Hours + up to 5 daily rows = at most 7 rows (bounded by host pane limit)
        assertTrue(rows.size in 3..7, "rows=${rows.size}")
        val nowText = rows[0].texts.joinToString(" | ")
        assertTrue(nowText.contains("Feels") && nowText.contains("Humidity") && nowText.contains("Wind"), nowText)
        assertTrue(nowText.contains("Rain") && nowText.contains("UV"), nowText)
        assertEquals("Next Hours", rows[1].title?.toString())
        assertTrue(
            rows[1]
                .texts
                .first()
                .toString()
                .contains("°"),
        )
        assertEquals("Today", rows[2].title?.toString())
    }

    @Test
    fun nextHoursStripFormatsFourUpcomingHoursWithRainChance() {
        val hourly =
            Hourly(
                time =
                    listOf(
                        "2026-07-15T14:00",
                        "2026-07-15T15:00",
                        "2026-07-15T16:00",
                        "2026-07-15T17:00",
                        "2026-07-15T18:00",
                    ),
                temperature = listOf(25.0, 26.0, 24.0, 22.0, 20.0),
                precipitationProbability = listOf(0, 10, 65, 25, 0),
                weatherCode = listOf(2, 2, 61, 61, 3),
            )
        val strip =
            WeatherCarDetailScreen.formatNextHoursStrip(
                hourly = hourly,
                startIndex = 1,
                tempUnit = TemperatureUnit.Celsius,
                use24Hour = false,
            )
        assertTrue(strip.contains("3 PM 26°"), strip)
        assertTrue(strip.contains("4 PM 24° (65%)"), strip)
        assertTrue(strip.contains("5 PM 22° (25%)"), strip)
        assertTrue(strip.contains("6 PM 20°"), strip)
    }

    private fun richForecast(): ForecastResponse =
        ForecastResponse(
            latitude = 52.5,
            longitude = 13.4,
            current =
                Current(
                    time = "2026-07-15T14:30",
                    temperature = 25.0,
                    apparentTemperature = 26.0,
                    relativeHumidity = 55,
                    weatherCode = 2,
                    windSpeed = 14.0,
                    windDirection = 90,
                    isDay = 1,
                ),
            hourly =
                Hourly(
                    time =
                        listOf(
                            "2026-07-15T14:00",
                            "2026-07-15T15:00",
                            "2026-07-15T16:00",
                            "2026-07-15T17:00",
                            "2026-07-15T18:00",
                        ),
                    temperature = listOf(25.0, 26.0, 24.0, 22.0, 20.0),
                    precipitationProbability = listOf(30, 10, 65, 25, 0),
                    weatherCode = listOf(2, 2, 61, 61, 3),
                    uvIndex = listOf(7.0, 6.0, 4.0, 2.0, 1.0),
                    isDay = listOf(1, 1, 1, 1, 1),
                ),
            daily =
                Daily(
                    time =
                        listOf(
                            "2026-07-15",
                            "2026-07-16",
                            "2026-07-17",
                            "2026-07-18",
                            "2026-07-19",
                            "2026-07-20",
                            "2026-07-21",
                        ),
                    temperatureMax = listOf(27.0, 22.0, 19.0, 21.0, 24.0, 25.0, 26.0),
                    temperatureMin = listOf(17.0, 14.0, 12.0, 13.0, 15.0, 16.0, 17.0),
                    weatherCode = listOf(2, 61, 95, 3, 0, 1, 2),
                    precipitationProbabilityMax = listOf(30, 80, 90, 10, 0, 5, 10),
                    uvIndexMax = listOf(7.0, 4.0, 3.0, 5.0, 8.0, 8.0, 7.0),
                ),
        )
}
