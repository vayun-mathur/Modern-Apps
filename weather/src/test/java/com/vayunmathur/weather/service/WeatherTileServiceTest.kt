package com.vayunmathur.weather.service

import com.vayunmathur.library.wearlink.weather.WearWeatherCurrent
import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import com.vayunmathur.library.weartiles.TileLayout
import com.vayunmathur.weather.domain.WearTemperatureUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class WeatherTileServiceTest {
    @Test
    fun launchActivityTargetsExportedMainActivity() {
        assertEquals("com.vayunmathur.weather.MainActivity", WeatherTileService.LAUNCH_ACTIVITY_NAME)
    }

    @Test
    fun primaryLocationRendersTemperatureAndHumanReadableCondition() {
        val snapshot = WearWeatherSnapshot(
            generatedAtMillis = 1_700_000_000_000L,
            locations = listOf(
                WearWeatherLocation(
                    name = "Home",
                    isPrimary = true,
                    current = WearWeatherCurrent(temperatureC = 21.4, weatherCode = 2, isDay = true),
                ),
            ),
        )
        val celsiusTile = weatherTileSnapshotFor(snapshot, WearTemperatureUnit.Celsius)
        assertEquals("21°", celsiusTile.primary)
        assertEquals("Partly cloudy · Home", celsiusTile.secondary)
        assertFalse(celsiusTile.secondary.contains("PartlyCloudy"), celsiusTile.secondary)
        assertNotEquals(0, celsiusTile.iconResId)

        val fahrenheitTile = weatherTileSnapshotFor(snapshot, WearTemperatureUnit.Fahrenheit)
        assertEquals("71°", fahrenheitTile.primary)
        assertEquals("Partly cloudy · Home", fahrenheitTile.secondary)

        val proto = TileLayout.build(
            fahrenheitTile,
            "com.vayunmathur.weather",
            WeatherTileService.LAUNCH_ACTIVITY_NAME,
        ).toString()
        assertTrue(proto.contains("71°"), proto)
    }

    @Test
    fun emptySnapshotFallsBackToDash() {
        assertEquals("—", weatherTileSnapshotFor(WearWeatherSnapshot()).primary)
    }
}
