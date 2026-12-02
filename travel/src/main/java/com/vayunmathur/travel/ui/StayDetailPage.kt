package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.platform.StayDetailActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.loadStayRates

/** Binds [TravelViewModel] and the back stack to the stateless [StayDetailScreen]. */
@Composable
fun StayDetailPage(
    backStack: NavBackStack<Route>,
    viewModel: TravelViewModel,
    route: Route.StayDetail,
) {
    val state by viewModel.stayRates.collectAsStateWithLifecycle()
    LaunchedEffect(route.searchResultId) { viewModel.loadStayRates(route.searchResultId, route.name) }

    val actions = remember(backStack) {
        object : StayDetailActions {
            override fun openRate(rateId: String) {
                backStack.add(Route.StayGuests(rateId))
            }

            override fun back() = backStack.pop()
        }
    }
    StayDetailScreen(
        searchResultId = route.searchResultId,
        name = route.name,
        state = state,
        actions = actions,
    )
}
