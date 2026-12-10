package com.vayunmathur.weather.intents

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.intents.weather.MAX_FORECAST_DAYS
import com.vayunmathur.library.intents.weather.MAX_FORECAST_HOURS
import com.vayunmathur.library.intents.weather.WeatherForecastData
import com.vayunmathur.library.intents.weather.WeatherForecastQuery
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.network.Current
import com.vayunmathur.weather.network.Daily
import com.vayunmathur.weather.network.ForecastResponse
import com.vayunmathur.weather.network.Hourly
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** GetForecastIntent validated contract: caps, saved-place matching, mapping. */
@RunWith(AndroidJUnit4::class)
class GetForecastIntentTest {

    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun validatedQueryClampsDaysHoursAndLocation() {
        assertEquals(MAX_FORECAST_DAYS, validatedForecastQuery(WeatherForecastQuery(location = "X", days = 99)).days)
        assertEquals(3, validatedForecastQuery(WeatherForecastQuery(location = "X", days = 0)).days)
        assertEquals(3, validatedForecastQuery(WeatherForecastQuery(location = "X", days = -4)).days)
        assertEquals(2, validatedForecastQuery(WeatherForecastQuery(location = "X", days = 2)).days)
        assertEquals(1, validatedForecastQuery(WeatherForecastQuery(location = "X", days = 1)).days)
        assertEquals(MAX_FORECAST_HOURS, validatedForecastQuery(WeatherForecastQuery(location = "X", hours = 99)).hours)
        assertEquals(0, validatedForecastQuery(WeatherForecastQuery(location = "X", hours = -1)).hours)
        assertEquals(5, validatedForecastQuery(WeatherForecastQuery(location = "X", hours = 5)).hours)
        val long = validatedForecastQuery(WeatherForecastQuery(location = "  " + "a".repeat(200) + "  "))
        assertEquals(120, long.location.length)
    }

    @Test fun coordinatesAreValidatedAsAnInRangePair() {
        assertTrue(validCoordinates(52.52, 13.405))
        assertTrue(validCoordinates(-90.0, 180.0))
        assertFalse(validCoordinates(90.1, 0.0))
        assertFalse(validCoordinates(0.0, -180.1))
        assertFalse(validCoordinates(Double.NaN, 0.0))
        assertFalse(validCoordinates(0.0, Double.POSITIVE_INFINITY))
    }

    @Test fun savedLocationMatchingPrefersExactAndIgnoresBlankNames() {
        val berlin = SavedLocation(id = 1, name = "Berlin", country = "Germany", latitude = 52.52, longitude = 13.405)
        val bern = SavedLocation(id = 2, name = "Bern", country = "Switzerland", latitude = 46.95, longitude = 7.45)
        val device = SavedLocation(id = 3, name = "", country = "", latitude = 1.0, longitude = 2.0, isCurrent = true)
        val places = listOf(berlin, bern, device)
        assertEquals(berlin, findSavedLocation(places, "berlin"))
        assertEquals(berlin, findSavedLocation(places, "Berlin, Germany"))
        assertEquals(berlin, findSavedLocation(places, "erlin"))
        assertEquals(bern, findSavedLocation(places, "Bern, Switzerland"))
        assertEquals(bern, findSavedLocation(places, "weekend in Bern"))
        assertNull(findSavedLocation(places, "Atlantis"))
        assertNull(findSavedLocation(places, ""))
        assertNull(findSavedLocation(listOf(device), "Berlin"))
    }

    @Test fun mappingCapsDaysAndHoursAndClampsPrecip() {
        val query = validatedForecastQuery(WeatherForecastQuery(location = "X", days = 99, hours = 99))
        val data = forecastResponse().toWeatherForecastData(context, "X", query)
        assertNull(data.error)
        assertEquals(MAX_FORECAST_DAYS, data.days.size)
        assertEquals(MAX_FORECAST_HOURS, data.hours.size)
        assertEquals("2026-01-02", data.days.first().date)
        assertEquals(100, data.days.first().precipChancePercent)
        assertEquals(0, data.hours.first().precipChancePercent)
        assertTrue(data.days.all { it.condition.length <= 60 })
        assertTrue(data.hours.all { it.condition.length <= 60 })
    }

    @Test fun mappingStartsTodayAndNowNotAtSeriesStart() {
        val query = WeatherForecastQuery(location = "X", days = 2, hours = 3)
        val data = forecastResponse().toWeatherForecastData(context, "X", query)
        assertEquals(listOf("2026-01-02", "2026-01-03"), data.days.map { it.date })
        assertEquals(
            listOf("2026-01-02T12:00", "2026-01-02T13:00", "2026-01-02T14:00"),
            data.hours.map { it.time },
        )
    }

    @Test fun blankAndInvalidQueriesReturnTypedErrors() = runTest {
        val blank = GetForecastIntent().performCalculation(WeatherForecastQuery(location = "  "))
        assertEquals("No location given", blank.error)
        assertTrue(blank.days.isEmpty() && blank.hours.isEmpty())
        val invalid = GetForecastIntent().performCalculation(
            WeatherForecastQuery(location = "", latitude = 91.0, longitude = 0.0),
        )
        assertEquals("Invalid coordinates", invalid.error)
        val loneHalf = GetForecastIntent().performCalculation(
            WeatherForecastQuery(location = "", latitude = 10.0),
        )
        assertEquals("Invalid coordinates", loneHalf.error)
        val badLat = GetWeatherIntent().performCalculation(LatLonInput(91.0, 0.0))
        assertEquals("Invalid coordinates", badLat.error)
        val nanLon = GetWeatherIntent().performCalculation(LatLonInput(10.0, Double.NaN))
        assertEquals("Invalid coordinates", nanLon.error)
    }

    @Test fun forecastDtoRoundTrips() {
        val query = validatedForecastQuery(WeatherForecastQuery(location = "Berlin", days = 99, hours = 99))
        val data = forecastResponse().toWeatherForecastData(context, "Berlin", query)
        val json = Json { ignoreUnknownKeys = true }
        val decoded = json.decodeFromString<WeatherForecastData>(
            json.encodeToString(WeatherForecastData.serializer(), data),
        )
        assertEquals(data, decoded)
        assertEquals(
            WeatherForecastQuery(location = "Berlin", days = 3, hours = 6),
            json.decodeFromString<WeatherForecastQuery>("""{"location":"Berlin"}"""),
        )
    }

    private fun forecastResponse(): ForecastResponse {
        // Series start one day / twelve hours before "now" (2026-01-02T12:00)
        // so today/now indexing — not index 0 — decides the window.
        val dates = (1..8).map { "2026-01-0$it" }
        val hourTimes = (0 until 48).map { h ->
            val day = 1 + h / 24
            "2026-01-0${day}T${(h % 24).toString().padStart(2, '0')}:00"
        }
        return ForecastResponse(
            latitude = 52.52,
            longitude = 13.405,
            timezone = "Europe/Berlin",
            current = Current(
                time = "2026-01-02T12:00", temperature = 5.0, apparentTemperature = 3.0,
                relativeHumidity = 80, weatherCode = 61, windSpeed = 10.0, windDirection = 90,
            ),
            hourly = Hourly(
                time = hourTimes,
                temperature = List(48) { it.toDouble() },
                weatherCode = List(48) { 61 },
                precipitationProbability = List(48) { if (it == 36) -5 else 40 },
            ),
            daily = Daily(
                time = dates,
                weatherCode = List(8) { 61 },
                temperatureMax = List(8) { 10.0 + it },
                temperatureMin = List(8) { 1.0 + it },
                precipitationProbabilityMax = List(8) { if (it == 1) 150 else 30 },
            ),
        )
    }
}
