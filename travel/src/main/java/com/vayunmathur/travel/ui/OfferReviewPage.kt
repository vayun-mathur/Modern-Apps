package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.network.OfferDto
import com.vayunmathur.travel.platform.OfferReviewActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.airlineName
import com.vayunmathur.travel.platform.initPassengers
import com.vayunmathur.travel.platform.loadAircraft
import com.vayunmathur.travel.platform.loadCities
import com.vayunmathur.travel.platform.refreshOffer

/** Binds [TravelViewModel] and the back stack to the stateless [OfferReviewScreen]. */
@Composable
fun OfferReviewPage(
    backStack: NavBackStack<Route>,
    viewModel: TravelViewModel,
    route: Route.OfferReview,
) {
    val review by viewModel.review.collectAsStateWithLifecycle()

    // Always re-verify: the review screen shows the guaranteed price, not the search price.
    LaunchedEffect(route.offerId) {
        viewModel.refreshOffer(route.offerId)
    }
    LaunchedEffect(Unit) {
        viewModel.loadAircraft()
        viewModel.loadCities()
    }

    val actions = remember(viewModel, backStack) {
        object : OfferReviewActions {
            override fun continueToPassengers(offer: OfferDto) {
                viewModel.initPassengers(offer)
                backStack.add(Route.Passengers(offer.offerId))
            }

            override fun refreshOffer(offerId: String) = viewModel.refreshOffer(offerId)
            override fun back() = backStack.pop()
        }
    }
    OfferReviewScreen(
        offerId = route.offerId,
        state = review,
        airlineName = { viewModel.airlineName(it) },
        actions = actions,
    )
}
