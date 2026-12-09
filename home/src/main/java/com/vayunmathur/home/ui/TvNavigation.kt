package com.vayunmathur.home.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.home.Route
import com.vayunmathur.home.platform.HomeViewModel
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack

/** TV client navigation host: D-pad hub picker, connected hub grid, and device controls. */
@Composable
fun TvNavigation(viewModel: HomeViewModel) {
    val state by viewModel.state.collectAsState()
    val backStack = rememberNavBackStack<Route>(Route.TvHubs)
    MainNavigation(backStack) {
        entry<Route.TvHubs> {
            TvHubPickerScreen(
                hubs = state.hubs,
                lastHub = state.lastHub,
                status = state.status,
                localNetworkBlocked = state.localNetworkBlocked,
                onPick = { hub ->
                    viewModel.connect(hub)
                    backStack.add(Route.TvHub(hub.hubId))
                },
                onRetry = viewModel::rediscover,
            )
        }
        entry<Route.TvHub> {
            TvHubScreen(
                snapshot = state.snapshot,
                status = state.status,
                onOpenDevice = { nodeId -> backStack.add(Route.TvDevice(nodeId)) },
                onDisconnect = {
                    viewModel.disconnect()
                    backStack.pop()
                },
            )
        }
        entry<Route.TvDevice> { route ->
            TvDeviceScreen(
                snapshot = state.snapshot,
                nodeId = route.nodeId,
                onNavigateBack = { backStack.pop() },
                onCommand = viewModel::sendCommand,
            )
        }
    }
}
