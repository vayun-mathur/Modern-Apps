package com.vayunmathur.home.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.home.Route
import com.vayunmathur.home.platform.HubController
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack

/** TV-role navigation host: hub status, then one device's controls. */
@Composable
fun TvNavigation() {
    val controller = HubController.get(LocalContext.current)
    val status by controller.status.collectAsState()
    val state by controller.state.collectAsState()
    val backStack = rememberNavBackStack<Route>(Route.TvHome)
    MainNavigation(backStack) {
        entry<Route.TvHome> {
            TvHubScreen(
                status = status,
                state = state,
                onOpenDevice = { nodeId -> backStack.add(Route.TvDevice(nodeId)) },
                onOpenMatter = { nodeId -> backStack.add(Route.TvCommission(nodeId)) },
            )
        }
        entry<Route.TvCommission> { route ->
            TvCommissionScreen(
                state = state,
                nodeId = route.nodeId,
                matterDetail = status.matterDetail,
                onNavigateBack = { backStack.pop() },
                onCommission = { nodeId -> controller.commissionNode(nodeId) },
            )
        }
        entry<Route.TvDevice> { route ->
            TvDeviceScreen(
                state = state,
                nodeId = route.nodeId,
                onNavigateBack = { backStack.pop() },
                onCommand = controller::applyLocalCommand,
            )
        }
    }
}
