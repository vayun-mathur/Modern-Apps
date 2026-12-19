package com.vayunmathur.vpn

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.vpn.platform.VpnViewModel
import com.vayunmathur.vpn.ui.VpnTabs

@Composable
fun Navigation(vm: VpnViewModel) {
    val hasLoaded by vm.hasLoaded.collectAsStateWithLifecycle()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Tunnels },
        )
    VpnTabs(backStack, vm)
}
