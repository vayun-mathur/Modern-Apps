package com.vayunmathur.weather.domain

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import com.vayunmathur.weather.R
import com.vayunmathur.weather.network.ForecastResponse
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToInt

/** A metric that has an hourly series we can plot. */
enum class WeatherMetric(@StringRes val title: Int) {
    Temperature(R.string.metric_temperature),
    FeelsLike(R.string.metric_feels_like),
    Humidity(R.string.metric_humidity),
    DewPoint(R.string.dew_point),
    Precipitation(R.string.metric_precipitation),
    WindSpeed(R.string.metric_wind_speed),
    WindGusts(R.string.metric_wind_gusts),
    Pressure(R.string.metric_pressure),
    Visibility(R.string.metric_visibility),
    CloudCover(R.string.metric_cloud_cover),
    UvIndex(R.string.metric_uv_index),
}

/**
 * The bundle `hourly` variable name that backs each metric. Used by the
 * map's grid-sampling query so the same measure shown in the graph can be
 * shaded across the area.
 */
val WeatherMetric.bundleHourlyVar: String
    get() = when (this) {
        WeatherMetric.Temperature -> "temperature_2m"
        WeatherMetric.FeelsLike -> "apparent_temperature"
        WeatherMetric.Humidity -> "relative_humidity_2m"
        WeatherMetric.DewPoint -> "dew_point_2m"
        WeatherMetric.Precipitation -> "precipitation"
        WeatherMetric.WindSpeed -> "wind_speed_10m"
        WeatherMetric.WindGusts -> "wind_gusts_10m"
        WeatherMetric.Pressure -> "pressure_msl"
        WeatherMetric.Visibility -> "visibility"
        WeatherMetric.CloudCover -> "cloud_cover"
        WeatherMetric.UvIndex -> "uv_index"
    }

/** One stop of a color ramp: a raw-unit [value] mapped to a display [color]. */
data class ColorStop(val value: Double, val color: Color)

/**
 * Per-metric color ramp in **raw API units** (°C, km/h, hPa, m, %, mm), sized
 * to each metric's natural range. Feeds the MapLibre `interpolate` fill color
 * on the shaded map; stops are strictly ascending. Display labels still go
 * through the existing unit formatters — the ramp itself is unit-agnostic.
 */
val WeatherMetric.colorRamp: List<ColorStop>
    get() = when (this) {
        WeatherMetric.Temperature, WeatherMetric.FeelsLike, WeatherMetric.DewPoint -> listOf(
            ColorStop(-20.0, Color(0xFF3B4CC0)),
            ColorStop(0.0, Color(0xFF5AC8FA)),
            ColorStop(10.0, Color(0xFF34C759)),
            ColorStop(20.0, Color(0xFFFFD60A)),
            ColorStop(30.0, Color(0xFFFF9500)),
            ColorStop(40.0, Color(0xFFFF3B30)),
        )
        WeatherMetric.Humidity, WeatherMetric.CloudCover -> listOf(
            ColorStop(0.0, Color(0xFFF4E7C3)),
            ColorStop(50.0, Color(0xFF5AC8FA)),
            ColorStop(100.0, Color(0xFF1F4EA8)),
        )
        WeatherMetric.Precipitation -> listOf(
            ColorStop(0.1, Color(0xFFCDE7F0)),
            ColorStop(2.0, Color(0xFF5AC8FA)),
            ColorStop(6.0, Color(0xFF1F76D2)),
            ColorStop(12.0, Color(0xFF7B2FBE)),
        )
        WeatherMetric.WindSpeed -> listOf(
            ColorStop(0.0, Color(0xFFE8F5E9)),
            ColorStop(20.0, Color(0xFF66BB6A)),
            ColorStop(40.0, Color(0xFFFFD60A)),
            ColorStop(70.0, Color(0xFFFF9500)),
            ColorStop(100.0, Color(0xFFFF3B30)),
        )
        WeatherMetric.WindGusts -> listOf(
            ColorStop(0.0, Color(0xFFE8F5E9)),
            ColorStop(30.0, Color(0xFF66BB6A)),
            ColorStop(60.0, Color(0xFFFFD60A)),
            ColorStop(90.0, Color(0xFFFF9500)),
            ColorStop(120.0, Color(0xFFFF3B30)),
        )
        WeatherMetric.Pressure -> listOf(
            ColorStop(980.0, Color(0xFF7B2FBE)),
            ColorStop(1000.0, Color(0xFF5AC8FA)),
            ColorStop(1013.0, Color(0xFF34C759)),
            ColorStop(1030.0, Color(0xFFFF9500)),
            ColorStop(1050.0, Color(0xFFFF3B30)),
        )
        WeatherMetric.Visibility -> listOf(
            ColorStop(0.0, Color(0xFF5D4037)),
            ColorStop(2000.0, Color(0xFFFF9500)),
            ColorStop(8000.0, Color(0xFFFFD60A)),
            ColorStop(20000.0, Color(0xFF5AC8FA)),
        )
        WeatherMetric.UvIndex -> listOf(
            ColorStop(0.0, Color(0xFF34C759)),
            ColorStop(3.0, Color(0xFFFFD60A)),
            ColorStop(6.0, Color(0xFFFF9500)),
            ColorStop(8.0, Color(0xFFFF3B30)),
            ColorStop(11.0, Color(0xFF7B2FBE)),
        )
    }

/**
 * Metrics that can be shaded on the map. Precipitation and wind gusts are
 * excluded: the DWD ICON `.om` spatial fields for them don't render usefully.
 */
val mapMetrics: List<WeatherMetric> = WeatherMetric.entries.filter {
    it != WeatherMetric.Precipitation && it != WeatherMetric.WindGusts
}

/**
 * Per-metric display formatter for a raw metric value, honoring the user's
 * unit preferences. Shared by the graph value labels and the map legend so the
 * two never drift.
 */
fun metricValueFormatter(
    metric: WeatherMetric,
    tempUnit: TemperatureUnit,
    windUnit: WindUnit,
    pressureUnit: PressureUnit,
): (Double) -> String = when (metric) {
    WeatherMetric.Temperature, WeatherMetric.FeelsLike, WeatherMetric.DewPoint ->
        { v -> formatTemperatureCompact(v, tempUnit) }
    WeatherMetric.Humidity, WeatherMetric.CloudCover ->
        { v -> if (v.isFinite()) "${v.roundToInt()}%" else "—" }
    WeatherMetric.Precipitation ->
        { v -> formatPrecipitation(v, windUnit) }
    WeatherMetric.WindSpeed, WeatherMetric.WindGusts ->
        { v -> formatWind(v, windUnit) }
    WeatherMetric.Pressure ->
        { v -> formatPressure(v, pressureUnit) }
    WeatherMetric.Visibility ->
        { v -> formatVisibility(v, windUnit) }
    WeatherMetric.UvIndex ->
        { v -> if (v.isFinite()) v.roundToInt().toString() else "—" }
}

private fun formatVisibility(v: Double, windUnit: WindUnit): String {
    if (!v.isFinite()) return "—"
    return if (windUnit == WindUnit.Mph) {
        "${metersToMiles(v).roundToInt()} mi"
    } else {
        "${(v / METERS_PER_KM).roundToInt()} km"
    }
}

/** Meters in a kilometre. */
private const val METERS_PER_KM = 1000.0

/** Seconds in an hour (the hourly series step). */
private const val SECONDS_PER_HOUR = 3600L

private fun formatPrecipitation(v: Double, windUnit: WindUnit): String {
    if (!v.isFinite()) return "—"
    return if (windUnit == WindUnit.Mph) {
        String.format(java.util.Locale.US, "%.2f in", mmToInches(v))
    } else {
        String.format(java.util.Locale.US, "%.1f mm", v)
    }
}

/** A single (time, raw value) sample. Values are in API units (°C, km/h, hPa, m, %, mm). */
data class MetricPoint(val epochSec: Long, val value: Double)

/**
 * Extract the hourly series for [metric] over exactly one local calendar day
 * (midnight to midnight): the selected day/hour's date, or today when nothing
 * is selected. Values are raw API units; callers format them for display.
 */
fun metricSeries(
    forecast: ForecastResponse,
    metric: WeatherMetric,
    selected: SelectedDateOrTime?,
): List<MetricPoint> {
    val hourly = forecast.hourly ?: return emptyList()
    val raw = rawSeries(hourly, metric)
    val targetDate = targetDateFor(forecast, selected)
    return collectDayPoints(hourly.time, raw, targetDate, forecast)
}

private fun rawSeries(
    hourly: com.vayunmathur.weather.network.Hourly,
    metric: WeatherMetric,
): List<Double?> {
    val outcome: List<Double?> = when (metric) {
        WeatherMetric.Temperature -> hourly.temperature
        WeatherMetric.FeelsLike -> hourly.apparentTemperature
        WeatherMetric.Humidity -> hourly.relativeHumidity.map { it.toDouble() }
        WeatherMetric.DewPoint -> hourly.dewPoint
        WeatherMetric.Precipitation -> hourly.precipitation
        WeatherMetric.WindSpeed -> hourly.windSpeed
        WeatherMetric.WindGusts -> hourly.windGusts
        WeatherMetric.Pressure -> hourly.pressureMsl
        WeatherMetric.Visibility -> hourly.visibility
        WeatherMetric.CloudCover -> hourly.cloudCover.map { it.toDouble() }
        WeatherMetric.UvIndex -> hourly.uvIndex
    }
    return outcome
}

private fun targetDateFor(
    forecast: ForecastResponse,
    selected: SelectedDateOrTime?,
): String = when (selected) {
    is SelectedDateOrTime.Day -> selected.isoDate
    is SelectedDateOrTime.Time -> selected.isoTime.substringBefore('T')
    // No selection: plot today (the location's local calendar day) so the
    // graph always runs midnight-to-midnight, never a rolling 24h window.
    null -> todayIsoDate(forecast)
}

private fun collectDayPoints(
    times: List<String>,
    raw: List<Double?>,
    targetDate: String,
    forecast: ForecastResponse,
): List<MetricPoint> {
    val zone = forecast.locationZone()
    val out = ArrayList<MetricPoint>()
    var prevEpoch: Long? = null
    for (i in times.indices) {
        val iso = times[i]
        if (iso.substringBefore('T') != targetDate) continue
        // Zone-aware when the IANA zone resolves (the offset in force at
        // that local time); the fetch-time offset is the fallback.
        var epoch = (zone?.let { parseLocalIsoToEpochSec(iso, it) }
            ?: parseLocalIsoToEpochSec(iso, forecast.utcOffsetSeconds)) ?: continue
        // On a fall-back day the repeated wall hour (e.g. 01:00 in
        // America/New_York) appears twice in the naive-local list, and
        // the zone resolves both spellings to the earlier instant. The
        // rows are chronological, so push a repeated instant forward
        // an hour at a time until it is after its predecessor — the
        // second 01:00 lands on its true (post-transition) epoch
        // instead of stacking on the first, leaving no gap at 06:00Z.
        // Track the epoch even for null-valued rows so a missing value
        // in the first occurrence cannot re-anchor the second.
        val prev = prevEpoch
        if (prev != null) {
            while (epoch <= prev) epoch += SECONDS_PER_HOUR
        }
        prevEpoch = epoch
        val value = raw.getOrNull(i)?.takeIf { it.isFinite() } ?: continue
        out.add(MetricPoint(epoch, value))
    }
    return out
}
