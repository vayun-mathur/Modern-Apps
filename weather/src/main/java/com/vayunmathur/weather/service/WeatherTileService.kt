package com.vayunmathur.weather.service

import android.content.Context
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import com.vayunmathur.library.weartiles.MaTileService
import com.vayunmathur.library.weartiles.TileSnapshot
import com.vayunmathur.weather.data.WearWeatherStore
import com.vayunmathur.weather.domain.WearTemperatureUnit
import com.vayunmathur.weather.domain.wearConditionLabel
import com.vayunmathur.weather.domain.wearTemp
import com.vayunmathur.weather.domain.weatherConditionForCode
import com.vayunmathur.weather.platform.systemWearTemperatureUnit
import com.vayunmathur.weather.sync.WearLinkBridge

/** Wear Tile for Weather: current conditions of the primary location, from the wear snapshot. */
class WeatherTileService : MaTileService() {
    override val launchActivityName: String = LAUNCH_ACTIVITY_NAME

    override fun onCreate() {
        super.onCreate()
        WearLinkBridge.get(this)
    }

    override fun loadSnapshot(context: Context): TileSnapshot {
        WearLinkBridge.get(context)
        val snapshot = WearWeatherStore.get(context).snapshot.value
        val location = snapshot.locations.firstOrNull { it.isPrimary } ?: snapshot.locations.firstOrNull()
        val current = location?.current ?: return TileSnapshot.empty("Weather")
        val condition = weatherConditionForCode(current.weatherCode)
        val conditionLabel =
            runCatching { context.getString(condition.label) }
                .getOrElse { wearConditionLabel(current.weatherCode) }
        return weatherTileSnapshot(
            locationName = location.name,
            temperatureC = current.temperatureC,
            conditionLabel = conditionLabel,
            iconResId = condition.iconRes(current.isDay),
            unit = systemWearTemperatureUnit(),
        )
    }

    override fun previewSnapshot(): TileSnapshot = weatherTileSnapshot("Home", PREVIEW_TEMP_C, "Clear", iconResId = 0)

    /** Constants for [WeatherTileService]. */
    companion object {
        const val LAUNCH_ACTIVITY_NAME: String = "com.vayunmathur.weather.MainActivity"
        private const val PREVIEW_TEMP_C = 21.0
    }
}

/** Pure mapping from the wear weather snapshot's primary current conditions to a tile. */
fun weatherTileSnapshot(
    locationName: String,
    temperatureC: Double,
    conditionLabel: String,
    iconResId: Int,
    unit: WearTemperatureUnit = WearTemperatureUnit.Celsius,
): TileSnapshot =
    TileSnapshot(
        appName = "Weather",
        primary = wearTemp(temperatureC, unit),
        secondary = listOf(conditionLabel, locationName).filter { it.isNotEmpty() }.joinToString(" · "),
        iconResId = iconResId,
    )

internal fun weatherTileSnapshotFor(
    snapshot: WearWeatherSnapshot,
    unit: WearTemperatureUnit = WearTemperatureUnit.Celsius,
): TileSnapshot {
    val location = snapshot.locations.firstOrNull { it.isPrimary } ?: snapshot.locations.firstOrNull()
    val current = location?.current ?: return TileSnapshot.empty("Weather")
    val condition = weatherConditionForCode(current.weatherCode)
    return weatherTileSnapshot(
        locationName = location.name,
        temperatureC = current.temperatureC,
        conditionLabel = wearConditionLabel(current.weatherCode),
        iconResId = condition.iconRes(current.isDay),
        unit = unit,
    )
}
