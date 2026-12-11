package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.R
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.network.StayGuestInputDto
import com.vayunmathur.travel.platform.CardPaymentResult
import com.vayunmathur.travel.platform.StayBookingState
import com.vayunmathur.travel.platform.StayGuestsActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.bookStay
import com.vayunmathur.travel.platform.confirmPaidTrip
import com.vayunmathur.travel.platform.rememberCardPayment
import com.vayunmathur.travel.platform.resetStayBooking
import com.vayunmathur.travel.platform.selectStayRate
import com.vayunmathur.travel.platform.stayTotal

/** Binds [TravelViewModel], the card sheet and the back stack to [StayGuestsScreen]. */
@Composable
fun StayGuestsPage(
    backStack: NavBackStack<Route>,
    viewModel: TravelViewModel,
    route: Route.StayGuests,
) {
    LaunchedEffect(route.rateId) { viewModel.selectStayRate(route.rateId) }
    val booking by viewModel.stayBooking.collectAsStateWithLifecycle()
    val quote by viewModel.stayQuoteState.collectAsStateWithLifecycle()
    val messenger = rememberMessenger()
    val paymentUnavailable = stringResource(R.string.payment_unavailable)
    var paying by remember { mutableStateOf(false) }
    var paidTripId by rememberSaveable { mutableStateOf<String?>(null) }
    val cardPayment = rememberCardPayment { result ->
        paying = false
        val tripId = paidTripId ?: return@rememberCardPayment
        when (result) {
            CardPaymentResult.Completed -> {
                viewModel.confirmPaidTrip(tripId)
                backStack.reset(Route.StaysHome, Route.StayConfirmation(tripId))
            }
            CardPaymentResult.Canceled -> Unit
            is CardPaymentResult.Failed -> messenger.show(result.message)
        }
    }

    LaunchedEffect(booking) {
        val b = booking
        if (b is StayBookingState.Success) {
            viewModel.resetStayBooking()
            paidTripId = b.result.id
            paying = cardPayment.present(b.result.clientSecret, b.result.publishableKey)
            if (!paying) messenger.show(paymentUnavailable)
        }
    }

    val (amount, currency) =
        quote?.let { it.totalAmount to it.totalCurrency } ?: viewModel.stayTotal()

    val actions = remember(viewModel, backStack) {
        object : StayGuestsActions {
            override fun bookStay(guest: StayGuestInputDto, email: String, phone: String) =
                viewModel.bookStay(guest, email, phone)

            override fun back() = backStack.pop()
        }
    }
    StayGuestsScreen(
        booking = booking,
        amount = amount,
        currency = currency,
        paying = paying,
        backStack = backStack,
        actions = actions,
    )
}
