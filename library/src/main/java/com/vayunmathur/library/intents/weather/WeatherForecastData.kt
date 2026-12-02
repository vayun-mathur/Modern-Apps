package com.vayunmathur.library.intents.weather

import kotlinx.serialization.Serializable

/**
 * Cross-app forecast payloads for the Weather app's `GetForecastIntent`,
 * launched by OpenAssistant's `get_weather_forecast` tool. Unlike
 * [WeatherData] (current conditions only), these carry a capped multi-day
 * outlook plus the next few hours — summary values only, never the raw
 * hourly/daily series the bundle holds.
 *
 * Caps are contractual and enforced provider-side in the weather app's
 * `intents/` backend (not just promised in the tool description):
 * [WeatherForecastQuery.days] is clamped to 1..[MAX_FORECAST_DAYS],
 * [WeatherForecastQuery.hours] to 0..[MAX_FORECAST_HOURS], and every
 * condition string is truncated to [MAX_FORECAST_CONDITION_CHARS].
 * Temperatures are Celsius; callers render unit conversion for the user.
 * Every field has a default so older/newer callers can omit fields
 * without breaking decode (library DTO-compat rule).
 */

/** Maximum forecast days a query may return, however large the ask. */
const val MAX_FORECAST_DAYS = 5

/** Forecast days returned when a query does not say (or says 0). */
const val DEFAULT_FORECAST_DAYS = 3

/** Maximum hourly entries a query may return, however large the ask. */
const val MAX_FORECAST_HOURS = 12

/** Hourly entries returned when a query does not say. */
const val DEFAULT_FORECAST_HOURS = 6

/** Maximum characters in a forecast condition label. */
const val MAX_FORECAST_CONDITION_CHARS = 60

/** Maximum characters in a forecast query's location string. */
const val MAX_FORECAST_LOCATION_CHARS = 120

/**
 * Forecast ask: a named place ([location] — a saved Weather place or a
 * catalogue city) or an explicit ([latitude], [longitude]) pair.
 * [location] wins over coordinates when both are supplied.
 */
@Serializable
data class WeatherForecastQuery(
    val location: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val days: Int = DEFAULT_FORECAST_DAYS,
    val hours: Int = DEFAULT_FORECAST_HOURS,
)

/** One day of the outlook: local ISO date, high/low and condition. */
@Serializable
data class ForecastDayData(
    val date: String = "",
    val highC: Double = 0.0,
    val lowC: Double = 0.0,
    val condition: String = "",
    val precipChancePercent: Int = 0,
)

/** One of the next few hours: local ISO time, temperature and condition. */
@Serializable
data class ForecastHourData(
    val time: String = "",
    val temperatureC: Double = 0.0,
    val condition: String = "",
    val precipChancePercent: Int = 0,
)

/**
 * Capped forecast for one place. [error] is non-null only when the
 * lookup failed (no such place, invalid coordinates, no network); the
 * lists are empty in that case and callers should check [error] first.
 */
@Serializable
data class WeatherForecastData(
    val locationName: String? = null,
    val days: List<ForecastDayData> = emptyList(),
    val hours: List<ForecastHourData> = emptyList(),
    val error: String? = null,
)
