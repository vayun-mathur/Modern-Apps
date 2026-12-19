package com.vayunmathur.weather.ui

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.intents.weather.MAX_FORECAST_LOCATION_CHARS
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.data.WeatherPrefs
import com.vayunmathur.weather.domain.TemperatureUnit
import com.vayunmathur.weather.domain.WeatherMetric
import com.vayunmathur.weather.domain.WindUnit
import com.vayunmathur.weather.intents.LocationQueryInput
import com.vayunmathur.weather.intents.validatedLocationQuery
import com.vayunmathur.weather.network.Current
import com.vayunmathur.weather.network.Daily
import com.vayunmathur.weather.network.ForecastResponse
import com.vayunmathur.weather.network.Hourly
import com.vayunmathur.weather.platform.DisplayUnits
import com.vayunmathur.weather.platform.LocationRow
import com.vayunmathur.weather.platform.LocationUiState
import com.vayunmathur.weather.platform.LocationsUiState
import com.vayunmathur.weather.platform.WeatherActions
import com.vayunmathur.weather.ui.components.DailyCard
import com.vayunmathur.weather.ui.components.HourlyCard
import com.vayunmathur.weather.ui.components.blocks.SunBlock
import com.vayunmathur.weather.ui.components.blocks.WindBlock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class AuditFixesTest {
    @get:Rule
    val rule = createComposeRule()

    private fun sampleLocation() =
        SavedLocation(
            id = 1L,
            name = "Berlin",
            country = "Germany",
            latitude = 52.5,
            longitude = 13.4,
        )

    private fun sampleCurrent() =
        Current(
            time = "2026-07-15T14:30",
            temperature = 25.0,
            apparentTemperature = 26.0,
            relativeHumidity = 50,
            dewPoint = 14.0,
            weatherCode = 2,
            windSpeed = 10.0,
            windDirection = 90,
            pressureMsl = 1013.0,
            visibility = 10000.0,
            cloudCover = 20,
            windGusts = 20.0,
            isDay = 1,
        )

    private fun sampleForecast() =
        ForecastResponse(
            latitude = 52.5,
            longitude = 13.4,
            utcOffsetSeconds = 0,
            current = sampleCurrent(),
            hourly =
                Hourly(
                    time = listOf("2026-07-15T14:00", "2026-07-15T15:00"),
                    temperature = listOf(25.0, 26.0),
                    weatherCode = listOf(2, 61),
                    precipitationProbability = listOf(0, 40),
                    isDay = listOf(1, 1),
                ),
            daily =
                Daily(
                    time = listOf("2026-07-15"),
                    temperatureMax = listOf(27.0),
                    temperatureMin = listOf(17.0),
                    weatherCode = listOf(61),
                    precipitationProbabilityMax = listOf(50),
                ),
        )

    @Test
    fun validatedLocationQueryTrimsAndCapsLength() {
        assertEquals("", validatedLocationQuery(LocationQueryInput("   \t\n  ")))
        val longName = "A".repeat(MAX_FORECAST_LOCATION_CHARS + 50)
        assertEquals(
            MAX_FORECAST_LOCATION_CHARS,
            validatedLocationQuery(LocationQueryInput("  $longName  ")).length,
        )
    }

    @Test
    fun weatherPrefsRecoversFromCorruptFile() =
        runTest {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val dsFile = File(app.filesDir, "datastore/weather.preferences_pb")
            dsFile.parentFile?.mkdirs()
            dsFile.writeBytes(byteArrayOf(0xFF.toByte(), 0x00, 0x01, 0x02, 0x7F))
            val prefs = WeatherPrefs(app)
            assertTrue(prefs.backgroundRefresh.first())
        }

    @Test
    fun weatherMapStateSaverRoundTripsMetricAndTimeIndex() {
        val original =
            WeatherMapState("Temperature").apply {
                selectedMetric = WeatherMetric.WindSpeed
                timeIndex = 7
                userScrubbed = true
            }
        val restored =
            with(WeatherMapState.Saver) {
                val saved =
                    androidx.compose.runtime.saveable
                        .SaverScope { true }
                        .save(original)
                restore(saved!!)
            }
        assertEquals(WeatherMetric.WindSpeed, restored?.selectedMetric)
        assertEquals(7, restored?.timeIndex)
        assertEquals(true, restored?.userScrubbed)
    }

    @Config(qualifiers = "w1100dp-h700dp-land")
    @Test
    fun expandedHomeHidesDrawerCloseButtonInPermanentPanel() {
        rule.setContent {
            HomeScreen(
                state = LocationUiState(location = sampleLocation(), forecast = sampleForecast()),
                units = DisplayUnits(),
                actions = WeatherActions.Noop,
                nowEpochSec = 1760000000L,
                drawerContent = {
                    LocationsScreen(
                        state =
                            LocationsUiState(
                                rows = listOf(LocationRow(sampleLocation(), "No data yet", 2, true)),
                                activeLocationId = 1L,
                            ),
                        actions = WeatherActions.Noop,
                    )
                },
            )
        }
        rule.onNodeWithText("Locations").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
    }

    @Test
    fun accessibilitySemanticsPresentOnWeatherCards() {
        val forecast = sampleForecast()
        rule.setContent {
            androidx.compose.foundation.layout.Column {
                HourlyCard(
                    hourly = forecast.hourly!!,
                    tempUnit = TemperatureUnit.Celsius,
                    use24Hour = true,
                    selectedIsoTime = "2026-07-15T15:00",
                    nowIsoHour = "2026-07-15T14:00",
                    nowEpochSec = 1760000000L,
                )
                DailyCard(
                    daily = forecast.daily!!,
                    tempUnit = TemperatureUnit.Celsius,
                    selectedIsoDate = "2026-07-15",
                    todayIsoDate = "2026-07-15",
                )
            }
        }
        val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        rule.onNodeWithText("Hourly forecast").assert(isHeading)
        rule.onNodeWithText("15").assertIsSelected()
        rule.onNodeWithText("Today").assertIsSelected()
    }

    @Test
    fun accessibilitySemanticsPresentOnWindAndSunBlocks() {
        rule.setContent {
            androidx.compose.foundation.layout.Row {
                androidx.compose.foundation.layout.Box(
                    modifier =
                        androidx.compose.ui.Modifier
                            .weight(1f),
                ) {
                    WindBlock(current = sampleCurrent(), unit = WindUnit.KmH)
                }
                androidx.compose.foundation.layout.Box(
                    modifier =
                        androidx.compose.ui.Modifier
                            .weight(1f),
                ) {
                    SunBlock(
                        sunriseEpochSec = 1767225600L,
                        sunsetEpochSec = 1767268800L,
                        use24Hour = true,
                        daylightDurationSec = 43200.0,
                        nowEpochSec = 1767247200L,
                    )
                }
            }
        }
        rule.onNodeWithContentDescription("Wind from E").assertIsDisplayed()
        rule.onNodeWithContentDescription("Sunrise", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Sunset", substring = true).assertIsDisplayed()
    }
}
