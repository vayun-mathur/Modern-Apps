package com.vayunmathur.home.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.home.Route
import com.vayunmathur.home.platform.HomeViewModel
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack

/** TV client navigation host: D-pad hub picker, connected hub grid, and device controls. */
@Composable
fun TvNavigation(viewModel: HomeViewModel) {
    val state by viewModel.state.collectAsState()
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.TvHubs },
        )
    val currentRoute = backStack.backStack.lastOrNull()
    LaunchedEffect(currentRoute) {
        if (currentRoute is Route.TvHubs) {
            viewModel.disconnectIfActive()
        }
    }
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            TvHomeLoadingScreen()
        }
        entry<Route.TvHubs> {
            TvHubPickerScreen(
                hubs = state.hubs,
                lastHub = state.lastHub,
                status = state.status,
                localNetworkBlocked = state.localNetworkBlocked,
                onPick = { hub ->
                    if (viewModel.connect(hub)) {
                        backStack.add(Route.TvHub(hub.hubId))
                    }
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
                status = state.status,
                onNavigateBack = { backStack.pop() },
                onCommand = viewModel::sendCommand,
            )
        }
    }
}
