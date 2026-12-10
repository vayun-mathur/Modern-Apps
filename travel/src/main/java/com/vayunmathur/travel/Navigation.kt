package com.vayunmathur.travel

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.LocalNavResultRegistry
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
import com.vayunmathur.travel.ui.FlightResultsPage
import com.vayunmathur.travel.ui.HomePage
import com.vayunmathur.travel.ui.OfferReviewPage
import com.vayunmathur.travel.ui.OrderDetailPage
import com.vayunmathur.travel.ui.OutboundSelectPage
import com.vayunmathur.travel.ui.PassengerMix
import com.vayunmathur.travel.ui.PassengersPage
import com.vayunmathur.travel.ui.PaymentPage
import com.vayunmathur.travel.ui.SeatMapPage
import com.vayunmathur.travel.ui.SettingsPage
import com.vayunmathur.travel.ui.StayConfirmationPage
import com.vayunmathur.travel.ui.StayDetailPage
import com.vayunmathur.travel.ui.StayGuestsPage
import com.vayunmathur.travel.ui.StayResultsPage
import com.vayunmathur.travel.ui.TravelLoadingScreen
import com.vayunmathur.travel.ui.TripsPage
import com.vayunmathur.travel.ui.dialogs.DatePickerDialogContent
import com.vayunmathur.travel.ui.dialogs.DateRangeDialogContent
import com.vayunmathur.travel.ui.dialogs.DateRangeSelection
import com.vayunmathur.travel.ui.dialogs.PassengerPickerDialogContent
import kotlinx.coroutines.launch

@Composable
fun Navigation(viewModel: TravelViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    // Keep Room flows subscribed while on Route.Loading so every initial snapshot
    // emits and populates the ViewModel before transitioning to Route.FlightsHome.
    viewModel.recentSearches.collectAsStateWithLifecycle()
    viewModel.bookedTrips.collectAsStateWithLifecycle()
    viewModel.frequentFlyers.collectAsStateWithLifecycle()
    viewModel.customers.collectAsStateWithLifecycle()
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.FlightsHome },
    )
    // Land on settings when opened from the system App Info page.
    backStack.OpenSettingsIfRequested(Route.Settings)
    Box(Modifier.fillMaxSize()) {
        MainNavigation(backStack) {
            entry<Route.Loading>(metadata = LoadingPage()) {
                TravelLoadingScreen(onOpenSettings = { backStack.add(Route.Settings) })
            }
            entry<Route.FlightsHome>(metadata = SiblingPage()) { HomePage(backStack, viewModel, it) }
            entry<Route.StaysHome>(metadata = SiblingPage()) { HomePage(backStack, viewModel, it) }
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
            entry<Route.DatePickerDialog>(metadata = DialogPage()) { route ->
                val registry = LocalNavResultRegistry.current
                val scope = rememberCoroutineScope()
                DatePickerDialogContent(
                    initialDate = route.initialDate,
                    minDate = route.minDate,
                    maxDate = route.maxDate,
                    onDismiss = { backStack.pop() },
                    onConfirm = { picked ->
                        scope.launch { registry.dispatchResult(route.key, picked) }
                        backStack.pop()
                    },
                )
            }
            entry<Route.DateRangeDialog>(metadata = DialogPage()) { route ->
                val registry = LocalNavResultRegistry.current
                val scope = rememberCoroutineScope()
                DateRangeDialogContent(
                    startLabel = route.startLabel,
                    endLabel = route.endLabel,
                    start = route.start,
                    end = route.end,
                    minDate = route.minDate,
                    allowSameDay = route.allowSameDay,
                    onDismiss = { backStack.pop() },
                    onConfirm = { start, end ->
                        scope.launch { registry.dispatchResult(route.key, DateRangeSelection(start, end)) }
                        backStack.pop()
                    },
                )
            }
            entry<Route.PassengerPickerDialog>(metadata = DialogPage()) { route ->
                val registry = LocalNavResultRegistry.current
                val scope = rememberCoroutineScope()
                PassengerPickerDialogContent(
                    mix = PassengerMix(
                        adults = route.adults,
                        childAges = route.childAges,
                        infantsInSeat = route.infantsInSeat,
                        infantsOnLap = route.infantsOnLap,
                    ),
                    onDone = { picked ->
                        scope.launch { registry.dispatchResult(route.key, picked) }
                        backStack.pop()
                    },
                    onCancel = { backStack.pop() },
                )
            }
        }
    }
}
