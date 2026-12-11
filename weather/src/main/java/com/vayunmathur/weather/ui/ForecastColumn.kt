package com.vayunmathur.weather.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DrawerState
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.friendlyErrorMessage
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.SelectedDateOrTime
import com.vayunmathur.weather.domain.WeatherMetric
import com.vayunmathur.weather.domain.formatHourAxisLabel
import com.vayunmathur.weather.domain.localIsoToUtcIso
import com.vayunmathur.weather.domain.locationZone
import com.vayunmathur.weather.domain.metricSeries
import com.vayunmathur.weather.domain.metricValueFormatter
import com.vayunmathur.weather.domain.parseLocalIsoToEpochSec
import com.vayunmathur.weather.domain.resolveConditions
import com.vayunmathur.weather.platform.DisplayUnits
import com.vayunmathur.weather.platform.LocationUiState
import com.vayunmathur.weather.platform.WeatherActions
import com.vayunmathur.weather.ui.components.CurrentWeatherCard
import com.vayunmathur.weather.ui.components.DailyCard
import com.vayunmathur.weather.ui.components.HourlyCard
import com.vayunmathur.weather.ui.components.MainSearchBar
import com.vayunmathur.weather.ui.components.MetricGraphSheet
import com.vayunmathur.weather.ui.components.SelectedDateTimeHeader
import com.vayunmathur.weather.ui.components.SummaryCard
import com.vayunmathur.weather.ui.components.WeatherBlocks
import com.vayunmathur.library.ui.R as UiR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForecastColumn(
    state: LocationUiState,
    units: DisplayUnits,
    actions: WeatherActions,
    drawerState: DrawerState,
    paddingValues: PaddingValues,
    precipitationNowcast: String?,
    nowEpochSec: Long,
    onOpenMap: (WeatherMetric, String?) -> Unit,
    /** Medium/expanded widths: show the cards in two columns instead of one stretched column. */
    wide: Boolean = false,
    /** False in the expanded layout, whose locations panel is permanent (no drawer to toggle). */
    drawerToggleEnabled: Boolean = true,
) {
    var graphMetric by rememberSaveable(state.location.id) { mutableStateOf<WeatherMetric?>(null) }

    val forecast = state.forecast
    val selected = state.selected
    val scrollState = rememberScrollState()

    if (forecast == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            MainSearchBar(
                paddingValues = paddingValues,
                drawerState = drawerState,
                activeLocation = state.location,
                drawerToggleEnabled = drawerToggleEnabled,
            )
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(bottom = paddingValues.calculateBottomPadding()),
                contentAlignment = Alignment.Center,
            ) {
                val error = state.error
                if (error != null) {
                    ErrorState(
                        title = stringResource(R.string.error_load_forecast),
                        message = friendlyErrorMessage(error),
                        retryLabel = stringResource(UiR.string.retry),
                        onRetry = { actions.refreshAll(force = true) },
                    )
                } else {
                    Text(
                        stringResource(R.string.loading),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().verticalScroll(scrollState)) {
            MainSearchBar(
                paddingValues = paddingValues,
                drawerState = drawerState,
                activeLocation = state.location,
                drawerToggleEnabled = drawerToggleEnabled,
            )

            val current = forecast.current
            val daily = forecast.daily
            val resolved = resolveConditions(forecast, selected)
            // IANA zone of the location: local-ISO strings convert with the
            // offset in force at that instant (DST-aware); the fetch-time
            // utc_offset_seconds is only the fallback when it doesn't resolve.
            val zone = forecast.locationZone()
            val parseIso: (String) -> Long? = { iso ->
                zone?.let { parseLocalIsoToEpochSec(iso, it) }
                    ?: parseLocalIsoToEpochSec(iso, forecast.utcOffsetSeconds)
            }

            var lastSelection by remember { mutableStateOf(selected) }
            LaunchedEffect(selected) { if (selected != null) lastSelection = selected }
            ExpandVisibility(visible = selected != null) {
                (selected ?: lastSelection)?.let { sel ->
                    SelectedDateTimeHeader(
                        selection = sel,
                        use24Hour = units.use24Hour,
                        onClear = { actions.clearSelection() },
                    )
                }
            }

            if (current != null && resolved != null) {
                CurrentWeatherCard(
                    weatherCode = resolved.weatherCode,
                    isDay = resolved.isDay,
                    temperature = resolved.temperature,
                    apparentTemperature = resolved.apparentTemperature,
                    high = resolved.high,
                    low = resolved.low,
                    tempUnit = units.temperature,
                )
            }
            // Wide windows show more at once: the forecast strips in one
            // column, the metric blocks in another, instead of one phone
            // column stretched across the whole width. Compact keeps the
            // single column below (same code path as before).
            if (wide && current != null && resolved != null) {
                androidx.compose.foundation.layout.Row(
                    modifier =
                        Modifier.padding(
                            start = 16.dp,
                            end = 16.dp,
                            top = 24.dp,
                            bottom = paddingValues.calculateBottomPadding(),
                        ),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (selected == null) {
                            SummaryCard(forecast = forecast, tempUnit = units.temperature)
                        }
                        if (forecast.hourly != null) {
                            HourlyCard(
                                hourly = forecast.hourly,
                                tempUnit = units.temperature,
                                utcOffsetSeconds = forecast.utcOffsetSeconds,
                                use24Hour = units.use24Hour,
                                selectedIsoTime = (selected as? SelectedDateOrTime.Time)?.isoTime,
                                onHourSelected = { actions.toggleTime(it) },
                                scrollToIsoDate = (selected as? SelectedDateOrTime.Day)?.isoDate,
                                nowIsoHour = current.time.take(13).let { "$it:00" },
                                nowEpochSec = nowEpochSec,
                                timeZone = zone,
                            )
                        }
                        if (daily != null) {
                            DailyCard(
                                daily = daily,
                                tempUnit = units.temperature,
                                selectedIsoDate = (selected as? SelectedDateOrTime.Day)?.isoDate,
                                onDaySelected = { actions.toggleDay(it) },
                                todayIsoDate = current.time.substringBefore('T'),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        WeatherBlocks(
                            current = resolved.blockCurrent,
                            uvIndex = resolved.uvIndexMax,
                            air = state.airQuality,
                            sunriseEpochSec = resolved.sunriseIso?.let { parseIso(it) },
                            sunsetEpochSec = resolved.sunsetIso?.let { parseIso(it) },
                            precipitationMm = resolved.precipitationSum,
                            precipitationNowcast = precipitationNowcast,
                            daylightDurationSec = resolved.daylightDurationSec,
                            moonPhase = resolved.moonPhase,
                            moonriseEpochSec = resolved.moonriseIso?.let { parseIso(it) },
                            moonsetEpochSec = resolved.moonsetIso?.let { parseIso(it) },
                            onMetricSelected = { graphMetric = it },
                            tempUnit = units.temperature,
                            windUnit = units.wind,
                            pressureUnit = units.pressure,
                            use24Hour = units.use24Hour,
                            nowEpochSec = nowEpochSec,
                            utcOffsetSeconds = forecast.utcOffsetSeconds,
                            timeZone = zone,
                        )
                    }
                }
            } else {
                Column(
                    // Include the navigation-bar inset so the last cards (Air quality /
                    // Pollen) clear the system nav bar and can scroll fully into view.
                    modifier =
                        Modifier.padding(
                            start = 16.dp,
                            end = 16.dp,
                            top = 24.dp,
                            bottom = paddingValues.calculateBottomPadding(),
                        ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (selected == null) {
                        SummaryCard(forecast = forecast, tempUnit = units.temperature)
                    }
                    if (forecast.hourly != null) {
                        HourlyCard(
                            hourly = forecast.hourly,
                            tempUnit = units.temperature,
                            utcOffsetSeconds = forecast.utcOffsetSeconds,
                            use24Hour = units.use24Hour,
                            selectedIsoTime = (selected as? SelectedDateOrTime.Time)?.isoTime,
                            onHourSelected = { actions.toggleTime(it) },
                            scrollToIsoDate = (selected as? SelectedDateOrTime.Day)?.isoDate,
                            nowIsoHour =
                                forecast.current
                                    ?.time
                                    ?.take(13)
                                    ?.let { "$it:00" },
                            nowEpochSec = nowEpochSec,
                            timeZone = zone,
                        )
                    }
                    if (daily != null) {
                        DailyCard(
                            daily = daily,
                            tempUnit = units.temperature,
                            selectedIsoDate = (selected as? SelectedDateOrTime.Day)?.isoDate,
                            onDaySelected = { actions.toggleDay(it) },
                            todayIsoDate = forecast.current?.time?.substringBefore('T'),
                        )
                    }
                    if (current != null && resolved != null) {
                        val sunriseEpoch = resolved.sunriseIso?.let { parseIso(it) }
                        val sunsetEpoch = resolved.sunsetIso?.let { parseIso(it) }
                        val moonriseEpoch = resolved.moonriseIso?.let { parseIso(it) }
                        val moonsetEpoch = resolved.moonsetIso?.let { parseIso(it) }
                        WeatherBlocks(
                            current = resolved.blockCurrent,
                            uvIndex = resolved.uvIndexMax,
                            air = state.airQuality,
                            sunriseEpochSec = sunriseEpoch,
                            sunsetEpochSec = sunsetEpoch,
                            precipitationMm = resolved.precipitationSum,
                            precipitationNowcast = precipitationNowcast,
                            daylightDurationSec = resolved.daylightDurationSec,
                            moonPhase = resolved.moonPhase,
                            moonriseEpochSec = moonriseEpoch,
                            moonsetEpochSec = moonsetEpoch,
                            onMetricSelected = { graphMetric = it },
                            tempUnit = units.temperature,
                            windUnit = units.wind,
                            pressureUnit = units.pressure,
                            use24Hour = units.use24Hour,
                            nowEpochSec = nowEpochSec,
                            utcOffsetSeconds = forecast.utcOffsetSeconds,
                            timeZone = zone,
                        )
                    }
                }
            }
        }

        val gm = graphMetric
        if (gm != null) {
            MetricGraphSheet(
                title = stringResource(gm.title),
                points = metricSeries(forecast, gm, selected),
                valueLabel = metricValueFormatter(gm, units.temperature, units.wind, units.pressure),
                timeLabel = { epoch ->
                    val z = forecast.locationZone()
                    if (z != null) {
                        formatHourAxisLabel(epoch, units.use24Hour, z)
                    } else {
                        formatHourAxisLabel(epoch, units.use24Hour, forecast.utcOffsetSeconds)
                    }
                },
                onOpenMap = {
                    // Selections are naive location-local ISO strings, but the
                    // map's valid_times are UTC: convert with the forecast's
                    // zone so the map opens on the selected hour, not the
                    // same wall-clock string read as UTC.
                    val localIso =
                        when (val s = selected) {
                            is SelectedDateOrTime.Time -> s.isoTime
                            is SelectedDateOrTime.Day -> "${s.isoDate}T00:00"
                            null -> null
                        }
                    val z = forecast.locationZone()
                    val iso =
                        localIso?.let {
                            (
                                z?.let { zz -> localIsoToUtcIso(it, zz) }
                                    ?: localIsoToUtcIso(it, forecast.utcOffsetSeconds)
                            )
                                ?: it
                        }
                    onOpenMap(gm, iso)
                    graphMetric = null
                },
                onDismiss = { graphMetric = null },
            )
        }
    }
}
