package com.vayunmathur.weather.service

import android.content.Context
import com.vayunmathur.library.weartiles.MaTileService
import com.vayunmathur.library.weartiles.TileSnapshot
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import com.vayunmathur.weather.data.WearWeatherStore
import com.vayunmathur.weather.domain.weatherConditionForCode
import kotlin.math.roundToInt

/** Wear Tile for Weather: current conditions of the primary location, from the wear snapshot. */
class WeatherTileService : MaTileService() {
    override val launchActivityName: String = "com.vayunmathur.weather.ui.WearMainActivity"

    override fun loadSnapshot(context: Context): TileSnapshot {
        val snapshot = WearWeatherStore.get(context).snapshot.value
        val location = snapshot.locations.firstOrNull { it.isPrimary } ?: snapshot.locations.firstOrNull()
        val current = location?.current ?: return previewSnapshot().copy(primary = "—", secondary = "Open app to sync")
        val condition = weatherConditionForCode(current.weatherCode)
        return weatherTileSnapshot(
            locationName = location.name,
            temperatureC = current.temperatureC,
            conditionLabel = condition.name,
            iconResId = condition.iconRes(current.isDay),
        )
    }

    override fun previewSnapshot(): TileSnapshot = weatherTileSnapshot("Home", 21.0, "Clear", iconResId = 0)
}

/** Pure mapping from the wear weather snapshot's primary current conditions to a tile. */
fun weatherTileSnapshot(
    locationName: String,
    temperatureC: Double,
    conditionLabel: String,
    iconResId: Int,
): TileSnapshot = TileSnapshot(
    appName = "Weather",
    primary = "${temperatureC.roundToInt()}°",
    secondary = listOf(conditionLabel, locationName).filter { it.isNotEmpty() }.joinToString(" · "),
    iconResId = iconResId,
)

internal fun weatherTileSnapshotFor(snapshot: WearWeatherSnapshot): TileSnapshot {
    val location = snapshot.locations.firstOrNull { it.isPrimary } ?: snapshot.locations.firstOrNull()
    val current = location?.current ?: return TileSnapshot.empty("Weather")
    return weatherTileSnapshot(location.name, current.temperatureC, weatherConditionForCode(current.weatherCode).name, 0)
}
