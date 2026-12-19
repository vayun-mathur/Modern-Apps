package com.vayunmathur.weather.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.wear.compose.material.MaterialTheme
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.wearlink.weather.WearWeatherCurrent
import com.vayunmathur.library.wearlink.weather.WearWeatherDay
import com.vayunmathur.library.wearlink.weather.WearWeatherHour
import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import com.vayunmathur.weather.domain.WearPrecipitationUnit
import com.vayunmathur.weather.domain.WearTemperatureUnit

/** Round watch, 454x454px class (227dp at 320dpi) — Pixel Watch / Galaxy Watch size. */
private const val ROUND = "spec:width=227dp,height=227dp,dpi=320"

/**
 * Watch store-listing images for the single merged `:weather` APK, rendered from
 * Compose previews instead of from an instrumented test on a device.
 *
 * `./gradlew :weather:metadata` renders these and copies the PNGs into
 * `metadata_data/photos/weather/wear/` — the watch bucket of the merged app's
 * folder — where the release build picks them up.
 */
class WearMetadataPreviews {
    private val berlinFixture =
        WearWeatherLocation(
            locationId = 1,
            name = "Berlin",
            country = "Germany",
            isPrimary = true,
            timezone = "Europe/Berlin",
            current =
                WearWeatherCurrent(
                    timeIso = "2026-07-15T14:00",
                    temperatureC = 21.0,
                    apparentTemperatureC = 20.0,
                    humidityPercent = 54,
                    weatherCode = 2,
                    isDay = true,
                    windSpeedKmh = 12.0,
                    uvIndex = 6.0,
                    usAqi = 28,
                    grassPollen = 18.0,
                    treePollen = 4.0,
                    weedPollen = 0.0,
                    precipitationMm = 0.0,
                ),
            hourly =
                listOf(
                    WearWeatherHour("2026-07-15T14:00", 21.0, 2, 10, true),
                    WearWeatherHour("2026-07-15T15:00", 22.0, 1, 0, true),
                    WearWeatherHour("2026-07-15T16:00", 23.0, 0, 0, true),
                    WearWeatherHour("2026-07-15T17:00", 22.0, 2, 20, true),
                    WearWeatherHour("2026-07-15T18:00", 20.0, 61, 45, true),
                ),
            daily =
                listOf(
                    WearWeatherDay(
                        dateIso = "2026-07-15",
                        weatherCode = 2,
                        temperatureMaxC = 24.0,
                        temperatureMinC = 14.0,
                        precipitationProbabilityMaxPercent = 20,
                        sunriseIso = "2026-07-15T05:02",
                        sunsetIso = "2026-07-15T21:24",
                        precipitationSumMm = 0.0,
                        uvIndexMax = 6.0,
                    ),
                    WearWeatherDay("2026-07-16", 0, 26.0, 15.0, 5),
                    WearWeatherDay("2026-07-17", 61, 19.0, 13.0, 70),
                    WearWeatherDay("2026-07-18", 1, 22.0, 12.0, 10),
                ),
            fetchedAtMillis = 1_784_116_800_000L,
        )

    @PreviewTest
    @Preview(name = "1-home-round", device = ROUND, group = "wear")
    @Composable
    fun Preview1HomeRound() {
        RoundPreview {
            WearLocationContent(
                location = berlinFixture,
                locationCount = 3,
                tempUnit = WearTemperatureUnit.Celsius,
                precipUnit = WearPrecipitationUnit.Millimeters,
                is24Hour = true,
                onOpenForecast = {},
                onOpenLocations = {},
                onOpenOnPhone = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-forecast-hourly-round", device = ROUND, group = "wear")
    @Composable
    fun Preview2ForecastHourlyRound() {
        RoundPreview {
            WearForecastContent(
                location = berlinFixture,
                selectedTab = 0,
                onSelectTab = {},
                tempUnit = WearTemperatureUnit.Celsius,
                is24Hour = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-locations-round", device = ROUND, group = "wear")
    @Composable
    fun Preview3LocationsRound() {
        RoundPreview {
            WearLocationsContent(
                snapshot =
                    WearWeatherSnapshot(
                        generatedAtMillis = 0L,
                        locations =
                            listOf(
                                berlinFixture,
                                WearWeatherLocation(
                                    locationId = 2,
                                    name = "Lisbon",
                                    country = "Portugal",
                                    current =
                                        WearWeatherCurrent(
                                            temperatureC = 25.0,
                                            apparentTemperatureC = 25.0,
                                            humidityPercent = 50,
                                            weatherCode = 0,
                                        ),
                                    daily = listOf(WearWeatherDay("2026-07-15", 0, 27.0, 18.0, 0)),
                                ),
                                WearWeatherLocation(
                                    locationId = 3,
                                    name = "Reykjavik",
                                    country = "Iceland",
                                    current =
                                        WearWeatherCurrent(
                                            temperatureC = 11.0,
                                            apparentTemperatureC = 9.0,
                                            humidityPercent = 80,
                                            weatherCode = 61,
                                        ),
                                    daily = listOf(WearWeatherDay("2026-07-15", 61, 12.0, 8.0, 60)),
                                ),
                            ),
                    ),
                onOpen = {},
            )
        }
    }
}

/** Round-watch framing: wear screens are round-safe by design; clip so the render is too. */
@Composable
private fun RoundPreview(content: @Composable () -> Unit) {
    PreviewStringCapture {
        MaterialTheme {
            Box(
                Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colors.background),
            ) { content() }
        }
    }
}
