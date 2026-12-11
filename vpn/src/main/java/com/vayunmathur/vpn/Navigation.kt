package com.vayunmathur.vpn

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.vpn.intents.VpnIntentContract
import com.vayunmathur.vpn.platform.VpnViewModel
import com.vayunmathur.vpn.ui.VpnTabs

@Composable
fun Navigation(vm: VpnViewModel) {
    // Land on the Settings tab when opened from the system App Info page: the
    // deep-linked tab is the stack's start route, not an initial pager page.
    val activity = LocalActivity.current
    val launchIntent = activity?.let { VpnIntentContract.parseLaunchIntent(it, it.intent) }
    val startRoute: Route =
        if (launchIntent is VpnIntentContract.LaunchIntent.OpenSettings) {
            Route.Settings
        } else {
            Route.Tunnels
        }
    val hasLoaded by vm.hasLoaded.collectAsStateWithLifecycle()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded || startRoute == Route.Settings,
            target = { startRoute },
        )
    VpnTabs(backStack, vm)
}
