package com.vayunmathur.weather.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.weather.data.WearWeatherStore
import com.vayunmathur.weather.sync.WearLinkBridge

/** Watch entry activity routing between the Wear locations list and location detail. */
class WearMainActivity : WearShellActivity<WearRoute, WearWeatherStore>(WearRoute.Locations) {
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
            WearRoute.Locations ->
                WearLocationsScreen(store) {
                    navigate(WearRoute.Location(it))
                }
            is WearRoute.Location -> WearLocationScreen(store, current.locationId)
        }
    }
}
