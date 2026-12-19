package com.vayunmathur.weather.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.library.wearlink.weather.WearWeatherCurrent
import com.vayunmathur.library.wearlink.weather.WearWeatherDay
import com.vayunmathur.library.wearlink.weather.WearWeatherHour
import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.weather.domain.WearPrecipitationUnit
import com.vayunmathur.weather.domain.WearTemperatureUnit
import org.junit.Rule
import org.junit.runner.RunWith
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class WearLocationScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val sampleLocation =
        WearWeatherLocation(
            locationId = 1L,
            name = "Berlin",
            country = "Germany",
            isPrimary = true,
            timezone = "Europe/Berlin",
            current =
                WearWeatherCurrent(
                    timeIso = "2026-12-09T15:00",
                    temperatureC = 10.0,
                    apparentTemperatureC = 8.0,
                    humidityPercent = 65,
                    weatherCode = 2,
                    isDay = true,
                    windSpeedKmh = 14.0,
                    windDirectionDegrees = 200,
                    pressureHpa = 1015.0,
                    uvIndex = 4.0,
                    usAqi = 32,
                    grassPollen = 12.0,
                    treePollen = 4.0,
                    weedPollen = 0.0,
                    precipitationMm = 2.5,
                ),
            hourly =
                listOf(
                    WearWeatherHour("2026-12-09T15:00", 10.0, 2, 20, true),
                    WearWeatherHour("2026-12-09T16:00", 11.0, 3, 35, true),
                    WearWeatherHour("2026-12-09T17:00", 9.0, 61, 60, false),
                    WearWeatherHour("2026-12-09T18:00", 8.0, 61, 50, false),
                ),
            daily =
                listOf(
                    WearWeatherDay(
                        dateIso = "2026-12-09",
                        weatherCode = 3,
                        temperatureMaxC = 12.0,
                        temperatureMinC = 4.0,
                        precipitationProbabilityMaxPercent = 35,
                        sunriseIso = "2026-12-09T08:05",
                        sunsetIso = "2026-12-09T15:52",
                        precipitationSumMm = 2.5,
                        uvIndexMax = 4.0,
                    ),
                    WearWeatherDay(
                        dateIso = "2026-12-10",
                        weatherCode = 1,
                        temperatureMaxC = 14.0,
                        temperatureMinC = 6.0,
                        precipitationProbabilityMaxPercent = 10,
                        sunriseIso = "2026-12-10T08:06",
                        sunsetIso = "2026-12-10T15:52",
                    ),
                ),
            fetchedAtMillis = 1_796_824_800_000L,
        )

    @Test
    fun homeScreenRendersHeroAndBriefCardsAndNavigatesToForecast() {
        val prevLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        var openedTab = -1
        try {
            rule.setContent {
                MaterialTheme {
                    WearLocationContent(
                        location = sampleLocation,
                        locationCount = 2,
                        tempUnit = WearTemperatureUnit.Celsius,
                        precipUnit = WearPrecipitationUnit.Millimeters,
                        is24Hour = false,
                        onOpenForecast = { openedTab = it },
                        onOpenLocations = {},
                        onOpenOnPhone = {},
                    )
                }
            }
            val notDisabled = SemanticsMatcher.keyNotDefined(SemanticsProperties.Disabled)
            rule.onNodeWithText("Berlin").assert(notDisabled).assertIsEnabled()
            rule.onNodeWithText("Hourly forecast").assert(notDisabled).performClick()
            assertEquals(0, openedTab)
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun forecastHourlyTabRenders12HourClockAndPrecipitation() {
        val prevLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            rule.setContent {
                MaterialTheme {
                    WearForecastContent(
                        location = sampleLocation,
                        selectedTab = 0,
                        onSelectTab = {},
                        tempUnit = WearTemperatureUnit.Celsius,
                        is24Hour = false,
                    )
                }
            }
            val notDisabled = SemanticsMatcher.keyNotDefined(SemanticsProperties.Disabled)
            rule.onNodeWithText("Hourly forecast").assert(notDisabled)
            rule.onNodeWithText("Now", substring = true).assert(notDisabled)
            rule.onNodeWithText("4 PM", substring = true).assert(notDisabled)
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun forecastHourlyTabRenders24HourClockWhenEnabled() {
        val prevLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            rule.setContent {
                MaterialTheme {
                    WearForecastContent(
                        location = sampleLocation,
                        selectedTab = 0,
                        onSelectTab = {},
                        tempUnit = WearTemperatureUnit.Celsius,
                        is24Hour = true,
                    )
                }
            }
            rule.onNodeWithText("16:00", substring = true).assertIsEnabled()
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun forecastDailyTabRendersTodayHeroAndDayRows() {
        val prevLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            rule.setContent {
                MaterialTheme {
                    WearForecastContent(
                        location = sampleLocation,
                        selectedTab = 1,
                        onSelectTab = {},
                        tempUnit = WearTemperatureUnit.Celsius,
                        is24Hour = false,
                    )
                }
            }
            rule.onNodeWithText("Daily forecast").assertIsEnabled()
            rule.onNodeWithText("Today", substring = true).assertIsEnabled()
            rule.onNodeWithText("Thu 10", substring = true).assertIsEnabled()
        } finally {
            Locale.setDefault(prevLocale)
        }
    }
}
