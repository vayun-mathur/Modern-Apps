package com.vayunmathur.weather.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.weather.data.WearWeatherStore
import com.vayunmathur.weather.sync.WearLinkBridge

/** Watch entry activity opening directly on the primary location's weather home screen. */
class WearMainActivity : WearShellActivity<WearRoute, WearWeatherStore>(WearRoute.Location(null)) {
    override fun createStore(): WearWeatherStore =
        WearWeatherStore.get(this).also {
            WearLinkBridge.get(this)
            it.publishWatchState()
        }

    @Composable
    override fun Screen(
        route: WearRoute,
        navigate: (WearRoute) -> Unit,
    ) {
        when (val current = route) {
            is WearRoute.Location ->
                WearLocationScreen(
                    store = store,
                    locationId = current.locationId,
                    onOpenForecast = { id, tab -> navigate(WearRoute.Forecast(id, tab)) },
                    onOpenLocations = { navigate(WearRoute.Locations) },
                )
            is WearRoute.Forecast ->
                WearForecastScreen(
                    store = store,
                    locationId = current.locationId,
                    initialTab = current.initialTab,
                )
            WearRoute.Locations ->
                WearLocationsScreen(store) { id ->
                    navigate(WearRoute.Location(id))
                }
        }
    }
}
