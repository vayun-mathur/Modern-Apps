package com.vayunmathur.taxi.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.IconMap
import com.vayunmathur.library.ui.IconNavigationArrow
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.util.BottomBarItem
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.taxi.R
import com.vayunmathur.taxi.Route
import com.vayunmathur.taxi.data.BookingTrip
import com.vayunmathur.library.ui.R as UiR

@Composable
internal fun TaxiNavigationChrome(
    backStack: NavBackStack<Route>,
    currentPage: Route,
    selectedTab: Route,
) {
    val pages =
        listOf(
            BottomBarItem(stringResource(R.string.nav_ride), Route.Ride) { IconMap() },
            BottomBarItem(stringResource(R.string.nav_current_ride), Route.CurrentRide) { IconNavigationArrow() },
            BottomBarItem(stringResource(UiR.string.settings), Route.Accounts) { IconSettings() },
        )
    BottomNavBar(
        backStack = backStack,
        pages = pages,
        currentPage = selectedTab,
        onSelect = { target ->
            if (currentPage == Route.Loading && target == Route.Ride) return@BottomNavBar
            if (backStack.last() != target) backStack.reset(target)
        },
    )
}

@Composable
internal fun TaxiNavigationDeepLinks(
    backStack: NavBackStack<Route>,
    hasLoaded: Boolean,
    trackRideId: MutableState<String?>,
    bookingTrip: MutableState<BookingTrip?>,
) {
    LaunchedEffect(trackRideId.value) {
        val id = trackRideId.value ?: return@LaunchedEffect
        val target = Route.RideTracking(id)
        if (backStack.backStack.lastOrNull() != target) {
            backStack.add(target)
        }
        trackRideId.value = null
    }

    // A `taxi://book` trip pre-fills the ride screen: wait until Route.Loading
    // resolves to Route.Ride on cold start, or switch to Route.Ride if a new
    // intent arrives while another tab is open.
    LaunchedEffect(hasLoaded, bookingTrip.value) {
        if (!hasLoaded || bookingTrip.value == null) return@LaunchedEffect
        if (backStack.backStack.lastOrNull() != Route.Ride) backStack.add(Route.Ride)
    }
}
