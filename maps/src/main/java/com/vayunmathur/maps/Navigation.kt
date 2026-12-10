package com.vayunmathur.maps

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.padding
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.OverlayPage
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.maps.data.SpecificFeature
import com.vayunmathur.maps.domain.RouteService
import com.vayunmathur.maps.platform.MapSettingsViewModel
import com.vayunmathur.maps.platform.MapsSearchViewModel
import com.vayunmathur.maps.platform.NavigationSessionManager
import com.vayunmathur.maps.platform.PlacePanelActions
import com.vayunmathur.maps.platform.SavedPlacesViewModel
import com.vayunmathur.maps.platform.SearchUiState
import com.vayunmathur.maps.platform.SelectedFeatureViewModel
import com.vayunmathur.maps.platform.TripItineraryState
import com.vayunmathur.maps.platform.rememberPlacePanelState
import com.vayunmathur.maps.ui.BottomSheetContent
import com.vayunmathur.maps.ui.DeparturesSheet
import com.vayunmathur.maps.ui.LayersSheet
import com.vayunmathur.maps.ui.MapPage
import com.vayunmathur.maps.ui.ParkingSheet
import com.vayunmathur.maps.ui.SavedPlacesPage
import com.vayunmathur.maps.ui.SearchSheet
import com.vayunmathur.maps.ui.SheetRoute
import com.vayunmathur.maps.ui.TripSheet
import com.vayunmathur.maps.ui.dialogs.AddSavedPlaceToListDialog
import com.vayunmathur.maps.ui.dialogs.ContactAddressChooserDialog
import com.vayunmathur.maps.ui.dialogs.CreateSavedListDialog
import com.vayunmathur.maps.ui.dialogs.EndTripDialog
import com.vayunmathur.maps.ui.dialogs.GoogleConsentDialog
import com.vayunmathur.maps.ui.dialogs.RESULT_CONTACT_ADDRESS_SEARCH
import com.vayunmathur.maps.ui.dialogs.RenameSavedPlaceDialog
import com.vayunmathur.maps.ui.mutateSheetStack
import com.vayunmathur.maps.ui.rememberSearchActions
import com.vayunmathur.maps.ui.selectFeature
import com.vayunmathur.maps.ui.setTopSheet
import com.vayunmathur.maps.ui.settings.MapSettingsPage
import kotlinx.coroutines.launch

@Composable
fun Navigation(
    viewModel: SelectedFeatureViewModel = viewModel(),
    searchViewModel: MapsSearchViewModel = viewModel(),
    savedPlacesViewModel: SavedPlacesViewModel = viewModel(),
    settingsViewModel: MapSettingsViewModel = viewModel(),
    parkingViewModel: com.vayunmathur.maps.platform.ParkingViewModel = viewModel(),
    transitViewModel: com.vayunmathur.maps.platform.TransitStopsViewModel = viewModel(),
) {
    val backStack = rememberNavBackStack<Route>(Route.MapPage)
    val navScope = rememberCoroutineScope()
    // A deep-link navigation starts the engine from the Activity, before
    // any composition can push: the request is bridged through the VM and
    // pushed here, once, when it lands.
    val pendingNavigating by viewModel.pendingNavigating.collectAsState()
    androidx.compose.runtime.LaunchedEffect(pendingNavigating) {
        val request = pendingNavigating ?: return@LaunchedEffect
        if (backStack.last() !is Route.Navigating) backStack.add(request)
        viewModel.consumeNavigating()
    }
    MainNavigation(backStack) {
        // The map is the list pane and settings/saved-places are detail panes,
        // so medium widths show them side by side automatically. The map itself
        // never splits: its own expanded side panel is separate (see MapPage),
        // and these entries carry no shared-element keys — there is nothing to
        // morph between a map surface and a settings form.
        //
        // MapPage is the ONE persistent map host. Every sheet over it —
        // place, route plan, search — is an OverlayPage entry below whose
        // panel content the navigation layer delivers into the host's
        // bottom sheet (side panel on expanded widths) via its
        // OverlayHostSlot, so the map and its camera compose exactly once
        // and are never re-entered when a sheet opens or closes. Back pops
        // the top sheet in plain back-stack order. The modal sheets
        // (layers, parking, departures, trip) are DialogPage entries like
        // every other dialog. Navigating is an OverlayPage over the host:
        // the host renders the guidance overlay from the session state,
        // so a trip never composes a second map page either.
        entry<Route.MapPage>(metadata = ListPage()) {
            MapPage(
                backStack,
                viewModel,
                savedPlacesViewModel,
                searchViewModel,
                settingsViewModel,
                parkingViewModel,
                transitViewModel,
                onStartNavigating = { label, mode ->
                    if (backStack.last() !is Route.Navigating) {
                        backStack.add(Route.Navigating(label, mode))
                    }
                },
                exitNavigating = {
                    if (backStack.backStack.lastOrNull() is Route.Navigating) {
                        backStack.pop()
                    }
                },
            )
        }
        entry<Route.Navigating>(metadata = OverlayPage()) {
            // No panel content: the host's guidance overlay (driven by
            // NavigationSessionManager) is the navigating UI, and this
            // entry only marks the trip on the back stack so back and the
            // end-trip dialog have a destination to pop.
        }
        entry<Route.PlaceSheet>(metadata = OverlayPage()) { route ->
            val panelState = rememberPlacePanelState(viewModel, savedPlacesViewModel, route.section)
            val navState by NavigationSessionManager.state.collectAsState()
            val routesByMode by viewModel.routes.collectAsState(null)
            val panelActions = remember(route.feature, backStack) {
                object : PlacePanelActions {
                    override fun setPoiSection(section: com.vayunmathur.maps.data.google.PoiSection) {
                        backStack.setTopSheet(SheetRoute.Place(route.feature, section))
                    }

                    override fun addSaved() {
                        (route.feature as? SpecificFeature.RoutableFeature)?.let {
                            savedPlacesViewModel.addSaved(it)
                        }
                    }

                    override fun removeSaved(place: com.vayunmathur.maps.data.SavedPlace) {
                        savedPlacesViewModel.removeSaved(place)
                    }

                    override fun openNearestStop(lat: Double, lon: Double) {
                        navScope.launch {
                            val stop = transitViewModel.resolveNearestStop(lat, lon, null)
                            backStack.add(Route.DeparturesSheet(stop.id, stop.name, stop.lat, stop.lon))
                        }
                    }
                }
            }
            BottomSheetContent(
                panelState = panelState,
                panelActions = panelActions,
                selectedFeature = route.feature,
                route = routesByMode,
                selectedRouteType = RouteService.TravelMode.DRIVE,
                setSelectedRouteType = {},
                navState = navState,
                onStartNavigation = { label, mode ->
                    if (backStack.last() !is Route.Navigating) {
                        backStack.add(Route.Navigating(label, mode))
                    }
                },
            )
        }
        entry<Route.AdminLabelSheet>(metadata = OverlayPage()) { route ->
            val panelState = rememberPlacePanelState(viewModel, savedPlacesViewModel)
            val navState by NavigationSessionManager.state.collectAsState()
            BottomSheetContent(
                panelState = panelState,
                panelActions = PlacePanelActions.Noop,
                selectedFeature = route.feature,
                route = null,
                selectedRouteType = RouteService.TravelMode.DRIVE,
                setSelectedRouteType = {},
                navState = navState,
            )
        }
        entry<Route.RoutePlanSheet>(metadata = OverlayPage()) { route ->
            val panelState = rememberPlacePanelState(viewModel, savedPlacesViewModel)
            val navState by NavigationSessionManager.state.collectAsState()
            val routesByMode by viewModel.routes.collectAsState(null)
            val alternatives by viewModel.alternatives.collectAsState()
            val selectedAlternative by viewModel.selectedAlternative.collectAsState()
            val panelActions = remember(route.waypoints, backStack) {
                object : PlacePanelActions {
                    override fun addSaved() {
                        SpecificFeature.Route(route.waypoints).waypoints.lastOrNull()?.let {
                            savedPlacesViewModel.addSaved(it)
                        }
                    }

                    override fun removeSaved(place: com.vayunmathur.maps.data.SavedPlace) {
                        savedPlacesViewModel.removeSaved(place)
                    }
                }
            }
            BottomSheetContent(
                panelState = panelState,
                panelActions = panelActions,
                selectedFeature = SpecificFeature.Route(route.waypoints),
                route = routesByMode,
                selectedRouteType = route.mode,
                setSelectedRouteType = { mode ->
                    backStack.setTopSheet(SheetRoute.RoutePlan(route.waypoints, mode))
                },
                navState = navState,
                onStartNavigation = { label, mode ->
                    if (backStack.last() !is Route.Navigating) {
                        backStack.add(Route.Navigating(label, mode))
                    }
                },
                alternatives = alternatives,
                selectedAlternative = selectedAlternative,
                onSelectAlternative = viewModel::selectAlternative,
            )
        }
        entry<Route.SearchSheet>(metadata = OverlayPage()) { route ->
            val searchRoute = SheetRoute.Search(route.waypointIndex, route.nearLat, route.nearLon)
            val scope = rememberCoroutineScope()
            val searchActions = rememberSearchActions(
                searchRequest = searchRoute,
                searchViewModel = searchViewModel,
                viewModel = viewModel,
                coroutineScope = scope,
                backStack = backStack,
                onCloseSearch = { backStack.pop() },
            )
            val query by searchViewModel.query.collectAsState()
            val results by searchViewModel.results.collectAsState()
            val recents by searchViewModel.recents.collectAsState()
            val searching by searchViewModel.searching.collectAsState()
            if (searchActions != null) {
                SearchSheet(
                    SearchUiState(
                        query = query,
                        results = results,
                        recents = recents,
                        searching = searching,
                        nearLat = route.nearLat,
                        nearLon = route.nearLon,
                    ),
                    searchActions,
                    Modifier.padding(top = Spacing.sm),
                    autoFocus = false,
                    onShowContactChooser = { addresses ->
                        backStack.add(Route.ContactAddressChooserDialog(addresses, RESULT_CONTACT_ADDRESS_SEARCH))
                    },
                )
            }
        }
        entry<Route.SettingsPage>(metadata = ListDetailPage()) {
            MapSettingsPage(backStack, settingsViewModel)
        }
        entry<Route.SavedPlacesPage>(metadata = ListDetailPage()) {
            SavedPlacesPage(backStack, savedPlacesViewModel)
        }
        entry<Route.StreetView>(metadata = com.vayunmathur.library.util.FullscreenPage()) { route ->
            com.vayunmathur.maps.ui.streetview.StreetViewRoute(
                lat = route.lat, lon = route.lon, onClose = { backStack.pop() },
            )
        }
        // Modal sheet destinations: DialogPage entries whose content is the
        // sheet itself (LayersSheet/ParkingSheet/DeparturesSheet/TripSheet
        // own their ModalBottomSheet), pushed and popped like any dialog.
        entry<Route.LayersSheet>(metadata = DialogPage()) {
            val traffic by settingsViewModel.trafficLayer.collectAsState()
            val satellite by settingsViewModel.satelliteLayer.collectAsState()
            val safety by settingsViewModel.safetyLayer.collectAsState()
            val transit by settingsViewModel.transitLayer.collectAsState()
            LayersSheet(
                onDismiss = { backStack.pop() },
                trafficEnabled = traffic,
                onTrafficChange = { settingsViewModel.setTrafficLayer(it) },
                satelliteEnabled = satellite,
                onSatelliteChange = { settingsViewModel.setSatelliteLayer(it) },
                safetyEnabled = safety,
                onSafetyChange = { settingsViewModel.setSafetyLayer(it) },
                transitEnabled = transit,
                onTransitChange = { settingsViewModel.setTransitLayer(it) },
            )
        }
        entry<Route.ParkingSheet>(metadata = DialogPage()) {
            val spot by parkingViewModel.active.collectAsState()
            val context = LocalContext.current
            spot?.let { parkingSpot ->
                ParkingSheet(
                    spot = parkingSpot,
                    onDismiss = { backStack.pop() },
                    onClear = {
                        parkingViewModel.clear()
                        backStack.pop()
                    },
                    onDirections = {
                        val feature = parkingSpot.toFeature(context.getString(R.string.parking_title))
                        backStack.pop()
                        backStack.mutateSheetStack {
                            selectFeature(SpecificFeature.Route(listOf(null, feature)))
                        }
                    },
                    onNoteChange = { parkingViewModel.updateNote(it) },
                )
            }
        }
        entry<Route.DeparturesSheet>(metadata = DialogPage()) { route ->
            val departures by transitViewModel.departures.collectAsState()
            DeparturesSheet(
                state = departures,
                onDismiss = { backStack.pop() },
                onRefresh = { transitViewModel.refresh() },
                onTrainTap = { dep ->
                    dep.tripVehicleId?.let { id ->
                        backStack.add(Route.TripSheet(id, route.lat, route.lon))
                    }
                },
            )
        }
        entry<Route.TripSheet>(metadata = DialogPage()) {
            val trip by transitViewModel.tripItinerary.collectAsState()
            if (
                trip is TripItineraryState.Loaded ||
                trip is TripItineraryState.Loading ||
                trip is TripItineraryState.Missing
            ) {
                TripSheet(
                    state = trip,
                    onDismiss = { backStack.pop() },
                    onStopTap = { stop ->
                        backStack.pop()
                        navScope.launch {
                            val resolved = transitViewModel.resolveNearestStop(
                                stop.lat, stop.lon, stop.name.ifBlank { null },
                            )
                            backStack.add(
                                Route.DeparturesSheet(resolved.id, resolved.name, resolved.lat, resolved.lon)
                            )
                        }
                    },
                )
            }
        }
        // Dialog destinations: every dialog is a route with DialogPage()
        // metadata, its arguments in the route, and stateless content under
        // ui/dialogs/ — never show…/pending-target state in the screen that
        // asked. Hosts that can act on the ViewModels do so here; the
        // contact chooser, whose delivery differs per pushing site, returns
        // its pick through the result registry under its route's result key.
        entry<Route.GoogleConsentDialog>(metadata = DialogPage()) {
            GoogleConsentDialog(backStack, settingsViewModel)
        }
        entry<Route.ContactAddressChooserDialog>(metadata = DialogPage()) { route ->
            ContactAddressChooserDialog(backStack, route)
        }
        entry<Route.EndTripDialog>(metadata = DialogPage()) {
            EndTripDialog(backStack)
        }
        entry<Route.RenameSavedPlaceDialog>(metadata = DialogPage()) { route ->
            RenameSavedPlaceDialog(backStack, savedPlacesViewModel, route)
        }
        entry<Route.CreateSavedListDialog>(metadata = DialogPage()) {
            CreateSavedListDialog(backStack, savedPlacesViewModel)
        }
        entry<Route.AddSavedPlaceToListDialog>(metadata = DialogPage()) { route ->
            AddSavedPlaceToListDialog(backStack, savedPlacesViewModel, route)
        }
    }
}
