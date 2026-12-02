package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.platform.CancellationActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.confirmCancellation
import com.vayunmathur.travel.platform.quoteCancellation
import com.vayunmathur.travel.platform.resetCancellation

/** Binds [TravelViewModel] and the back stack to the stateless [CancellationScreen]. */
@Composable
fun CancellationPage(
    backStack: NavBackStack<Route>,
    viewModel: TravelViewModel,
    route: Route.Cancel,
) {
    val state by viewModel.cancellation.collectAsStateWithLifecycle()

    LaunchedEffect(route.orderId) { viewModel.quoteCancellation(route.orderId) }

    val actions = remember(viewModel, backStack, route.orderId) {
        object : CancellationActions {
            override fun confirm() = viewModel.confirmCancellation(route.orderId)
            override fun done() {
                viewModel.resetCancellation()
                backStack.reset(Route.FlightsHome, Route.Trips)
            }

            override fun back() = backStack.pop()
        }
    }
    CancellationScreen(state = state, actions = actions)
}
