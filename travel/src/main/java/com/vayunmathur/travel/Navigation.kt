package com.vayunmathur.travel

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.ui.AncillariesPage
import com.vayunmathur.travel.ui.CancellationPage
import com.vayunmathur.travel.ui.ChangePage
import com.vayunmathur.travel.ui.ConfirmationPage
import com.vayunmathur.travel.ui.FareSelectPage
import com.vayunmathur.travel.ui.FlightFormSaver
import com.vayunmathur.travel.ui.FlightFormState
import com.vayunmathur.travel.ui.FlightResultsPage
import com.vayunmathur.travel.ui.HomePage
import com.vayunmathur.travel.ui.OfferReviewPage
import com.vayunmathur.travel.ui.OrderDetailPage
import com.vayunmathur.travel.ui.OutboundSelectPage
import com.vayunmathur.travel.ui.PassengersPage
import com.vayunmathur.travel.ui.PaymentPage
import com.vayunmathur.travel.ui.SeatMapPage
import com.vayunmathur.travel.ui.SettingsPage
import com.vayunmathur.travel.ui.StayConfirmationPage
import com.vayunmathur.travel.ui.StayDetailPage
import com.vayunmathur.travel.ui.StayFormSaver
import com.vayunmathur.travel.ui.StayFormState
import com.vayunmathur.travel.ui.StayGuestsPage
import com.vayunmathur.travel.ui.StayResultsPage
import com.vayunmathur.travel.ui.TravelLoadingScreen
import com.vayunmathur.travel.ui.TripsPage
import com.vayunmathur.travel.ui.travelDialogEntries

@Composable
fun Navigation(viewModel: TravelViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    // Keep recent searches subscribed while on Route.Loading so its initial Room
    // snapshot flips hasLoaded and resolves to Route.FlightsHome without waiting
    // on secondary tables (bookedTrips, frequentFlyers, customers).
    viewModel.recentSearches.collectAsStateWithLifecycle()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.FlightsHome },
        )
    // Hoist both home search forms above MainNavigation so switching between
    // FlightsHome and StaysHome (which resets the sibling entry) preserves them.
    val flightFormState = rememberSaveable(stateSaver = FlightFormSaver) { mutableStateOf(FlightFormState()) }
    val stayFormState = rememberSaveable(stateSaver = StayFormSaver) { mutableStateOf(StayFormState()) }
    // Land on settings when opened from the system App Info page.
    backStack.OpenSettingsIfRequested(Route.Settings)
    Box(Modifier.fillMaxSize()) {
        MainNavigation(backStack) {
            entry<Route.Loading>(metadata = LoadingPage()) {
                TravelLoadingScreen(onOpenSettings = { backStack.add(Route.Settings) })
            }
            entry<Route.FlightsHome>(metadata = SiblingPage()) {
                HomePage(backStack, viewModel, it, flightFormState, stayFormState)
            }
            entry<Route.StaysHome>(metadata = SiblingPage()) {
                HomePage(backStack, viewModel, it, flightFormState, stayFormState)
            }
            entry<Route.FlightResults>(metadata = ListPage()) { FlightResultsPage(backStack, viewModel, it) }
            entry<Route.OutboundSelect> { OutboundSelectPage(backStack, viewModel, it) }
            entry<Route.FareSelect> { FareSelectPage(backStack, viewModel, it) }
            entry<Route.OfferReview>(metadata = ListDetailPage() + MorphPage()) {
                OfferReviewPage(backStack, viewModel, it)
            }
            entry<Route.Ancillaries> { AncillariesPage(backStack, viewModel, it) }
            entry<Route.SeatMap> { SeatMapPage(backStack, viewModel, it) }
            entry<Route.Passengers> { PassengersPage(backStack, viewModel, it) }
            entry<Route.Payment> { PaymentPage(backStack, viewModel, it) }
            entry<Route.Confirmation> { ConfirmationPage(backStack, viewModel, it) }
            entry<Route.OrderDetail>(metadata = ListDetailPage()) { OrderDetailPage(backStack, viewModel, it) }
            entry<Route.Cancel> { CancellationPage(backStack, viewModel, it) }
            entry<Route.Change> { ChangePage(backStack, viewModel, it) }
            entry<Route.StayResults> { StayResultsPage(backStack, viewModel, it) }
            entry<Route.StayDetail>(metadata = MorphPage()) { StayDetailPage(backStack, viewModel, it) }
            entry<Route.StayGuests> { StayGuestsPage(backStack, viewModel, it) }
            entry<Route.StayConfirmation> { StayConfirmationPage(backStack, viewModel, it) }
            entry<Route.Trips>(metadata = ListPage()) { TripsPage(backStack, viewModel) }
            entry<Route.Settings> { SettingsPage(backStack, viewModel) }
            travelDialogEntries(backStack)
        }
    }
}
