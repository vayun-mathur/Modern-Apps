package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.network.OfferDto
import com.vayunmathur.travel.platform.AncillariesActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.retrySeatMaps
import com.vayunmathur.travel.platform.saveAncillaries
import com.vayunmathur.travel.platform.setBaggageQuantity
import com.vayunmathur.travel.platform.setExtraQuantity

/** Binds [TravelViewModel] and the back stack to the stateless [AncillariesScreen]. */
@Composable
fun AncillariesPage(
    backStack: NavBackStack<Route>,
    viewModel: TravelViewModel,
    @Suppress("UNUSED_PARAMETER") route: Route.Ancillaries,
) {
    val state by viewModel.ancillaries.collectAsStateWithLifecycle()
    val review by viewModel.review.collectAsStateWithLifecycle()
    val selectedBaggage by viewModel.selectedBaggage.collectAsStateWithLifecycle()
    val selectedExtras by viewModel.selectedExtras.collectAsStateWithLifecycle()
    val selectedSeats by viewModel.selectedSeats.collectAsStateWithLifecycle()

    val actions = remember(viewModel, backStack) {
        object : AncillariesActions {
            override fun setBaggageQuantity(serviceId: String, quantity: Long) =
                viewModel.setBaggageQuantity(serviceId, quantity)

            override fun setExtraQuantity(serviceId: String, quantity: Long) =
                viewModel.setExtraQuantity(serviceId, quantity)

            override fun retrySeatMaps() = viewModel.retrySeatMaps()
            override fun openSeatMap(offerId: String, segmentId: String) {
                backStack.add(Route.SeatMap(offerId, segmentId))
            }

            override fun continueToPayment(offer: OfferDto) {
                viewModel.saveAncillaries { backStack.add(Route.Payment(offer.offerId)) }
            }

            override fun back() = backStack.pop()
        }
    }
    AncillariesScreen(
        state = state,
        offer = review.offer,
        selectedBaggage = selectedBaggage,
        selectedExtras = selectedExtras,
        selectedSeats = selectedSeats,
        actions = actions,
    )
}
