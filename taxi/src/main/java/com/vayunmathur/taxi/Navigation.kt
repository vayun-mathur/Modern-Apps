package com.vayunmathur.taxi

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.map.CameraPosition
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.map.rememberCameraState
import com.vayunmathur.library.ui.IconMap
import com.vayunmathur.library.ui.IconNavigationArrow
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.BottomBarItem
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.taxi.data.BookingTrip
import com.vayunmathur.taxi.platform.TaxiViewModel
import com.vayunmathur.taxi.ui.AccountsScreen
import com.vayunmathur.taxi.ui.CurrentRideScreen
import com.vayunmathur.taxi.ui.LyftSignInScreen
import com.vayunmathur.taxi.ui.RideScreen
import com.vayunmathur.taxi.ui.RideTrackingScreen
import com.vayunmathur.taxi.ui.TaxiLoadingScreen
import com.vayunmathur.taxi.ui.dialogEntries

/**
 * Taxi's nav host: starts on [Route.Loading] via [rememberLoadingNavBackStack]
 * until [TaxiViewModel.hasLoaded] flips true, then resolves to [Route.Ride]
 * while keeping the live map and persistent bottom navigation bar visible and
 * preserving notification tracking and `taxi://book` deep links.
 */
@Composable
fun Navigation(
    trackRideId: MutableState<String?>,
    bookingTrip: MutableState<BookingTrip?>,
    viewModel: TaxiViewModel = viewModel(),
) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val lyftSignedIn by viewModel.lyftSignedIn.collectAsStateWithLifecycle()
    val rideCamera = rememberCameraState(CameraPosition(GeoPoint(-122.4194, 37.7749), 12.0))
    val initialExtra = remember {
        trackRideId.value?.let { listOf<Route>(Route.RideTracking(it)) }.orEmpty()
    }
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Ride },
        extra = initialExtra,
    )
    val currentPage = backStack.backStack.last()
    val selectedTab = if (currentPage == Route.Loading) Route.Ride else currentPage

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

    val pages = listOf(
        BottomBarItem(stringResource(R.string.nav_ride), Route.Ride) { IconMap() },
        BottomBarItem(stringResource(R.string.nav_current_ride), Route.CurrentRide) { IconNavigationArrow() },
        BottomBarItem(stringResource(UiR.string.settings), Route.Accounts) { IconSettings() },
    )

    MainNavigation(
        backStack = backStack,
        bottomBar = {
            BottomNavBar(
                backStack = backStack,
                pages = pages,
                currentPage = selectedTab,
                onSelect = { target ->
                    if (currentPage == Route.Loading && target == Route.Ride) return@BottomNavBar
                    if (backStack.last() != target) backStack.reset(target)
                },
            )
        },
    ) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            TaxiLoadingScreen(camera = rideCamera)
        }
        entry<Route.Ride>(metadata = SiblingPage()) {
            RideScreen(bookingTrip = bookingTrip, camera = rideCamera)
        }
        entry<Route.CurrentRide>(metadata = SiblingPage()) {
            CurrentRideScreen(onCancelRideRequest = { backStack.add(Route.CancelRideDialog(it)) })
        }
        entry<Route.Accounts>(metadata = SiblingPage()) {
            AccountsScreen(
                onConnectLyft = { backStack.add(Route.LyftSignIn) },
                onSignOutRequest = { backStack.add(Route.SignOutDialog) },
                onAddCardRequest = { backStack.add(Route.AddCardDialog) },
                initialLyftSignedIn = lyftSignedIn,
                onLyftSignedInChange = viewModel::setLyftSignedIn,
            )
        }
        entry<Route.LyftSignIn> {
            LyftSignInScreen(
                onBack = {
                    viewModel.refreshAuth()
                    backStack.pop()
                },
            )
        }
        entry<Route.RideTracking> { route ->
            RideTrackingScreen(
                rideId = route.rideId,
                onCancelRideRequest = { backStack.add(Route.CancelRideDialog(it)) },
            )
        }
        dialogEntries(backStack)
    }
}
