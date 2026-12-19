package com.vayunmathur.weather.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme as WearMaterialTheme
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.carhost.CarTemplateView
import com.vayunmathur.library.carhost.HostTemplate
import com.vayunmathur.library.carhost.HostUiAction
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconCalendar
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import com.vayunmathur.weather.R
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.domain.MetricPoint
import com.vayunmathur.weather.domain.PressureUnit
import com.vayunmathur.weather.domain.TemperatureUnit
import com.vayunmathur.weather.domain.WeatherMetric
import com.vayunmathur.weather.domain.formatHourAxisLabel
import com.vayunmathur.weather.domain.formatTemperatureCompact
import com.vayunmathur.weather.domain.formatWind
import com.vayunmathur.weather.domain.WindUnit
import com.vayunmathur.weather.network.AirQualityCurrent
import com.vayunmathur.weather.network.Current
import com.vayunmathur.weather.network.GeocodingResult
import com.vayunmathur.weather.network.Hourly
import com.vayunmathur.weather.platform.DisplayUnits
import com.vayunmathur.weather.platform.LocationRow
import com.vayunmathur.weather.platform.LocationUiState
import com.vayunmathur.weather.platform.LocationsUiState
import com.vayunmathur.weather.platform.WeatherActions
import com.vayunmathur.weather.ui.components.CardsHeader
import com.vayunmathur.weather.ui.components.CurrentWeatherCard
import com.vayunmathur.weather.ui.components.HourlyCard
import com.vayunmathur.weather.ui.components.MetricGraphSheet
import com.vayunmathur.weather.ui.components.blocks.AirQualityBlock
import com.vayunmathur.weather.ui.components.blocks.CloudCoverBlock
import com.vayunmathur.weather.ui.components.blocks.MoonBlock
import com.vayunmathur.weather.ui.components.blocks.PollenBlock
import com.vayunmathur.weather.ui.components.blocks.PrecipitationBlock
import com.vayunmathur.weather.ui.components.blocks.PressureBlock
import com.vayunmathur.weather.ui.components.blocks.SunBlock
import com.vayunmathur.weather.ui.components.blocks.UvIndexBlock
import com.vayunmathur.weather.ui.components.blocks.VisibilityBlock
import kotlinx.datetime.TimeZone

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val CAR = "spec:width=1024dp,height=600dp,dpi=160"
private const val ROUND = "spec:width=227dp,height=227dp,dpi=320"

private const val UTC_OFFSET_SEC = 3600
private const val NOW_EPOCH_SEC = 1_784_122_200L
private const val LATE_NOW_EPOCH_SEC = 1_784_149_200L
private const val SUNRISE_EPOCH_SEC = 1_784_088_300L
private const val SUNSET_EPOCH_SEC = 1_784_146_020L
private const val MOONRISE_EPOCH_SEC = 1_784_119_920L
private const val MOONSET_EPOCH_SEC = 1_784_075_220L

private val FIXTURE_LONDON =
    SavedLocation(
        id = 1,
        name = "London",
        country = "United Kingdom",
        latitude = 51.5072,
        longitude = -0.1276,
        displayOrder = 0,
        isCurrent = true,
    )

private val FIXTURE_TOKYO =
    SavedLocation(
        id = 2,
        name = "Tokyo",
        country = "Japan",
        latitude = 35.6762,
        longitude = 139.6503,
        displayOrder = 1,
    )

private val FIXTURE_SYDNEY =
    SavedLocation(
        id = 3,
        name = "Sydney",
        country = "Australia",
        latitude = -33.8688,
        longitude = 151.2093,
        displayOrder = 2,
    )

private val FIXTURE_CAIRO =
    SavedLocation(
        id = 4,
        name = "Cairo",
        country = "Egypt",
        latitude = 30.0444,
        longitude = 31.2357,
        displayOrder = 3,
    )

private val FIXTURE_OSLO =
    SavedLocation(
        id = 5,
        name = "Oslo",
        country = "Norway",
        latitude = 59.9139,
        longitude = 10.7522,
        displayOrder = 4,
    )

private val FIXTURE_CURRENT =
    Current(
        time = "2026-07-15T14:30",
        temperature = 21.9,
        apparentTemperature = 21.2,
        relativeHumidity = 58,
        dewPoint = 13.4,
        weatherCode = 2,
        windSpeed = 16.4,
        windDirection = 236,
        pressureMsl = 1015.2,
        visibility = 24140.0,
        cloudCover = 80,
        windGusts = 27.8,
        isDay = 1,
    )

private val FIXTURE_HOURLY_MIDNIGHT =
    Hourly(
        time =
            listOf(
                "2026-07-15T22:00",
                "2026-07-15T23:00",
                "2026-07-16T00:00",
                "2026-07-16T01:00",
                "2026-07-16T02:00",
                "2026-07-16T03:00",
            ),
        temperature = listOf(18.5, 17.8, 17.1, 16.5, 16.0, 15.8),
        apparentTemperature = listOf(18.0, 17.2, 16.5, 16.0, 15.5, 15.3),
        relativeHumidity = listOf(72, 75, 78, 80, 82, 84),
        dewPoint = listOf(13.0, 13.0, 12.9, 12.8, 12.7, 12.6),
        weatherCode = listOf(95, 61, 3, 2, 1, 0),
        precipitationProbability = listOf(80, 50, 20, 10, 5, 0),
        precipitation = listOf(3.2, 1.0, 0.0, 0.0, 0.0, 0.0),
        windSpeed = listOf(22.0, 18.0, 14.0, 12.0, 10.0, 9.0),
        windDirection = listOf(240, 235, 230, 225, 220, 215),
        pressureMsl = listOf(1012.0, 1013.0, 1014.0, 1014.5, 1015.0, 1015.5),
        visibility = listOf(10000.0, 12000.0, 15000.0, 18000.0, 20000.0, 22000.0),
        cloudCover = listOf(95, 85, 70, 50, 30, 15),
        windGusts = listOf(38.0, 30.0, 24.0, 20.0, 17.0, 15.0),
        uvIndex = listOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
        isDay = listOf(0, 0, 0, 0, 0, 0),
    )

private val FIXTURE_TEMP_POINTS =
    listOf(
        MetricPoint(1_784_120_400L, 19.0),
        MetricPoint(1_784_124_000L, 21.0),
        MetricPoint(1_784_127_600L, 23.0),
        MetricPoint(1_784_131_200L, 22.0),
        MetricPoint(1_784_134_800L, 20.0),
        MetricPoint(1_784_138_400L, 18.0),
    )

private val FIXTURE_WIND_POINTS =
    listOf(
        MetricPoint(1_784_120_400L, 12.0),
        MetricPoint(1_784_124_000L, 16.0),
        MetricPoint(1_784_127_600L, 24.0),
        MetricPoint(1_784_131_200L, 19.0),
        MetricPoint(1_784_134_800L, 15.0),
    )

private fun aqiSample(usAqi: Int): AirQualityCurrent =
    AirQualityCurrent(
        time = "2026-07-15T14:00",
        usAqi = usAqi,
        alderPollen = 0.0,
        birchPollen = 0.0,
        grassPollen = 0.0,
        mugwortPollen = 0.0,
        olivePollen = 0.0,
        ragweedPollen = 0.0,
    )

private fun pollenSample(grass: Double): AirQualityCurrent =
    AirQualityCurrent(
        time = "2026-07-15T14:00",
        usAqi = 30,
        alderPollen = 0.0,
        birchPollen = 0.0,
        grassPollen = grass,
        mugwortPollen = 0.0,
        olivePollen = 0.0,
        ragweedPollen = 0.0,
    )

@Composable
private fun BlockGrid2x4(
    cells: List<@Composable () -> Unit>,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        ) {
            cells.chunked(2).forEach { rowCells ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    rowCells.forEach { cell ->
                        Box(modifier = Modifier.weight(1f).aspectRatio(1f)) { cell() }
                    }
                    if (rowCells.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun SnackbarBanner(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 4.dp,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/**
 * Non-store screenshot captures (`group = "translate"`) covering every remaining
 * translatable string in `weather/src/main/res/values/strings.xml` so
 * `git.maproj.org/translate` displays exact red-box visual context.
 */
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-empty-home", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90EmptyHome() {
        DynamicTheme(darkTheme = true) {
            EmptyHomeContent(
                requesting = false,
                onAddLocation = {},
                onUseCurrentLocation = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-locating-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91LocatingAndSnackbars() {
        DynamicTheme(darkTheme = true) {
            Box(modifier = Modifier.fillMaxSize()) {
                EmptyHomeContent(
                    requesting = true,
                    onAddLocation = {},
                    onUseCurrentLocation = {},
                )
                Column(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SnackbarBanner(stringResource(R.string.couldn_t_determine_location))
                    SnackbarBanner(stringResource(R.string.location_permission_denied))
                    SnackbarBanner(stringResource(R.string.error_search_locations))
                    SnackbarBanner(stringResource(R.string.error_open_settings))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-forecast-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ForecastError() {
        DynamicTheme(darkTheme = true) {
            HomeScreen(
                state =
                    LocationUiState(
                        location = FIXTURE_LONDON,
                        forecast = null,
                        error = "Unable to reach weather server",
                    ),
                units = DisplayUnits(),
                actions = WeatherActions.Noop,
                nowEpochSec = NOW_EPOCH_SEC,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-search-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93SearchStates() {
        DynamicTheme(darkTheme = true) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    SearchLocationContent(
                        query = "Atlantis",
                        onQueryChange = {},
                        results = emptyList(),
                        searching = false,
                        temps = emptyMap(),
                        tempUnit = TemperatureUnit.Celsius,
                        onPick = {},
                    )
                    SearchLocationContent(
                        query = "Paris",
                        onQueryChange = {},
                        results = emptyList(),
                        searching = true,
                        temps = emptyMap(),
                        tempUnit = TemperatureUnit.Celsius,
                        onPick = {},
                    )
                    SearchLocationContent(
                        query = "Oslo",
                        onQueryChange = {},
                        results =
                            listOf(
                                GeocodingResult(
                                    id = 5,
                                    name = "Oslo",
                                    latitude = 59.9139,
                                    longitude = 10.7522,
                                    country = "Norway",
                                ),
                            ),
                        searching = false,
                        temps = emptyMap(),
                        tempUnit = TemperatureUnit.Celsius,
                        onPick = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-locations-freshness", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94LocationsFreshness() {
        DynamicTheme(darkTheme = true) {
            LocationsScreen(
                state =
                    LocationsUiState(
                        rows =
                            listOf(
                                LocationRow(
                                    location = FIXTURE_LONDON,
                                    description = stringResource(R.string.just_now),
                                    weatherCode = 2,
                                ),
                                LocationRow(
                                    location = FIXTURE_TOKYO,
                                    description = stringResource(R.string.minutes_ago, 12),
                                    weatherCode = 61,
                                    isDay = false,
                                ),
                                LocationRow(
                                    location = FIXTURE_SYDNEY,
                                    description = stringResource(R.string.hours_ago, 2),
                                    weatherCode = 0,
                                ),
                                LocationRow(
                                    location = FIXTURE_CAIRO,
                                    description = stringResource(R.string.days_ago, 3),
                                    weatherCode = 1,
                                ),
                                LocationRow(
                                    location = FIXTURE_OSLO,
                                    description = stringResource(R.string.no_data_yet),
                                    weatherCode = null,
                                ),
                            ),
                        activeLocationId = FIXTURE_LONDON.id,
                    ),
                actions = WeatherActions.Noop,
                initialDeleteLocationId = FIXTURE_TOKYO.id,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-hourly-wmo-summary", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95HourlyWmoSummary() {
        DynamicTheme(darkTheme = true) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CurrentWeatherCard(
                        weatherCode = 95,
                        isDay = true,
                        temperature = 19.0,
                        apparentTemperature = 18.0,
                        high = 22.0,
                        low = 14.0,
                        tempUnit = TemperatureUnit.Celsius,
                    )
                    HourlyCard(
                        hourly = FIXTURE_HOURLY_MIDNIGHT,
                        tempUnit = TemperatureUnit.Celsius,
                        utcOffsetSeconds = UTC_OFFSET_SEC,
                        use24Hour = true,
                        nowIsoHour = "2026-07-15T22:00",
                        nowEpochSec = LATE_NOW_EPOCH_SEC,
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.extraLarge,
                        shadowElevation = 2.dp,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CardsHeader(
                                text = stringResource(R.string.summary_title),
                                icon = { m, c -> IconCalendar(m, c) },
                            )
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.summary_mixed_conditions),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.summary_high_low, "24°", "12°"),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.summary_rain_likely),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.summary_showers_possible),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.summary_slight_chance_rain),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.summary_winds_noticeable),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-blocks-primary", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96BlocksPrimary() {
        DynamicTheme(darkTheme = true) {
            BlockGrid2x4(
                listOf(
                    {
                        SunBlock(
                            sunriseEpochSec = SUNRISE_EPOCH_SEC,
                            sunsetEpochSec = SUNSET_EPOCH_SEC,
                            use24Hour = true,
                            daylightDurationSec = 57720.0,
                            nowEpochSec = NOW_EPOCH_SEC,
                            utcOffsetSeconds = UTC_OFFSET_SEC,
                        )
                    },
                    { PressureBlock(current = FIXTURE_CURRENT, pressureUnit = PressureUnit.Hpa) },
                    { VisibilityBlock(current = FIXTURE_CURRENT, useMiles = false) },
                    { CloudCoverBlock(current = FIXTURE_CURRENT.copy(cloudCover = 80)) },
                    { CloudCoverBlock(current = FIXTURE_CURRENT.copy(cloudCover = 95)) },
                    {
                        PrecipitationBlock(
                            amountMm = 4.2,
                            useInches = false,
                            nowcast = stringResource(R.string.precip_raining_now),
                        )
                    },
                    {
                        PrecipitationBlock(
                            amountMm = 1.5,
                            useInches = false,
                            nowcast = stringResource(R.string.precip_rain_starting_now),
                        )
                    },
                    {
                        PrecipitationBlock(
                            amountMm = 0.8,
                            useInches = false,
                            nowcast = stringResource(R.string.precip_rain_in_min, 15),
                        )
                    },
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-blocks-moon-phases", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97BlocksMoonPhases() {
        DynamicTheme(darkTheme = true) {
            BlockGrid2x4(
                listOf(
                    {
                        MoonBlock(
                            moonPhase = 0.0,
                            moonriseEpochSec = null,
                            moonsetEpochSec = null,
                            use24Hour = true,
                            nowEpochSec = NOW_EPOCH_SEC,
                            utcOffsetSeconds = UTC_OFFSET_SEC,
                        )
                    },
                    {
                        MoonBlock(
                            moonPhase = 0.12,
                            moonriseEpochSec = MOONRISE_EPOCH_SEC,
                            moonsetEpochSec = MOONSET_EPOCH_SEC,
                            use24Hour = true,
                            nowEpochSec = NOW_EPOCH_SEC,
                            utcOffsetSeconds = UTC_OFFSET_SEC,
                        )
                    },
                    {
                        MoonBlock(
                            moonPhase = 0.25,
                            moonriseEpochSec = MOONRISE_EPOCH_SEC,
                            moonsetEpochSec = MOONSET_EPOCH_SEC,
                            use24Hour = true,
                            nowEpochSec = NOW_EPOCH_SEC,
                            utcOffsetSeconds = UTC_OFFSET_SEC,
                        )
                    },
                    {
                        MoonBlock(
                            moonPhase = 0.38,
                            moonriseEpochSec = MOONRISE_EPOCH_SEC,
                            moonsetEpochSec = MOONSET_EPOCH_SEC,
                            use24Hour = true,
                            nowEpochSec = NOW_EPOCH_SEC,
                            utcOffsetSeconds = UTC_OFFSET_SEC,
                        )
                    },
                    {
                        MoonBlock(
                            moonPhase = 0.50,
                            moonriseEpochSec = MOONRISE_EPOCH_SEC,
                            moonsetEpochSec = MOONSET_EPOCH_SEC,
                            use24Hour = true,
                            nowEpochSec = NOW_EPOCH_SEC,
                            utcOffsetSeconds = UTC_OFFSET_SEC,
                        )
                    },
                    {
                        MoonBlock(
                            moonPhase = 0.62,
                            moonriseEpochSec = MOONRISE_EPOCH_SEC,
                            moonsetEpochSec = MOONSET_EPOCH_SEC,
                            use24Hour = true,
                            nowEpochSec = NOW_EPOCH_SEC,
                            utcOffsetSeconds = UTC_OFFSET_SEC,
                        )
                    },
                    {
                        MoonBlock(
                            moonPhase = 0.75,
                            moonriseEpochSec = MOONRISE_EPOCH_SEC,
                            moonsetEpochSec = MOONSET_EPOCH_SEC,
                            use24Hour = true,
                            nowEpochSec = NOW_EPOCH_SEC,
                            utcOffsetSeconds = UTC_OFFSET_SEC,
                        )
                    },
                    {
                        MoonBlock(
                            moonPhase = 0.88,
                            moonriseEpochSec = MOONRISE_EPOCH_SEC,
                            moonsetEpochSec = MOONSET_EPOCH_SEC,
                            use24Hour = true,
                            nowEpochSec = NOW_EPOCH_SEC,
                            utcOffsetSeconds = UTC_OFFSET_SEC,
                        )
                    },
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-blocks-aqi", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98BlocksAqi() {
        DynamicTheme(darkTheme = true) {
            BlockGrid2x4(
                listOf(
                    { AirQualityBlock(air = aqiSample(30)) },
                    { AirQualityBlock(air = aqiSample(75)) },
                    { AirQualityBlock(air = aqiSample(125)) },
                    { AirQualityBlock(air = aqiSample(175)) },
                    { AirQualityBlock(air = aqiSample(250)) },
                    { AirQualityBlock(air = aqiSample(350)) },
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-blocks-uv-pollen", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99BlocksUvPollen() {
        DynamicTheme(darkTheme = true) {
            BlockGrid2x4(
                listOf(
                    { UvIndexBlock(uvIndex = 1.0) },
                    { UvIndexBlock(uvIndex = 4.0) },
                    { UvIndexBlock(uvIndex = 9.0) },
                    { UvIndexBlock(uvIndex = 12.0) },
                    { PollenBlock(air = pollenSample(0.0)) },
                    { PollenBlock(air = pollenSample(5.0)) },
                    { PollenBlock(air = pollenSample(25.0)) },
                    { PollenBlock(air = pollenSample(250.0)) },
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "991-graph-selected", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview991GraphSheetSelected() {
        DynamicTheme(darkTheme = true) {
            Surface(modifier = Modifier.fillMaxSize()) {
                MetricGraphSheet(
                    title = stringResource(WeatherMetric.Temperature.title),
                    points = FIXTURE_TEMP_POINTS,
                    valueLabel = { formatTemperatureCompact(it, TemperatureUnit.Celsius) },
                    timeLabel = { formatHourAxisLabel(it, true, UTC_OFFSET_SEC) },
                    onOpenMap = {},
                    onDismiss = {},
                    initialSelectedIndex = 2,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "992-graph-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview992GraphSheetEmpty() {
        DynamicTheme(darkTheme = true) {
            Surface(modifier = Modifier.fillMaxSize()) {
                MetricGraphSheet(
                    title = stringResource(WeatherMetric.FeelsLike.title),
                    points = emptyList(),
                    valueLabel = { formatTemperatureCompact(it, TemperatureUnit.Celsius) },
                    timeLabel = { formatHourAxisLabel(it, true, UTC_OFFSET_SEC) },
                    onOpenMap = {},
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "993-graph-default", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview993GraphSheetDefault() {
        DynamicTheme(darkTheme = true) {
            Surface(modifier = Modifier.fillMaxSize()) {
                MetricGraphSheet(
                    title = stringResource(WeatherMetric.WindSpeed.title),
                    points = FIXTURE_WIND_POINTS,
                    valueLabel = { formatWind(it, WindUnit.KmH) },
                    timeLabel = { formatHourAxisLabel(it, true, UTC_OFFSET_SEC) },
                    onOpenMap = {},
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "994-map-controls", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview994MapControls() {
        DynamicTheme(darkTheme = true) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier =
                            Modifier
                                .align(Alignment.Center)
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CurrentWeatherCard(
                            weatherCode = 999,
                            isDay = true,
                            temperature = 17.0,
                            apparentTemperature = null,
                            high = null,
                            low = null,
                            tempUnit = TemperatureUnit.Celsius,
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.time),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Legend(
                                    metric = WeatherMetric.WindGusts,
                                    minLabel = "0 km/h",
                                    maxLabel = "100 km/h",
                                )
                            }
                        }
                    }
                    WeatherMapControlsOverlay(
                        selectedMetric = WeatherMetric.Temperature,
                        supportedMetrics = WeatherMetric.entries,
                        loading = true,
                        times = listOf("2026-07-15T14:00Z", "2026-07-15T15:00Z", "2026-07-15T16:00Z"),
                        timeIndex = 1,
                        regionTz = null,
                        userZone = TimeZone.UTC,
                        use24Hour = true,
                        minLabel = "-20°",
                        maxLabel = "40°",
                        onBack = {},
                        onSelectMetric = {},
                        onTimeIndexChange = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "995-car-empty", device = CAR, group = "translate", showSystemUi = false)
    @Composable
    fun Preview995CarEmpty() {
        DynamicTheme(darkTheme = true) {
            Surface(modifier = Modifier.fillMaxSize()) {
                CarTemplateView(
                    HostTemplate.Message(
                        title = stringResource(R.string.app_name),
                        message = stringResource(R.string.car_no_locations),
                        actions =
                            listOf(
                                HostUiAction(stringResource(R.string.car_allow_location)) {},
                            ),
                    ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "996-car-removed", device = CAR, group = "translate", showSystemUi = false)
    @Composable
    fun Preview996CarRemoved() {
        DynamicTheme(darkTheme = true) {
            Surface(modifier = Modifier.fillMaxSize()) {
                CarTemplateView(
                    HostTemplate.Message(
                        title = stringResource(R.string.app_name),
                        message = stringResource(R.string.car_location_removed),
                    ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "997-wear-fallback", device = ROUND, group = "translate")
    @Composable
    fun Preview997WearFallback() {
        PreviewStringCapture {
            WearMaterialTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(WearMaterialTheme.colors.background),
                ) {
                    WearLocationsContent(
                        snapshot =
                            WearWeatherSnapshot(
                                generatedAtMillis = 0L,
                                locations =
                                    listOf(
                                        WearWeatherLocation(
                                            locationId = 1,
                                            name = "",
                                            country = "",
                                            isPrimary = true,
                                            current = null,
                                        ),
                                    ),
                                truncated = true,
                            ),
                        onOpen = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "998-wear-cards-a", device = ROUND, group = "translate")
    @Composable
    fun Preview998WearCardsA() {
        PreviewStringCapture {
            WearMaterialTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(WearMaterialTheme.colors.background),
                ) {
                    androidx.compose.foundation.layout.Column(
                        modifier = Modifier.fillMaxSize().padding(top = 18.dp),
                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
                    ) {
                        WearAqiCard(usAqi = 32)
                        WearPrecipitationCard(
                            precipitationMm = 0.0,
                            weatherCode = 0,
                            unit = com.vayunmathur.weather.domain.WearPrecipitationUnit.Millimeters,
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "999-wear-cards-b", device = ROUND, group = "translate")
    @Composable
    fun Preview999WearCardsB() {
        PreviewStringCapture {
            WearMaterialTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(WearMaterialTheme.colors.background),
                ) {
                    androidx.compose.foundation.layout.Column(
                        modifier = Modifier.fillMaxSize().padding(top = 18.dp),
                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
                    ) {
                        WearPrecipitationCard(
                            precipitationMm = 4.2,
                            weatherCode = 61,
                            unit = com.vayunmathur.weather.domain.WearPrecipitationUnit.Millimeters,
                        )
                        WearPrecipitationCard(
                            precipitationMm = 6.0,
                            weatherCode = 71,
                            unit = com.vayunmathur.weather.domain.WearPrecipitationUnit.Millimeters,
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "999b-wear-cards-c", device = ROUND, group = "translate")
    @Composable
    fun Preview999bWearCardsC() {
        PreviewStringCapture {
            WearMaterialTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(WearMaterialTheme.colors.background),
                ) {
                    androidx.compose.foundation.layout.Column(
                        modifier = Modifier.fillMaxSize().padding(top = 18.dp),
                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
                    ) {
                        WearPollenCard(grassPollen = 15.0, treePollen = 5.0, weedPollen = 0.0)
                        WearBriefDailyCard(
                            daily =
                                listOf(
                                    com.vayunmathur.library.wearlink.weather.WearWeatherDay("2026-07-15", 2, 24.0, 14.0, 10),
                                    com.vayunmathur.library.wearlink.weather.WearWeatherDay("2026-07-16", 0, 26.0, 15.0, 0),
                                ),
                            tempUnit = com.vayunmathur.weather.domain.WearTemperatureUnit.Celsius,
                            onClick = {},
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "999c-wear-empty-updated", device = ROUND, group = "translate")
    @Composable
    fun Preview999cWearEmptyUpdated() {
        PreviewStringCapture {
            WearMaterialTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(WearMaterialTheme.colors.background),
                ) {
                    androidx.compose.foundation.layout.Column(
                        modifier = Modifier.fillMaxSize().padding(top = 60.dp),
                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                    ) {
                        androidx.wear.compose.material.Text(
                            text = androidx.compose.ui.res.stringResource(R.string.wear_empty),
                        )
                        androidx.wear.compose.material.Text(
                            text = androidx.compose.ui.res.stringResource(R.string.wear_updated_at, "14:00"),
                        )
                    }
                }
            }
        }
    }
}
