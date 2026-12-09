package com.vayunmathur.weather.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.library.wearlink.weather.WearWeatherCurrent
import com.vayunmathur.library.wearlink.weather.WearWeatherDay
import com.vayunmathur.library.wearlink.weather.WearWeatherHour
import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.weather.domain.WearTemperatureUnit
import com.vayunmathur.weather.domain.WearWindUnit
import org.junit.Rule
import org.junit.runner.RunWith
import java.util.Locale
import kotlin.test.Test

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
                ),
            hourly =
                listOf(
                    WearWeatherHour("2026-12-09T15:00", 10.0, 2, 20, true),
                ),
            daily =
                listOf(
                    WearWeatherDay("2026-12-09", 3, 12.0, 4.0, 35),
                ),
        )

    @Test
    fun renders12HourClockCompactDayLabelAndFullContrastNonDisabledRows() {
        val prevLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            rule.setContent {
                MaterialTheme {
                    WearLocationContent(
                        location = sampleLocation,
                        tempUnit = WearTemperatureUnit.Celsius,
                        windUnit = WearWindUnit.KmH,
                        is24Hour = false,
                        onOpenOnPhone = {},
                    )
                }
            }
            val notDisabled = SemanticsMatcher.keyNotDefined(SemanticsProperties.Disabled)
            rule.onNodeWithText("3 PM").assert(notDisabled).assertIsEnabled()
            rule.onNodeWithText("Wed 9").assert(notDisabled).assertIsEnabled()
            rule.onNodeWithText("4°–12°").assert(notDisabled).assertIsEnabled()
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun renders24HourClockWhenEnabled() {
        val prevLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            rule.setContent {
                MaterialTheme {
                    WearLocationContent(
                        location = sampleLocation,
                        tempUnit = WearTemperatureUnit.Celsius,
                        windUnit = WearWindUnit.KmH,
                        is24Hour = true,
                        onOpenOnPhone = {},
                    )
                }
            }
            rule.onNodeWithText("15:00").assertIsEnabled()
        } finally {
            Locale.setDefault(prevLocale)
        }
    }
}
