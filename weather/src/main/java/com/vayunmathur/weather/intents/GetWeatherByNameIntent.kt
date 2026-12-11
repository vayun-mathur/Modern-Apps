package com.vayunmathur.weather.intents

import com.vayunmathur.library.intents.weather.MAX_FORECAST_LOCATION_CHARS
import com.vayunmathur.library.intents.weather.WeatherData
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.weather.data.GeoDatabase
import com.vayunmathur.weather.network.WeatherApi
import com.vayunmathur.weather.network.WxStatic
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer

/** Input payload for [GetWeatherByNameIntent]: a free-form city/place name. */
@Serializable
data class LocationQueryInput(
    val name: String,
)

/** Validated form of [LocationQueryInput]: trimmed and bounded to [MAX_FORECAST_LOCATION_CHARS]. */
internal fun validatedLocationQuery(input: LocationQueryInput): String =
    input.name.trim().take(MAX_FORECAST_LOCATION_CHARS)

/**
 * "Headless" activity launched by OpenAssistant's `get_weather_by_name`
 * tool. Resolves [LocationQueryInput.name] against the on-device catalogue,
 * then fetches a forecast for the first match. Returns [WeatherData] with
 * `error` set if no place matched or the network call failed.
 */
@OptIn(InternalSerializationApi::class)
class GetWeatherByNameIntent :
    AssistantIntent<LocationQueryInput, WeatherData>(
        inputSerializer = serializer<LocationQueryInput>(),
        outputSerializer = serializer<WeatherData>(),
    ) {
    // Broad catch is deliberate: a headless assistant intent must return a payload,
    // never throw, and network plus parsing throw undocumented RuntimeExceptions.
    @Suppress("TooGenericExceptionCaught")
    override suspend fun performCalculation(input: LocationQueryInput): WeatherData {
        val query = validatedLocationQuery(input)
        if (query.isEmpty()) {
            return errorWeatherData(null, "No location given")
        }
        return try {
            if (baseContext != null) {
                NetworkClient.init(this, TrustBundle.FIRST_PARTY)
                WxStatic.init(this)
                GeoDatabase.init(this)
                GeoDatabase.prepare()
            }
            val matches = WeatherApi.geocode(query, limit = 1).results
            val place =
                matches.firstOrNull()
                    ?: return errorWeatherData(query, "No location matched '$query'")
            val forecast = WeatherApi.forecast(place.latitude, place.longitude)
            val label =
                listOfNotNull(place.name, place.country)
                    .filter { it.isNotBlank() }
                    .joinToString(", ")
            forecast.toWeatherData(this, locationName = label.ifBlank { place.name })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorWeatherData(query, e.message ?: "Failed to fetch forecast")
        }
    }
}
