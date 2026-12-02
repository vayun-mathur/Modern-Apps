package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.RecentSearch
import com.vayunmathur.travel.platform.FlightQuery
import com.vayunmathur.travel.platform.HomeActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.autocomplete
import com.vayunmathur.travel.platform.clearRecents
import com.vayunmathur.travel.platform.staySuggestions

/** Binds [TravelViewModel], the saved form states and the back stack to [HomeScreen]. */
@Composable
fun HomePage(backStack: NavBackStack<Route>, viewModel: TravelViewModel, homeRoute: Route) {
    val recents by viewModel.recentSearches.collectAsStateWithLifecycle()
    val trips by viewModel.bookedTrips.collectAsStateWithLifecycle()
    val isStays = homeRoute is Route.StaysHome
    // Hoisted (and saved) so both forms are still filled in when the user
    // comes back from results or switches tabs.
    var flightForm by rememberSaveable(stateSaver = FlightFormSaver) { mutableStateOf(FlightFormState()) }
    var stayForm by rememberSaveable(stateSaver = StayFormSaver) { mutableStateOf(StayFormState()) }

    val actions = remember(viewModel, backStack) {
        object : HomeActions {
            override fun onFlightState(state: FlightFormState) {
                flightForm = state
            }

            override fun onStayState(state: StayFormState) {
                stayForm = state
            }

            override fun searchFlights(query: FlightQuery) {
                if (query.isRoundTrip) {
                    backStack.add(
                        Route.OutboundSelect(
                            slices = query.slices,
                            adults = query.adults,
                            children = query.children,
                            infants = query.infants,
                            cabin = query.cabin,
                            maxConnections = query.maxConnections,
                        )
                    )
                } else {
                    backStack.add(
                        Route.FlightResults(
                            slices = query.slices,
                            adults = query.adults,
                            children = query.children,
                            infants = query.infants,
                            cabin = query.cabin,
                            maxConnections = query.maxConnections,
                        )
                    )
                }
            }

            override fun searchStays(
                place: String,
                checkIn: String,
                checkOut: String,
                rooms: Int,
                adults: Int,
                latitude: Double?,
                longitude: Double?,
            ) {
                backStack.add(
                    Route.StayResults(
                        place = place,
                        checkIn = checkIn,
                        checkOut = checkOut,
                        rooms = rooms,
                        adults = adults,
                        latitude = latitude ?: Double.NaN,
                        longitude = longitude ?: Double.NaN,
                    )
                )
            }

            override fun openTrips() {
                backStack.add(Route.Trips)
            }

            override fun openSettings() {
                backStack.add(Route.Settings)
            }

            override fun clearRecents() = viewModel.clearRecents()
            override fun openRecent(recent: RecentSearch) {
                backStack.add(routeForRecent(recent))
            }

            override fun openTrip(trip: BookedTrip) {
                backStack.add(destinationForTrip(trip))
            }

            override fun seeAllTrips() {
                backStack.add(Route.Trips)
            }

            override fun selectFlights() {
                backStack.reset(Route.FlightsHome)
            }

            override fun selectStays() {
                backStack.reset(Route.StaysHome)
            }
        }
    }

    HomeScreen(
        isStays = isStays,
        flightForm = flightForm,
        stayForm = stayForm,
        recents = recents,
        trips = trips,
        backStack = backStack,
        autocomplete = { query -> viewModel.autocomplete(query) },
        staySuggestions = { query -> viewModel.staySuggestions(query) },
        actions = actions,
    )
}

/** Where tapping a trip summary goes, depending on flight vs stay. */
private fun destinationForTrip(trip: BookedTrip): Route =
    if (trip.type == "stay") Route.StayConfirmation(trip.orderId) else Route.Confirmation(trip.orderId)

/**
 * The results route that re-runs [recent] with the query it was recorded
 * from: every stored query field (passengers, connection cap, rooms,
 * coordinates) is carried back, so the re-run searches the same travellers,
 * rooms and route as the original search.
 */
internal fun routeForRecent(recent: RecentSearch): Route {
    if (recent.vertical == "STAYS") {
        return Route.StayResults(
            place = recent.origin.orEmpty(),
            checkIn = recent.depart.orEmpty(),
            checkOut = recent.returnDate.orEmpty(),
            rooms = recent.rooms,
            adults = recent.adults,
            latitude = recent.latitude ?: Double.NaN,
            longitude = recent.longitude ?: Double.NaN,
        )
    }
    val origin = recent.origin.orEmpty()
    val destination = recent.destination.orEmpty()
    val depart = recent.depart.orEmpty()
    val slices = if (!recent.returnDate.isNullOrBlank()) {
        "$origin:$destination:$depart,$destination:$origin:${recent.returnDate}"
    } else {
        "$origin:$destination:$depart"
    }
    return Route.FlightResults(
        slices = slices,
        adults = recent.adults,
        children = recent.children,
        infants = recent.infants,
        cabin = recent.cabin,
        maxConnections = recent.maxConnections,
    )
}
