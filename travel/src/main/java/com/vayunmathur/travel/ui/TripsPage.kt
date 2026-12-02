package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.TripsActions
import com.vayunmathur.travel.platform.refreshStoredTrip

/** Binds [TravelViewModel] and the back stack to the stateless [TripsScreen]. */
@Composable
fun TripsPage(backStack: NavBackStack<Route>, viewModel: TravelViewModel) {
    val trips by viewModel.bookedTrips.collectAsStateWithLifecycle()
    val hasLoaded by viewModel.hasLoadedTrips.collectAsStateWithLifecycle()
    val actions = remember(viewModel, backStack) {
        object : TripsActions {
            override fun openTrip(trip: BookedTrip) {
                backStack.add(destinationForTrip(trip))
            }

            override fun refreshTrip(trip: BookedTrip) {
                viewModel.refreshStoredTrip(trip.orderId)
            }

            override fun back() = backStack.pop()
        }
    }
    TripsScreen(trips = trips, hasLoaded = hasLoaded, actions = actions)
}

/** Where tapping a local trip goes, depending on flight vs stay. */
private fun destinationForTrip(trip: BookedTrip): Route =
    if (trip.type == "stay") Route.StayConfirmation(trip.orderId) else Route.Confirmation(trip.orderId)
