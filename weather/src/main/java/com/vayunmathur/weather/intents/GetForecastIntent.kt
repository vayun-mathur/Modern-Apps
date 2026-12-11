package com.vayunmathur.weather.intents

import android.content.Context
import com.vayunmathur.library.intents.weather.DEFAULT_FORECAST_DAYS
import com.vayunmathur.library.intents.weather.ForecastDayData
import com.vayunmathur.library.intents.weather.ForecastHourData
import com.vayunmathur.library.intents.weather.MAX_FORECAST_CONDITION_CHARS
import com.vayunmathur.library.intents.weather.MAX_FORECAST_DAYS
import com.vayunmathur.library.intents.weather.MAX_FORECAST_HOURS
import com.vayunmathur.library.intents.weather.MAX_FORECAST_LOCATION_CHARS
import com.vayunmathur.library.intents.weather.WeatherForecastData
import com.vayunmathur.library.intents.weather.WeatherForecastQuery
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.weather.data.GeoDatabase
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.data.WeatherRepository
import com.vayunmathur.weather.domain.nowIndex
import com.vayunmathur.weather.domain.todayIndex
import com.vayunmathur.weather.domain.weatherConditionForCode
import com.vayunmathur.weather.network.ForecastResponse
import com.vayunmathur.weather.network.WeatherApi
import com.vayunmathur.weather.network.WxStatic
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

/**
 * "Headless" activity launched by OpenAssistant's `get_weather_forecast`
 * tool. Resolves the query's named place — the user's saved Weather
 * places first, then the on-device catalogue — or its explicit
 * coordinates, fetches the bundle, and returns a capped summary:
 * at most [MAX_FORECAST_DAYS] days and [MAX_FORECAST_HOURS] hourly
 * entries, one distilled value per field. The bundle's raw hourly/daily
 * series never cross the wire. No UI — the activity finishes immediately
 * as dictated by the [AssistantIntent] base class.
 */
@OptIn(InternalSerializationApi::class)
class GetForecastIntent :
    AssistantIntent<WeatherForecastQuery, WeatherForecastData>(
        inputSerializer = serializer<WeatherForecastQuery>(),
        outputSerializer = serializer<WeatherForecastData>(),
    ) {
    // Broad catch is deliberate: a headless assistant intent must return a payload,
    // never throw, and network plus parsing throw undocumented RuntimeExceptions.
    @Suppress("TooGenericExceptionCaught")
    override suspend fun performCalculation(input: WeatherForecastQuery): WeatherForecastData {
        val query = validatedForecastQuery(input)
        return try {
            if (baseContext != null) {
                NetworkClient.init(this, TrustBundle.FIRST_PARTY)
                WxStatic.init(this)
            }
            forecastFor(query) ?: errorWeatherForecast(
                query.location.takeIf { it.isNotBlank() },
                when {
                    query.location.isNotBlank() -> "No location matched '${query.location}'"
                    query.latitude != null || query.longitude != null -> "Invalid coordinates"
                    else -> "No location given"
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorWeatherForecast(
                query.location.takeIf { it.isNotBlank() },
                e.message ?: "Failed to fetch forecast",
            )
        }
    }

    private suspend fun forecastFor(query: WeatherForecastQuery): WeatherForecastData? {
        if (query.location.isNotBlank()) {
            return forecastForNamedLocation(query)
        }
        val latitude = query.latitude
        val longitude = query.longitude
        if (latitude == null || longitude == null || !validCoordinates(latitude, longitude)) {
            return null
        }
        val forecast = WeatherApi.forecast(latitude, longitude)
        return forecast.toWeatherForecastData(this, locationName = null, query)
    }

    private suspend fun forecastForNamedLocation(query: WeatherForecastQuery): WeatherForecastData? {
        // Saved places first (they are the places the user actually tracks), then the catalogue.
        findSavedLocation(savedLocations(), query.location)?.let { saved ->
            val forecast = WeatherApi.forecast(saved.latitude, saved.longitude)
            return forecast.toWeatherForecastData(this, savedLabel(saved), query)
        }
        if (baseContext != null) {
            GeoDatabase.init(this)
            GeoDatabase.prepare()
        }
        val place =
            WeatherApi.geocode(query.location, limit = 1).results.firstOrNull()
                ?: return null
        val forecast = WeatherApi.forecast(place.latitude, place.longitude)
        val label =
            listOfNotNull(place.name, place.country)
                .filter { it.isNotBlank() }
                .joinToString(", ")
        return forecast.toWeatherForecastData(this, label.ifBlank { place.name }, query)
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun savedLocations(): List<SavedLocation> =
        try {
            if (baseContext == null) emptyList() else WeatherRepository.get(this).getLocations()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status("GetForecastIntent", "Failed to read saved locations: ${e.message}")
            emptyList()
        }
}

private const val MIN_LATITUDE = -90.0
private const val MAX_LATITUDE = 90.0
private const val MIN_LONGITUDE = -180.0
private const val MAX_LONGITUDE = 180.0

/**
 * The validated form of a raw query: location trimmed and truncated to
 * [MAX_FORECAST_LOCATION_CHARS], days clamped to 1..[MAX_FORECAST_DAYS]
 * (0/negative means "unspecified" and becomes [DEFAULT_FORECAST_DAYS]),
 * hours clamped to 0..[MAX_FORECAST_HOURS].
 */
internal fun validatedForecastQuery(input: WeatherForecastQuery): WeatherForecastQuery =
    WeatherForecastQuery(
        location = input.location.trim().take(MAX_FORECAST_LOCATION_CHARS),
        latitude = input.latitude,
        longitude = input.longitude,
        days = if (input.days <= 0) DEFAULT_FORECAST_DAYS else input.days.coerceAtMost(MAX_FORECAST_DAYS),
        hours = input.hours.coerceIn(0, MAX_FORECAST_HOURS),
    )

/** True when both coordinates are finite and in range; lone halves are invalid. */
internal fun validCoordinates(
    latitude: Double,
    longitude: Double,
): Boolean =
    latitude.isFinite() &&
        longitude.isFinite() &&
        latitude in MIN_LATITUDE..MAX_LATITUDE &&
        longitude in MIN_LONGITUDE..MAX_LONGITUDE

/**
 * The saved place a query names: an exact (case-insensitive) name or
 * "name, country" match wins, then a substring match either way.
 * Blank-named rows (an unresolved device location) never match.
 */
internal fun findSavedLocation(
    locations: List<SavedLocation>,
    query: String,
): SavedLocation? {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return null
    val named = locations.filter { it.name.isNotBlank() }
    return named.firstOrNull { saved ->
        saved.name.trim().lowercase() == needle || savedLabel(saved).lowercase() == needle
    } ?: named.firstOrNull { saved ->
        val name = saved.name.trim().lowercase()
        name.contains(needle) || needle.contains(name)
    }
}

internal fun savedLabel(saved: SavedLocation): String =
    listOf(saved.name, saved.country).filter { it.isNotBlank() }.joinToString(", ")

internal fun errorWeatherForecast(
    locationName: String?,
    error: String,
) = WeatherForecastData(
    locationName = locationName,
    error = error,
)

/**
 * Distill a full [ForecastResponse] into the capped cross-app forecast:
 * [WeatherForecastQuery.days] daily entries starting today and
 * [WeatherForecastQuery.hours] hourly entries starting now. Out-of-range
 * or missing series values degrade to defaults, never raw arrays.
 */
internal fun ForecastResponse.toWeatherForecastData(
    context: Context,
    locationName: String?,
    query: WeatherForecastQuery,
): WeatherForecastData {
    val dayStart = todayIndex(daily, current?.time)
    val days =
        daily?.let { d ->
            (dayStart until minOf(dayStart + query.days, d.time.size)).map { i ->
                ForecastDayData(
                    date = d.time.getOrElse(i) { "" },
                    highC = d.temperatureMax.getOrElse(i) { 0.0 },
                    lowC = d.temperatureMin.getOrElse(i) { 0.0 },
                    condition =
                        d.weatherCode.getOrNull(i)?.let {
                            context
                                .getString(weatherConditionForCode(it).label)
                                .take(MAX_FORECAST_CONDITION_CHARS)
                        } ?: "",
                    precipChancePercent = d.precipitationProbabilityMax.getOrElse(i) { 0 }.coerceIn(0, 100),
                )
            }
        } ?: emptyList()

    val hourStart = nowIndex(hourly, current?.time)
    val hours =
        hourly?.let { h ->
            (hourStart until minOf(hourStart + query.hours, h.time.size)).map { i ->
                ForecastHourData(
                    time = h.time.getOrElse(i) { "" },
                    temperatureC = h.temperature.getOrElse(i) { 0.0 },
                    condition =
                        h.weatherCode.getOrNull(i)?.let {
                            context
                                .getString(weatherConditionForCode(it).label)
                                .take(MAX_FORECAST_CONDITION_CHARS)
                        } ?: "",
                    precipChancePercent = h.precipitationProbability.getOrElse(i) { 0 }.coerceIn(0, 100),
                )
            }
        } ?: emptyList()

    if (days.isEmpty() && hours.isEmpty()) {
        return errorWeatherForecast(locationName, "No forecast available")
    }
    return WeatherForecastData(locationName = locationName, days = days, hours = hours)
}
