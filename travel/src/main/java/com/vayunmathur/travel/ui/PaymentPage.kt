package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.R
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.platform.BookingState
import com.vayunmathur.travel.platform.CardPaymentResult
import com.vayunmathur.travel.platform.CheckoutState
import com.vayunmathur.travel.platform.PaymentActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.acceptNewPrice
import com.vayunmathur.travel.platform.confirmPaidTrip
import com.vayunmathur.travel.platform.rememberCardPayment
import com.vayunmathur.travel.platform.resetCheckout
import com.vayunmathur.travel.platform.startCheckout

/** Binds [TravelViewModel], the card sheet and the back stack to [PaymentScreen]. */
@Composable
fun PaymentPage(
    backStack: NavBackStack<Route>,
    viewModel: TravelViewModel,
    route: Route.Payment,
) {
    val review by viewModel.review.collectAsStateWithLifecycle()
    val checkout by viewModel.checkout.collectAsStateWithLifecycle()
    val booking by viewModel.booking.collectAsStateWithLifecycle()
    val messenger = rememberMessenger()
    val paymentUnavailable = stringResource(R.string.payment_unavailable)
    var paying by remember { mutableStateOf(false) }
    val cardPayment = rememberCardPayment { result ->
        paying = false
        val tripId = viewModel.currentTrip?.tripId.orEmpty()
        when (result) {
            CardPaymentResult.Completed -> if (tripId.isNotBlank()) {
                viewModel.confirmPaidTrip(tripId)
                backStack.reset(Route.FlightsHome, Route.Confirmation(tripId))
            }
            CardPaymentResult.Canceled -> Unit
            is CardPaymentResult.Failed -> messenger.show(result.message)
        }
    }

    LaunchedEffect(Unit) {
        if (checkout is CheckoutState.Idle) viewModel.startCheckout()
    }

    LaunchedEffect(booking) {
        if (booking is BookingState.MissingDetails) {
            viewModel.resetCheckout()
            val target = Route.Passengers(route.offerId)
            if (!backStack.popTo(target)) {
                backStack.add(target)
            }
        }
    }

    val actions = remember(viewModel, backStack, checkout, messenger, paymentUnavailable) {
        object : PaymentActions {
            override fun pay() {
                val ready = (checkout as? CheckoutState.Ready)?.checkout ?: return
                paying = cardPayment.present(ready.clientSecret, ready.publishableKey)
                if (!paying) messenger.show(paymentUnavailable)
            }

            override fun acceptNewPrice() = viewModel.acceptNewPrice()
            override fun retryCheckout() = viewModel.startCheckout()
            override fun back() = backStack.pop()
        }
    }
    PaymentScreen(offer = review.offer, checkout = checkout, paying = paying, actions = actions)
}
