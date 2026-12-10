package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.platform.CardPaymentResult
import com.vayunmathur.travel.platform.CheckoutState
import com.vayunmathur.travel.platform.ConfirmationActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.confirmPaidTrip
import com.vayunmathur.travel.platform.pollTrip
import com.vayunmathur.travel.platform.recheckoutForStoredTrip
import com.vayunmathur.travel.platform.rememberCardPayment

/** Binds [TravelViewModel] and the back stack to the stateless [ConfirmationScreen]. */
@Composable
fun ConfirmationPage(
    backStack: NavBackStack<Route>,
    viewModel: TravelViewModel,
    route: Route.Confirmation,
) {
    val trips by viewModel.bookedTrips.collectAsStateWithLifecycle()
    val trip = trips.find { it.orderId == route.orderId }
    val poll by viewModel.tripPoll.collectAsStateWithLifecycle()
    val checkout by viewModel.checkout.collectAsStateWithLifecycle()
    val tripId = trip?.tripId?.ifBlank { route.orderId } ?: route.orderId
    val messenger = rememberMessenger()
    var paying by remember { mutableStateOf(false) }
    var presentWhenReady by remember { mutableStateOf(false) }
    val cardPayment = rememberCardPayment { result ->
        paying = false
        when (result) {
            CardPaymentResult.Completed -> viewModel.confirmPaidTrip(tripId)
            CardPaymentResult.Canceled -> Unit
            is CardPaymentResult.Failed -> messenger.show(result.message)
        }
    }

    LaunchedEffect(route.orderId) {
        viewModel.pollTrip(tripId)
    }

    // "Complete payment" fetched a fresh intent: present it once it arrives.
    LaunchedEffect(checkout, presentWhenReady) {
        val ready = (checkout as? CheckoutState.Ready)?.checkout ?: return@LaunchedEffect
        if (!presentWhenReady) return@LaunchedEffect
        presentWhenReady = false
        paying = cardPayment.present(ready.clientSecret, ready.publishableKey)
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val messenger = com.vayunmathur.library.ui.rememberMessenger()
    val walletOpened = androidx.compose.ui.res.stringResource(com.vayunmathur.travel.R.string.wallet_pass_opened)
    val walletShared = androidx.compose.ui.res.stringResource(com.vayunmathur.travel.R.string.wallet_pass_shared)
    val walletFailed = androidx.compose.ui.res.stringResource(com.vayunmathur.travel.R.string.wallet_pass_failed)
    val actions = remember(viewModel, backStack, trip, checkout, context) {
        object : ConfirmationActions {
            override fun addToWallet() {
                val current = trip ?: return
                when (com.vayunmathur.travel.platform.exportWalletPass(context, current)) {
                    com.vayunmathur.travel.platform.WalletPassResult.OPENED -> messenger.show(walletOpened)
                    com.vayunmathur.travel.platform.WalletPassResult.SHARED -> messenger.show(walletShared)
                    else -> messenger.show(walletFailed)
                }
            }

            override fun completePayment() {
                val current = trip ?: return
                val fresh = (checkout as? CheckoutState.Ready)?.checkout
                if (fresh != null && viewModel.currentTrip?.tripId == current.tripId.ifBlank { current.orderId }) {
                    paying = cardPayment.present(fresh.clientSecret, fresh.publishableKey)
                } else {
                    presentWhenReady = true
                    viewModel.recheckoutForStoredTrip(current.orderId)
                }
            }

            override fun refreshStatus() {
                val current = trip ?: return
                viewModel.pollTrip(current.tripId.ifBlank { current.orderId })
            }

            override fun done() {
                backStack.reset(Route.FlightsHome)
            }

            override fun viewItinerary() {
                val current = trip ?: return
                backStack.add(Route.OrderDetail(current.orderId))
            }

            override fun viewTrips() {
                backStack.reset(Route.FlightsHome, Route.Trips)
            }

            override fun backToSearch() {
                backStack.reset(Route.FlightsHome)
            }
        }
    }
    ConfirmationScreen(trip = trip, poll = poll, checkout = checkout, paying = paying, actions = actions)
}
