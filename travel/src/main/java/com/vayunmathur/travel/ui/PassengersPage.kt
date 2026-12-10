package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.data.Customer
import com.vayunmathur.travel.network.PassengerInputDto
import com.vayunmathur.travel.platform.BookingState
import com.vayunmathur.travel.platform.PassengersActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.createTrip
import com.vayunmathur.travel.platform.loadAirlines
import com.vayunmathur.travel.platform.prefillFromProfile
import com.vayunmathur.travel.platform.resetBooking
import com.vayunmathur.travel.platform.updatePassenger

/** Binds [TravelViewModel] and the back stack to the stateless [PassengersScreen]. */
@Composable
fun PassengersPage(
    backStack: NavBackStack<Route>,
    viewModel: TravelViewModel,
    route: Route.Passengers,
) {
    val passengers by viewModel.passengers.collectAsStateWithLifecycle()
    val review by viewModel.review.collectAsStateWithLifecycle()
    val booking by viewModel.booking.collectAsStateWithLifecycle()
    val airlines by viewModel.airlines.collectAsStateWithLifecycle()
    val profiles by viewModel.customers.collectAsStateWithLifecycle()
    val offer = review.offer
    val offerPassengers = offer?.passengers.orEmpty()
    val missingFields = (booking as? BookingState.MissingDetails)?.missingFields.orEmpty()
    val identityRequired = offer?.passengerIdentityDocumentsRequired == true

    LaunchedEffect(Unit) { viewModel.loadAirlines() }

    // Trip creation happens here (not on payment): watch for the trip and
    // move to ancillaries once it exists.
    val tripReady = (booking as? BookingState.TripReady)?.trip
    LaunchedEffect(tripReady) {
        if (tripReady != null) {
            viewModel.resetBooking()
            backStack.add(Route.Ancillaries(route.offerId))
        }
    }

    val missingMessage = (booking as? BookingState.MissingDetails)?.message

    val actions = remember(viewModel, backStack) {
        object : PassengersActions {
            override fun prefillProfile(customer: Customer) {
                viewModel.prefillFromProfile(customer.email, customer.givenName, customer.familyName, customer.phoneNumber)
            }

            override fun updatePassenger(index: Int, passenger: PassengerInputDto) =
                viewModel.updatePassenger(index, passenger)

            override fun createTrip() = viewModel.createTrip()
            override fun back() = backStack.pop()
        }
    }
    PassengersScreen(
        passengers = passengers,
        offerPassengers = offerPassengers,
        identityRequired = identityRequired,
        missingMessage = missingMessage,
        missingFields = missingFields,
        profiles = profiles,
        airlines = airlines,
        booking = booking,
        backStack = backStack,
        actions = actions,
    )
}
