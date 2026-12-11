package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.platform.CardPaymentResult
import com.vayunmathur.travel.platform.CheckoutState
import com.vayunmathur.travel.platform.StayConfirmationActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.confirmPaidTrip
import com.vayunmathur.travel.platform.pollTrip
import com.vayunmathur.travel.platform.recheckoutForStoredTrip
import com.vayunmathur.travel.platform.refreshStoredTrip
import com.vayunmathur.travel.platform.rememberCardPayment

/** Binds [TravelViewModel] and the back stack to the stateless [StayConfirmationScreen]. */
@Composable
fun StayConfirmationPage(
    backStack: NavBackStack<Route>,
    viewModel: TravelViewModel,
    route: Route.StayConfirmation,
) {
    val trips by viewModel.bookedTrips.collectAsStateWithLifecycle()
    val trip = trips.find { it.orderId == route.bookingId }
    val poll by viewModel.tripPoll.collectAsStateWithLifecycle()
    val checkout by viewModel.checkout.collectAsStateWithLifecycle()
    val tripId = trip?.tripId?.ifBlank { route.bookingId } ?: route.bookingId
    val messenger = rememberMessenger()
    var paying by remember { mutableStateOf(false) }
    var presentWhenReady by rememberSaveable { mutableStateOf(false) }
    val cardPayment = rememberCardPayment { result ->
        paying = false
        when (result) {
            CardPaymentResult.Completed -> viewModel.confirmPaidTrip(tripId)
            CardPaymentResult.Canceled -> Unit
            is CardPaymentResult.Failed -> messenger.show(result.message)
        }
    }

    LaunchedEffect(route.bookingId) {
        viewModel.pollTrip(tripId)
    }

    LaunchedEffect(checkout, presentWhenReady) {
        val ready = (checkout as? CheckoutState.Ready)?.checkout ?: return@LaunchedEffect
        if (!presentWhenReady) return@LaunchedEffect
        presentWhenReady = false
        paying = cardPayment.present(ready.clientSecret, ready.publishableKey)
    }

    val actions = remember(viewModel, backStack, trip) {
        object : StayConfirmationActions {
            override fun completePayment() {
                val current = trip ?: return
                val fresh = viewModel.stayCheckout?.takeIf { it.quoteId == tripId }
                if (fresh != null) {
                    paying = cardPayment.present(fresh.clientSecret, fresh.publishableKey)
                } else {
                    presentWhenReady = true
                    viewModel.recheckoutForStoredTrip(current.orderId)
                }
            }

            override fun refreshStatus() {
                val current = trip ?: return
                viewModel.refreshStoredTrip(current.orderId)
                viewModel.pollTrip(current.tripId.ifBlank { current.orderId })
            }

            override fun done() {
                backStack.reset(Route.StaysHome)
            }
        }
    }
    StayConfirmationScreen(trip = trip, poll = poll, checkout = checkout, paying = paying, actions = actions)
}
