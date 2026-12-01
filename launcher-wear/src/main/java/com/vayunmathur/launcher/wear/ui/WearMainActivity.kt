package com.vayunmathur.launcher.wear.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.launcher.wear.data.WearLauncherStore
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Watch launcher entry. This is a launcher-style app drawer, not the system
 * home: stock Wear OS reserves home for the system launcher (see manifest).
 * It renders from installed apps + the last synced favorites, fully offline.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearLauncherStore>(WearRoute.Home) {

    override fun createStore() = WearLauncherStore.get(this).also {
        com.vayunmathur.launcher.wear.sync.WearLinkBridge.get(this)
        it.publishWatchState()
    }

    @Composable
    override fun Screen(route: WearRoute, navigate: (WearRoute) -> Unit) {
        when (route) {
            WearRoute.Home -> WearLauncherScreen(
                store = store,
                onOpenAllApps = { navigate(WearRoute.AllApps) },
                onOpenSettings = { navigate(WearRoute.Settings) },
            )
            WearRoute.AllApps -> WearAllAppsScreen(
                store = store,
                onBack = { navigate(WearRoute.Home) },
            )
            WearRoute.Settings -> WearSettingsScreen(
                onBack = { navigate(WearRoute.Home) },
            )
        }
    }
}
