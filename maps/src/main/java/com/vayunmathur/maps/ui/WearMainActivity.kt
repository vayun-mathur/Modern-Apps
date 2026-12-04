package com.vayunmathur.maps.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.maps.data.WearMapsStore
import com.vayunmathur.maps.sync.WearLinkBridge

/**
 * Watch maps entry: the rendered map home, route detail and saved glance,
 * all from the locally stored snapshot so they work standalone (phone
 * absent, cold start) with stale/offline honesty.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearMapsStore>(WearRoute.Map) {

    // No Bluetooth prompt for the conduit channel here: the Watch app
    // owns the conduit link and its permission. With the Watch app
    // absent the bridge stays NotInstalled/Unavailable and the local
    // store keeps working.
    override fun createStore() = WearMapsStore.get(this).also {
        WearLinkBridge.get(this)
        WearLinkBridge.publishWatchState(this)
    }

    @Composable
    override fun Screen(route: WearRoute, navigate: (WearRoute) -> Unit) {
        when (route) {
            WearRoute.Map -> WearMapScreen(
                store = store,
                onOpenRoute = { navigate(WearRoute.RouteDetail) },
                onOpenSaved = { navigate(WearRoute.Saved) },
            )
            WearRoute.RouteDetail -> WearRouteDetailScreen(
                store = store,
                onBack = { navigate(WearRoute.Map) },
            )
            WearRoute.Saved -> WearSavedScreen(
                store = store,
                onBack = { navigate(WearRoute.Map) },
            )
        }
    }
}
