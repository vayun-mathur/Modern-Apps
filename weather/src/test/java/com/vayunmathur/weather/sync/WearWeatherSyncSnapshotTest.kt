package com.vayunmathur.weather.sync

import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.data.WeatherCache
import com.vayunmathur.weather.data.weatherJson
import com.vayunmathur.weather.network.Current
import com.vayunmathur.weather.network.Daily
import com.vayunmathur.weather.network.ForecastResponse
import com.vayunmathur.weather.network.Hourly
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class WearWeatherSyncSnapshotTest {
    private fun epochMs(isoUtc: String): Long = Instant.parse(isoUtc).toEpochMilliseconds()

    private fun sampleForecast(
        timezone: String = "America/Los_Angeles",
        utcOffsetSeconds: Int = -25_200,
        curTime: String = "2026-07-15T08:00",
        curTemp: Double = 14.0,
    ): ForecastResponse {
        // 48 hours covering 2026-07-15T00:00 .. 2026-07-16T23:00
        val hourlyTimes =
            (0 until 48).map { h ->
                val day = 15 + (h / 24)
                val hour = h % 24
                "2026-07-%02dT%02d:00".format(day, hour)
            }
        val dailyTimes = (8..22).map { "2026-07-%02d".format(it) }
        return ForecastResponse(
            latitude = 37.77,
            longitude = -122.42,
            timezone = timezone,
            utcOffsetSeconds = utcOffsetSeconds,
            current =
                Current(
                    time = curTime,
                    temperature = curTemp,
                    apparentTemperature = curTemp - 1.0,
                    relativeHumidity = 70,
                    weatherCode = 3,
                    windSpeed = 12.0,
                    windDirection = 270,
                    pressureMsl = 1012.0,
                    isDay = 1,
                ),
            hourly =
                Hourly(
                    time = hourlyTimes,
                    temperature = hourlyTimes.indices.map { 10.0 + it },
                    apparentTemperature = hourlyTimes.indices.map { 9.0 + it },
                    relativeHumidity = hourlyTimes.indices.map { 40 + (it % 40) },
                    weatherCode = hourlyTimes.indices.map { if (it % 2 == 0) 0 else 2 },
                    precipitationProbability = hourlyTimes.indices.map { (it * 3) % 100 },
                    windSpeed = hourlyTimes.indices.map { 5.0 + it * 0.5 },
                    windDirection = hourlyTimes.indices.map { (it * 15) % 360 },
                    pressureMsl = hourlyTimes.indices.map { 1010.0 + (it % 10) },
                    isDay = hourlyTimes.indices.map { if (it % 24 in 6..19) 1 else 0 },
                ),
            daily =
                Daily(
                    time = dailyTimes,
                    weatherCode = dailyTimes.indices.map { it % 4 },
                    temperatureMax = dailyTimes.indices.map { 20.0 + it },
                    temperatureMin = dailyTimes.indices.map { 10.0 + it },
                    precipitationProbabilityMax = dailyTimes.indices.map { it * 5 },
                ),
        )
    }

    private fun cacheFor(
        forecast: ForecastResponse,
        fetchedAtEpochMs: Long,
    ): WeatherCache =
        WeatherCache(
            latRounded = forecast.latitude,
            lonRounded = forecast.longitude,
            forecastJson = weatherJson.encodeToString(forecast),
            fetchedAtEpochMs = fetchedAtEpochMs,
        )

    @Test
    fun slicesHourlyAndDailyFromWallClockAndSynthesizesCurrentWhenCacheStale() {
        val loc = SavedLocation(id = 1L, name = "San Francisco", country = "US", latitude = 37.77, longitude = -122.42, isCurrent = true)
        val forecast = sampleForecast(curTime = "2026-07-15T08:00", curTemp = 14.0)
        // Fetched at 08:00 PDT (= 15:00 UTC)
        val fetchedAt = epochMs("2026-07-15T15:00:00Z")
        // Snapshot built at 14:30 PDT (= 21:30 UTC), 6.5 hours later (> 1 hour stale)
        val now = epochMs("2026-07-15T21:30:00Z")

        val snap = assertNotNull(buildSnapshotFromData(listOf(loc), mapOf(1L to cacheFor(forecast, fetchedAt)), now))
        assertEquals(now, snap.generatedAtMillis)
        assertEquals(fetchedAt, snap.fetchedAtMillis)

        val mapped = snap.locations.single()
        assertEquals(fetchedAt, mapped.fetchedAtMillis)
        // Hourly sliced from 14:00 PDT, NOT stale fetch-time 08:00 PDT
        assertEquals("2026-07-15T14:00", mapped.hourly.first().timeIso)
        // Daily sliced from 2026-07-15
        assertEquals("2026-07-15", mapped.daily.first().dateIso)
        // Current synthesized from index 14 (2026-07-15T14:00 -> temp 24.0, feels 23.0, code 0)
        val cur = assertNotNull(mapped.current)
        assertEquals("2026-07-15T14:00", cur.timeIso)
        assertEquals(24.0, cur.temperatureC)
        assertEquals(23.0, cur.apparentTemperatureC)
        assertEquals(0, cur.weatherCode)
        assertEquals(54, cur.humidityPercent)
        assertEquals(12.0, cur.windSpeedKmh)
        assertEquals(210, cur.windDirectionDegrees)
        assertEquals(1014.0, cur.pressureHpa)
    }

    @Test
    fun rollsDailyOverToNextDayAtLocationMidnightEvenIfFetchWasPreviousDay() {
        val loc = SavedLocation(id = 1L, name = "San Francisco", country = "US", latitude = 37.77, longitude = -122.42, isCurrent = true)
        val forecast = sampleForecast(curTime = "2026-07-15T23:00")
        val fetchedAt = epochMs("2026-07-16T06:00:00Z") // 2026-07-15 23:00 PDT
        // 2 hours later: 2026-07-16 01:00 PDT (= 08:00 UTC)
        val now = epochMs("2026-07-16T08:00:00Z")

        val snap = assertNotNull(buildSnapshotFromData(listOf(loc), mapOf(1L to cacheFor(forecast, fetchedAt)), now))
        val mapped = snap.locations.single()
        assertEquals("2026-07-16T01:00", mapped.hourly.first().timeIso)
        assertEquals("2026-07-16", mapped.daily.first().dateIso)
        assertEquals("2026-07-16T01:00", assertNotNull(mapped.current).timeIso)
    }

    @Test
    fun freshCacheKeepsOriginalCurrentObservationAndPreservesFetchedTimestamp() {
        val loc = SavedLocation(id = 1L, name = "San Francisco", country = "US", latitude = 37.77, longitude = -122.42, isCurrent = true)
        val forecast = sampleForecast(curTime = "2026-07-15T08:15", curTemp = 14.5)
        val fetchedAt = epochMs("2026-07-15T15:15:00Z") // 08:15 PDT
        val now = epochMs("2026-07-15T15:45:00Z") // 08:45 PDT (30 min old <= 1h)

        val snap = assertNotNull(buildSnapshotFromData(listOf(loc), mapOf(1L to cacheFor(forecast, fetchedAt)), now))
        val mapped = snap.locations.single()
        assertEquals(fetchedAt, snap.fetchedAtMillis)
        assertEquals(fetchedAt, mapped.fetchedAtMillis)
        val cur = assertNotNull(mapped.current)
        assertEquals("2026-07-15T08:15", cur.timeIso)
        assertEquals(14.5, cur.temperatureC)
        assertEquals("2026-07-15T08:00", mapped.hourly.first().timeIso)
    }

    @Test
    fun emptyLocationsPublishesEmptySnapshotInsteadOfNull() {
        val now = epochMs("2026-07-15T18:00:00Z")
        val snap = assertNotNull(buildSnapshotFromData(emptyList(), emptyMap(), now))
        assertEquals(now, snap.generatedAtMillis)
        assertTrue(snap.locations.isEmpty())
    }

    @Test
    fun preservesOrderOnReorderAndRemovesDeletedLocations() {
        val fetchedAt = epochMs("2026-07-15T15:00:00Z")
        val now = epochMs("2026-07-15T15:10:00Z")
        val forecast = sampleForecast()
        val cache = cacheFor(forecast, fetchedAt)

        val berlin = SavedLocation(id = 10L, name = "Berlin", country = "DE", latitude = 52.5, longitude = 13.4, displayOrder = 1)
        val paris = SavedLocation(id = 20L, name = "Paris", country = "FR", latitude = 48.8, longitude = 2.3, displayOrder = 0)
        val snap =
            assertNotNull(
                buildSnapshotFromData(
                    locations = listOf(berlin, paris),
                    cachesByLocationId = mapOf(10L to cache, 20L to cache),
                    nowEpochMs = now,
                ),
            )
        assertEquals(listOf(20L, 10L), snap.locations.map { it.locationId })

        val afterDelete =
            assertNotNull(
                buildSnapshotFromData(
                    locations = listOf(berlin),
                    cachesByLocationId = mapOf(10L to cache),
                    nowEpochMs = now + 5_000L,
                ),
            )
        assertEquals(listOf(10L), afterDelete.locations.map { it.locationId })
    }

    @Test
    fun expiredForecastHorizonReturnsEmptyHourlyAndDailyInsteadOfPastWeek() {
        val loc = SavedLocation(id = 1L, name = "San Francisco", country = "US", latitude = 37.77, longitude = -122.42)
        val forecast = sampleForecast()
        val fetchedAt = epochMs("2026-07-15T15:00:00Z")
        // 3 weeks later: past every hourly and daily entry in the cached forecast
        val now = epochMs("2026-08-05T15:00:00Z")

        val snap = assertNotNull(buildSnapshotFromData(listOf(loc), mapOf(1L to cacheFor(forecast, fetchedAt)), now))
        val mapped = snap.locations.single()
        assertTrue(mapped.hourly.isEmpty())
        assertTrue(mapped.daily.isEmpty())
    }

    @Test
    fun syncsAirQualityPollenUvSunriseSunsetAndPrecipitationTotals() {
        val loc = SavedLocation(id = 1L, name = "San Francisco", country = "US", latitude = 37.77, longitude = -122.42, isCurrent = true)
        val base = sampleForecast(curTime = "2026-07-15T14:00", curTemp = 19.0)
        val enriched =
            base.copy(
                hourly = base.hourly!!.copy(uvIndex = base.hourly.time.indices.map { if (it == 14) 7.5 else 2.0 }),
                daily =
                    base.daily!!.copy(
                        sunrise = base.daily.time.map { "${it}T05:54" },
                        sunset = base.daily.time.map { "${it}T20:28" },
                        precipitationSum = base.daily.time.indices.map { 3.2 },
                        uvIndexMax = base.daily.time.indices.map { 8.0 },
                    ),
            )
        val airJson =
            weatherJson.encodeToString(
                com.vayunmathur.weather.network.AirQualityResponse(
                    current =
                        com.vayunmathur.weather.network.AirQualityCurrent(
                            time = "2026-07-15T14:00",
                            usAqi = 42,
                            grassPollen = 14.0,
                            alderPollen = 2.0,
                            birchPollen = 18.0,
                            ragweedPollen = 6.0,
                        ),
                ),
            )
        val fetchedAt = epochMs("2026-07-15T21:00:00Z")
        val now = epochMs("2026-07-15T21:15:00Z")
        val cache =
            WeatherCache(
                latRounded = enriched.latitude,
                lonRounded = enriched.longitude,
                forecastJson = weatherJson.encodeToString(enriched),
                airQualityJson = airJson,
                fetchedAtEpochMs = fetchedAt,
            )

        val snap = assertNotNull(buildSnapshotFromData(listOf(loc), mapOf(1L to cache), now))
        val cur = assertNotNull(snap.locations.single().current)
        assertEquals(7.5, cur.uvIndex)
        assertEquals(42, cur.usAqi)
        assertEquals(14.0, cur.grassPollen)
        assertEquals(18.0, cur.treePollen)
        assertEquals(6.0, cur.weedPollen)
        assertEquals(3.2, cur.precipitationMm)
        val today = snap.locations.single().daily.first()
        assertEquals("2026-07-15T05:54", today.sunriseIso)
        assertEquals("2026-07-15T20:28", today.sunsetIso)
        assertEquals(3.2, today.precipitationSumMm)
        assertEquals(8.0, today.uvIndexMax)
    }
}
