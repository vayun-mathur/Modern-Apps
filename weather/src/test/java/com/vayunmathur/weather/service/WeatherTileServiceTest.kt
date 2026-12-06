package com.vayunmathur.weather.service

import com.vayunmathur.library.weartiles.TileLayout
import com.vayunmathur.library.wearlink.weather.WearWeatherCurrent
import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WeatherTileServiceTest {
    @Test
    fun primaryLocationRendersTemperatureAndCondition() {
        val snapshot = WearWeatherSnapshot(
            generatedAtMillis = 1_700_000_000_000L,
            locations = listOf(
                WearWeatherLocation(
                    name = "Home", isPrimary = true,
                    current = WearWeatherCurrent(temperatureC = 21.4, weatherCode = 0),
                ),
            ),
        )
        val tile = weatherTileSnapshotFor(snapshot)
        assertEquals("21°", tile.primary)
        assertTrue(tile.secondary.contains("Home"), tile.secondary)
        val proto = TileLayout.build(tile, "com.vayunmathur.weather", "X").toString()
        assertTrue(proto.contains("21°"), proto)
    }

    @Test
    fun emptySnapshotFallsBackToDash() {
        assertEquals("—", weatherTileSnapshotFor(WearWeatherSnapshot()).primary)
    }
}
