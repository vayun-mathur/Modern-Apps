package com.vayunmathur.home.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.home.Route
import com.vayunmathur.home.platform.HomeViewModel
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack

/** Phone-role navigation host: hub picker, then hub and device routes. */
@Composable
fun PhoneNavigation(viewModel: HomeViewModel) {
    val state by viewModel.state.collectAsState()
    val backStack = rememberNavBackStack<Route>(Route.Hubs)
    MainNavigation(backStack) {
        entry<Route.Hubs> {
            HubPickerScreen(
                hubs = state.hubs,
                lastHub = state.lastHub,
                phase = state.phase,
                status = state.status,
                localNetworkBlocked = state.localNetworkBlocked,
                onPick = { hub ->
                    viewModel.connect(hub)
                    backStack.add(Route.Hub(hub.hubId))
                },
                onRetry = viewModel::rediscover,
            )
        }
        entry<Route.Hub> {
            HubScreen(
                snapshot = state.snapshot,
                status = state.status,
                busy = state.busy,
                onNavigateBack = { backStack.pop() },
                onOpenDevice = { nodeId -> backStack.add(Route.Device(nodeId)) },
                onDisconnect = {
                    viewModel.disconnect()
                    backStack.pop()
                },
            )
        }
        entry<Route.Device> { route ->
            DeviceScreen(
                snapshot = state.snapshot,
                nodeId = route.nodeId,
                status = state.status,
                onNavigateBack = { backStack.pop() },
                onCommand = viewModel::sendCommand,
                onOpenCommission = { nodeId -> backStack.add(Route.Commission(nodeId)) },
            )
        }
        entry<Route.Commission> { route ->
            CommissionScreen(
                snapshot = state.snapshot,
                nodeId = route.nodeId,
                status = state.status,
                busy = state.busy,
                onNavigateBack = { backStack.pop() },
                onCommission = viewModel::commissionDevice,
            )
        }
    }
}
