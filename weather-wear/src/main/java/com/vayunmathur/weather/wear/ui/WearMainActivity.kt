package com.vayunmathur.weather.wear.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.weather.wear.data.WearWeatherStore
import com.vayunmathur.weather.wear.sync.WearLinkBridge

class WearMainActivity : WearShellActivity<WearRoute, WearWeatherStore>(WearRoute.Locations) {

    override fun createStore() = WearWeatherStore.get(this).also {
        WearLinkBridge.get(this)
        it.publishWatchState()
    }

    @Composable
    override fun Screen(route: WearRoute, navigate: (WearRoute) -> Unit) {
        when (val current = route) {
            WearRoute.Locations -> WearLocationsScreen(store) {
                navigate(WearRoute.Location(it))
            }
            is WearRoute.Location -> WearLocationScreen(store, current.locationId) {
                navigate(WearRoute.Locations)
            }
        }
    }
}
