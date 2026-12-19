package com.vayunmathur.library.wearlink.weather

import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearWeatherProtocolTest {
    private fun location(
        id: Long,
        primary: Boolean = false,
        fetchedAtMillis: Long = 0L,
    ) = WearWeatherLocation(
        locationId = id,
        name = "City $id",
        country = "US",
        isPrimary = primary,
        timezone = "UTC",
        current =
            WearWeatherCurrent(
                timeIso = "2026-07-15T14:00",
                temperatureC = 22.0,
                apparentTemperatureC = 21.0,
                humidityPercent = 50,
                weatherCode = 1,
                isDay = true,
                windSpeedKmh = 10.0,
                windDirectionDegrees = 180,
                pressureHpa = 1013.0,
            ),
        hourly = listOf(WearWeatherHour("2026-07-15T15:00", 23.0, 1, 10, true)),
        daily = listOf(WearWeatherDay("2026-07-15", 1, 25.0, 15.0, 20)),
        fetchedAtMillis = fetchedAtMillis,
    )

    @Test
    fun `snapshot round-trips fetchedAtMillis and decodes legacy json without it`() {
        val snap =
            buildWearWeatherSnapshot(
                candidates = listOf(location(1L, primary = true, fetchedAtMillis = 1_784_120_000_000L)),
                generatedAtMillis = 1_784_124_000_000L,
            )
        assertEquals(1_784_124_000_000L, snap.generatedAtMillis)
        assertEquals(1_784_120_000_000L, snap.fetchedAtMillis)
        assertEquals(1_784_120_000_000L, snap.locations.single().fetchedAtMillis)

        val encoded = WearWeatherProtocol.json.encodeToString(snap)
        assertEquals(snap, WearWeatherProtocol.json.decodeFromString<WearWeatherSnapshot>(encoded))

        val legacyJson =
            """{"generatedAtMillis":1000,"locations":[{"locationId":42,"name":"City 42","country":"US","isPrimary":true}]}"""
        val decoded = WearWeatherProtocol.json.decodeFromString<WearWeatherSnapshot>(legacyJson)
        assertEquals(1000L, decoded.generatedAtMillis)
        assertEquals(0L, decoded.fetchedAtMillis)
        assertEquals(0L, decoded.locations.single().fetchedAtMillis)
    }

    @Test
    fun `buildWearWeatherSnapshot records earliest kept fetchedAtMillis and omits zero defaults`() {
        val snap =
            buildWearWeatherSnapshot(
                candidates =
                    listOf(
                        location(1L, primary = true, fetchedAtMillis = 2_000L),
                        location(2L, primary = false, fetchedAtMillis = 1_000L),
                    ),
                generatedAtMillis = 5_000L,
            )
        assertEquals(1_000L, snap.fetchedAtMillis)
        assertFalse(snap.truncated)

        val defaultSnap = WearWeatherSnapshot(generatedAtMillis = 5_000L, locations = emptyList())
        val defaultJson = WearWeatherProtocol.json.encodeToString(defaultSnap)
        assertFalse(defaultJson.contains("fetchedAtMillis"))
        assertTrue(defaultJson.contains("generatedAtMillis"))
    }

    @Test
    fun `additive weather detail fields round-trip and decode cleanly when absent`() {
        val rich =
            location(1L, primary = true, fetchedAtMillis = 2_000L).copy(
                current =
                    WearWeatherCurrent(
                        timeIso = "2026-07-15T14:00",
                        temperatureC = 22.0,
                        apparentTemperatureC = 21.0,
                        humidityPercent = 50,
                        weatherCode = 1,
                        isDay = true,
                        windSpeedKmh = 10.0,
                        windDirectionDegrees = 180,
                        pressureHpa = 1013.0,
                        uvIndex = 6.5,
                        usAqi = 34,
                        grassPollen = 12.0,
                        treePollen = 4.0,
                        weedPollen = 0.0,
                        precipitationMm = 2.4,
                    ),
                daily =
                    listOf(
                        WearWeatherDay(
                            dateIso = "2026-07-15",
                            weatherCode = 1,
                            temperatureMaxC = 25.0,
                            temperatureMinC = 15.0,
                            precipitationProbabilityMaxPercent = 20,
                            sunriseIso = "2026-07-15T05:54",
                            sunsetIso = "2026-07-15T20:28",
                            precipitationSumMm = 2.4,
                            uvIndexMax = 7.2,
                        ),
                    ),
            )
        val snap = buildWearWeatherSnapshot(listOf(rich), generatedAtMillis = 3_000L)
        val encoded = WearWeatherProtocol.json.encodeToString(snap)
        val decoded = WearWeatherProtocol.json.decodeFromString<WearWeatherSnapshot>(encoded)
        assertEquals(snap, decoded)
        assertEquals(6.5, decoded.locations.single().current?.uvIndex)
        assertEquals(34, decoded.locations.single().current?.usAqi)
        assertEquals("2026-07-15T05:54", decoded.locations.single().daily.single().sunriseIso)
        assertEquals("2026-07-15T20:28", decoded.locations.single().daily.single().sunsetIso)
    }
}
