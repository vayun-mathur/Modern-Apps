package com.vayunmathur.maps.ui
import com.vayunmathur.maps.domain.NavigationProgress
import com.vayunmathur.maps.platform.PlacePanelActions
import com.vayunmathur.maps.platform.SearchActions
import com.vayunmathur.maps.platform.SearchResult
import com.vayunmathur.maps.platform.SearchUiState

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.maps.data.SpecificFeature
import com.vayunmathur.maps.Route
import com.vayunmathur.maps.data.SavedPlace
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.maps.ui.dialogs.AddSavedPlaceToListDialogContent
import com.vayunmathur.maps.ui.dialogs.ContactAddressChooserDialogContent
import com.vayunmathur.maps.ui.dialogs.EndTripDialogContent
import com.vayunmathur.maps.ui.dialogs.GoogleConsentDialogContent
import com.vayunmathur.maps.ui.dialogs.TextEntryDialog
import com.vayunmathur.maps.ui.map.MapSearchBar
import androidx.compose.ui.res.stringResource
import com.vayunmathur.maps.R
import com.vayunmathur.maps.platform.NavigationSessionManager
import com.vayunmathur.maps.platform.PlacePanelState
import com.vayunmathur.maps.domain.RouteService
import com.vayunmathur.library.map.GeoPoint
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Desktop-shaped: exercises the side panel at a width where map and panel sit side by side. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

/** The locality line the search preview rows show (from poi_admin on a device). */
private const val SF_LOCALITY = "San Francisco, California, United States"

/** Fixed fixture instant: 2026-01-17T12:00:00Z. */
private const val FIXED_NOW_EPOCH_MS = 1_768_651_200_000L

/**
 * Store listing images for `:maps`. See `common-conventions-preview-metadata`.
 *
 * The basemap is a Vulkan surface fed by pmtiles, and routing goes through the
 * Rust offline router over JNI — neither exists inside Layoutlib, so [MapPage] itself is
 * not previewable and is deliberately left alone. What these render is the Compose chrome
 * around the map: search, the directions panel, and the turn-by-turn overlay. The
 * navigation preview therefore shows the overlay over a flat surface rather than over the
 * map it normally floats on.
 *
 * Each preview needs @PreviewTest as well as @Preview: @Preview alone renders in Studio but
 * is not collected as a screenshot test. Previews must also be class members, not top-level
 * functions. Order comes from the function names (Preview1…, Preview2…), per bucket:
 * handset previews carry `group = "phone"`, the desktop-wide ones `group = "large-tablet"`.
 * Car views live in [CarMetadataPreviews] with `group = "phone"` (Play has no car type).
 */
class MetadataPreviews {

    private fun step(
        instruction: String,
        maneuver: RouteService.API.Maneuver,
        meters: Double,
        durationSeconds: Long,
    ) = RouteService.Step(
        distanceMeters = meters,
        staticDuration = durationSeconds.seconds,
        polyline = emptyList(),
        navInstruction = RouteService.API.NavInstruction(maneuver, instruction),
        travelMode = RouteService.TravelMode.DRIVE,
    )

    private val driveSteps = listOf(
        step("Head north on Valencia St", RouteService.API.Maneuver.DEPART, 240.0, 55),
        step("Turn right onto 16th St", RouteService.API.Maneuver.TURN_RIGHT, 880.0, 150),
        step("Turn left onto Folsom St", RouteService.API.Maneuver.TURN_LEFT, 1320.0, 220),
        step("Continue onto The Embarcadero", RouteService.API.Maneuver.STRAIGHT, 2050.0, 300),
        step("Keep right at the fork", RouteService.API.Maneuver.FORK_RIGHT, 610.0, 90),
        step("Merge onto Bay St", RouteService.API.Maneuver.MERGE, 940.0, 140),
        step("Slight left onto Ferry Plaza", RouteService.API.Maneuver.TURN_SLIGHT_LEFT, 310.0, 60),
    )

    private val ferryBuilding = SpecificFeature.GenericPlace(
        name = "Ferry Building",
        phone = null,
        website = null,
        openingHours = null,
        position = GeoPoint(-122.3933, 37.7955),
    )

    @PreviewTest
    @Preview(name = "1-search", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Search() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                // On a device this sheet sits over the live map; Layoutlib has no map, so the
                // listing image shows the sheet on a flat surface the same way the directions
                // preview below does.
                Column(Modifier.padding(vertical = 8.dp)) {
                    SearchSheet(
                        SearchUiState(
                            query = "ferry",
                            results = listOf(
                                SearchResult("1", "Ferry Building Marketplace", "1 Ferry Building, San Francisco", 37.7955, -122.3933, "Marketplace", locality = SF_LOCALITY),
                                SearchResult("2", "Ferry Plaza Farmers Market", "1 Ferry Building, San Francisco", 37.7959, -122.3937, "Farmers market", locality = SF_LOCALITY),
                                SearchResult("3", "Golden Gate Ferry Terminal", "Pier 1, San Francisco", 37.7936, -122.3927, "Ferry terminal", locality = SF_LOCALITY),
                                SearchResult("4", "Oakland Ferry Dock", "Clay St, Oakland", 37.7947, -122.2783, "Ferry terminal", locality = "Oakland, California, United States"),
                            ),
                            // Explicitly not searching: with results present and this left at its
                            // default the state would resolve to Results anyway, but the listing
                            // image should not depend on that inference.
                            searching = false,
                        ),
                        SearchActions.Noop,
                        // Nothing to raise a keyboard for, and the focus request needs a real
                        // window to land in.
                        autoFocus = false,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "2-directions", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Directions() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                // Same padding the bottom sheet gives this panel on the map page.
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    RouteSheet(
                        selectedFeature = SpecificFeature.Route(listOf(null, ferryBuilding)),
                        route = mapOf(
                            RouteService.TravelMode.DRIVE to RouteService.Route(
                                duration = 18.minutes,
                                distanceMeters = 6350.0,
                                polyline = emptyList(),
                                step = driveSteps,
                            ),
                            RouteService.TravelMode.TRANSIT to RouteService.Route(
                                duration = 31.minutes,
                                distanceMeters = 7100.0,
                                polyline = emptyList(),
                                step = driveSteps,
                            ),
                            RouteService.TravelMode.WALK to RouteService.Route(
                                duration = 82.minutes,
                                distanceMeters = 5900.0,
                                polyline = emptyList(),
                                step = driveSteps,
                            ),
                            RouteService.TravelMode.BICYCLE to RouteService.Route(
                                duration = 24.minutes,
                                distanceMeters = 6100.0,
                                polyline = emptyList(),
                                step = driveSteps,
                            ),
                        ),
                        selectedRouteType = RouteService.TravelMode.DRIVE,
                        setSelectedRouteType = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "3-navigating", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Navigating() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceVariant) {
                NavigationOverlay(
                    navState = NavigationSessionManager.NavState.Navigating(
                        NavigationProgress(
                            snappedPosition = GeoPoint(-122.4041, 37.7815),
                            segmentIndex = 14,
                            currentStepIndex = 2,
                            distanceAlongRoute = 2280.0,
                            distanceRemaining = 4070.0,
                            distanceToNextManeuver = 280.0,
                            fractionComplete = 0.36,
                            // ETA 11 minutes after the fixed fixture instant, so the
                            // capture is deterministic (FixtureDeterminism lint).
                            etaEpochMs = FIXED_NOW_EPOCH_MS + 11 * 60_000L,
                            courseOverGround = 47f,
                            distanceOffRoute = 2.5,
                        )
                    ),
                    steps = driveSteps,
                    autoFollow = false,
                    onRecenter = {},
                    
                    onDismissArrival = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "4-expanded-search", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview4ExpandedSearch() {
        // The expanded side panel with search open: the results MapSidePanel
        // shows next to the map instead of in a bottom sheet. The map pane is
        // a flat surface here — Layoutlib has no Vulkan renderer — so the
        // listing image shows the panel at its fractional width against one.
        DynamicTheme(darkTheme = true) {
            MapWideLayout(
                mapContent = { modifier ->
                    Surface(modifier, color = MaterialTheme.colorScheme.surfaceVariant) {}
                },
                panelContent = { modifier ->
                    MapSidePanel(
                        searchOpen = true,
                        searchState = SearchUiState(
                            query = "ferry",
                            results = listOf(
                                SearchResult("1", "Ferry Building Marketplace", "1 Ferry Building, San Francisco", 37.7955, -122.3933, "Marketplace", locality = SF_LOCALITY),
                                SearchResult("2", "Ferry Plaza Farmers Market", "1 Ferry Building, San Francisco", 37.7959, -122.3937, "Farmers market", locality = SF_LOCALITY),
                                SearchResult("3", "Golden Gate Ferry Terminal", "Pier 1, San Francisco", 37.7936, -122.3927, "Ferry terminal", locality = SF_LOCALITY),
                                SearchResult("4", "Oakland Ferry Dock", "Clay St, Oakland", 37.7947, -122.2783, "Ferry terminal", locality = "Oakland, California, United States"),
                            ),
                            searching = false,
                        ),
                        searchActions = SearchActions.Noop,
                        panelState = PlacePanelState(),
                        panelActions = PlacePanelActions.Noop,
                        selectedFeature = null,
                        onSelectFeature = {},
                        route = null,
                        selectedRouteType = RouteService.TravelMode.DRIVE,
                        onSelectedRouteType = {},
                        inactiveNavigation = null,
                        navState = NavigationSessionManager.NavState.Idle,
                        onClosePanel = {},
                        modifier = modifier,
                    )
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-expanded-route", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview5ExpandedRoute() {
        // The expanded side panel with a route selected: the directions panel
        // MapSidePanel shows next to the map instead of in a bottom sheet.
        DynamicTheme(darkTheme = true) {
            MapWideLayout(
                mapContent = { modifier ->
                    Surface(modifier, color = MaterialTheme.colorScheme.surfaceVariant) {}
                },
                panelContent = { modifier ->
                    MapSidePanel(
                        searchOpen = false,
                        searchState = SearchUiState(),
                        searchActions = SearchActions.Noop,
                        panelState = PlacePanelState(),
                        panelActions = PlacePanelActions.Noop,
                        selectedFeature = SpecificFeature.Route(listOf(null, ferryBuilding)),
                        onSelectFeature = {},
                        route = mapOf(
                            RouteService.TravelMode.DRIVE to RouteService.Route(
                                duration = 18.minutes,
                                distanceMeters = 6350.0,
                                polyline = emptyList(),
                                step = driveSteps,
                            ),
                            RouteService.TravelMode.TRANSIT to RouteService.Route(
                                duration = 31.minutes,
                                distanceMeters = 7100.0,
                                polyline = emptyList(),
                                step = driveSteps,
                            ),
                            RouteService.TravelMode.WALK to RouteService.Route(
                                duration = 82.minutes,
                                distanceMeters = 5900.0,
                                polyline = emptyList(),
                                step = driveSteps,
                            ),
                            RouteService.TravelMode.BICYCLE to RouteService.Route(
                                duration = 24.minutes,
                                distanceMeters = 6100.0,
                                polyline = emptyList(),
                                step = driveSteps,
                            ),
                        ),
                        selectedRouteType = RouteService.TravelMode.DRIVE,
                        onSelectedRouteType = {},
                        inactiveNavigation = null,
                        navState = NavigationSessionManager.NavState.Idle,
                        onClosePanel = {},
                        modifier = modifier,
                    )
                },
            )
        }
    }
    @PreviewTest
    @Preview(name = "6-map-page", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6MapPage() {
        // The map page's browsing chrome over a flat surface (the Vulkan
        // basemap itself has no Layoutlib renderer): the collapsed search
        // pill that rests at the bottom of the map.
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.padding(16.dp)) {
                    Spacer(Modifier.weight(1f))
                    MapSearchBar(onOpenSearch = {}, onContactAddress = {})
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "7-settings-page", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7SettingsPage() {
        // The settings page's own rows, rendered as a literal slice (the
        // page itself is ViewModel-driven): display, navigation, places
        // and map-data sections at their shipped labels.
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(com.vayunmathur.library.ui.R.string.settings)) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    SettingsSection(title = stringResource(R.string.settings_section_display)) {
                        SettingsRow(title = stringResource(R.string.settings_theme), supportingText = stringResource(R.string.settings_theme_system), onClick = {})
                        SettingsRow(title = stringResource(R.string.settings_globe), supportingText = stringResource(R.string.settings_globe_desc), onClick = {})
                    }
                    SettingsSection(title = stringResource(R.string.nav_channel_name)) {
                        SettingsRow(title = stringResource(R.string.settings_voice_guidance), supportingText = stringResource(R.string.settings_voice_guidance_desc), onClick = {})
                    }
                    SettingsSection(title = stringResource(R.string.settings_section_places)) {
                        SettingsRow(title = stringResource(R.string.settings_google_services), supportingText = stringResource(R.string.settings_google_services_desc), onClick = {})
                        SettingsRow(title = stringResource(R.string.saved_places_title), onClick = {})
                    }
                    SettingsSection(title = stringResource(R.string.settings_section_map_data)) {
                        SettingsRow(title = stringResource(R.string.settings_map_update), onClick = {})
                        SettingsRow(title = stringResource(R.string.settings_map_auto_update), supportingText = stringResource(R.string.settings_map_auto_update_desc), onClick = {})
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "8-saved-places-page", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8SavedPlacesPage() {
        // The real stateless saved-places content with literal places.
        DynamicTheme(darkTheme = true) {
            SavedPlacesContent(
                saved = listOf(
                    SavedPlace("Ferry Building", 37.7955, -122.3933),
                    SavedPlace("Golden Gate Park", 37.7694, -122.4862),
                ),
                lists = mapOf(
                    "Weekend" to listOf(SavedPlace("Ferry Building", 37.7955, -122.3933)),
                ),
                backStack = NavBackStack<Route>(arrayOf(Route.SavedPlacesPage)),
                onRename = {},
                onAddToList = {},
                onRemove = {},
                onCreateList = {},
                onDeleteList = {},
                onRemoveFromList = { _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "9-google-consent-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9GoogleConsentDialog() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                GoogleConsentDialogContent(onConfirm = {}, onDismiss = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "10-contact-address-chooser-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10ContactAddressChooserDialog() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                ContactAddressChooserDialogContent(
                    addresses = listOf("1 First St, San Francisco, CA", "2 Second Ave, Oakland, CA"),
                    onPick = {},
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "11-end-trip-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview11EndTripDialog() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                EndTripDialogContent(onConfirm = {}, onDismiss = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "12-rename-saved-place-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview12RenameSavedPlaceDialog() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                TextEntryDialog(
                    title = stringResource(R.string.saved_rename_title),
                    initial = "Ferry Building",
                    confirmLabel = stringResource(com.vayunmathur.library.ui.R.string.rename),
                    onDismiss = {},
                    onConfirm = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "13-create-saved-list-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview13CreateSavedListDialog() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                TextEntryDialog(
                    title = stringResource(R.string.saved_lists_new),
                    initial = "",
                    confirmLabel = stringResource(com.vayunmathur.library.ui.R.string.create),
                    onDismiss = {},
                    onConfirm = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "14-add-saved-place-to-list-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview14AddSavedPlaceToListDialog() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                AddSavedPlaceToListDialogContent(
                    lists = listOf("Weekend", "Work"),
                    onDismiss = {},
                    onPick = {},
                    onCreateAndAdd = {},
                )
            }
        }
    }

    // The sheet routes over the one MapPage host (OverlayPage entries whose
    // panel content the host's sheet renders). Each capture renders the
    // panel content itself, the same slice the route entry delivers.

    @PreviewTest
    @Preview(name = "15-place-sheet", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview15PlaceSheet() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    BottomSheetHeader(
                        panelState = PlacePanelState(),
                        panelActions = PlacePanelActions.Noop,
                        selectedFeature = ferryBuilding,
                        setSelectedFeature = {},
                        inactiveNavigation = null,
                    )
                    BottomSheetContent(
                        panelState = PlacePanelState(),
                        panelActions = PlacePanelActions.Noop,
                        selectedFeature = ferryBuilding,
                        route = null,
                        selectedRouteType = RouteService.TravelMode.DRIVE,
                        setSelectedRouteType = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "16-admin-label-sheet", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview16AdminLabelSheet() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    BottomSheetContent(
                        panelState = PlacePanelState(),
                        panelActions = PlacePanelActions.Noop,
                        selectedFeature = SpecificFeature.Admin2Label(
                            wikipedia = null,
                            name = "San Francisco",
                            position = GeoPoint(-122.4194, 37.7749),
                        ),
                        route = null,
                        selectedRouteType = RouteService.TravelMode.DRIVE,
                        setSelectedRouteType = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "17-route-plan-sheet", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview17RoutePlanSheet() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    BottomSheetContent(
                        panelState = PlacePanelState(),
                        panelActions = PlacePanelActions.Noop,
                        selectedFeature = SpecificFeature.Route(listOf(null, ferryBuilding)),
                        route = mapOf(
                            RouteService.TravelMode.DRIVE to RouteService.Route(
                                duration = 18.minutes,
                                distanceMeters = 6350.0,
                                polyline = emptyList(),
                                step = driveSteps,
                            ),
                        ),
                        selectedRouteType = RouteService.TravelMode.DRIVE,
                        setSelectedRouteType = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "18-search-sheet", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview18SearchSheet() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    SearchSheet(
                        SearchUiState(
                            query = "ferry",
                            results = listOf(
                                SearchResult("1", "Ferry Building Marketplace", "1 Ferry Building, San Francisco", 37.7955, -122.3933, "Marketplace", locality = SF_LOCALITY),
                                SearchResult("2", "Ferry Plaza Farmers Market", "1 Ferry Building, San Francisco", 37.7959, -122.3937, "Farmers market", locality = SF_LOCALITY),
                            ),
                            searching = false,
                        ),
                        SearchActions.Noop,
                        autoFocus = false,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "19-layers-sheet", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview19LayersSheet() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                LayersSheet(
                    onDismiss = {},
                    trafficEnabled = true,
                    onTrafficChange = {},
                    satelliteEnabled = false,
                    onSatelliteChange = {},
                    safetyEnabled = false,
                    onSafetyChange = {},
                    transitEnabled = true,
                    onTransitChange = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "20-parking-sheet", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview20ParkingSheet() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                ParkingSheet(
                    spot = com.vayunmathur.maps.data.ParkingSpot(37.7955, -122.3933, FIXED_NOW_EPOCH_MS, null),
                    onDismiss = {},
                    onClear = {},
                    onDirections = {},
                    onNoteChange = {},
                )
            }
        }
    }
}
