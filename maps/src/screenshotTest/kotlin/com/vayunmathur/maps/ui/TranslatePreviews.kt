package com.vayunmathur.maps.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.carhost.CarTemplateView
import com.vayunmathur.library.carhost.HostTemplate
import com.vayunmathur.library.carhost.HostUiRow
import com.vayunmathur.library.carhost.HostUiSection
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.map.MapBody
import com.vayunmathur.library.map.rememberCameraState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.PermissionWall
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SheetValue
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberPanoramaCameraState
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.maps.R
import com.vayunmathur.maps.Route
import com.vayunmathur.maps.data.OpeningHours
import com.vayunmathur.maps.data.PostedLimit
import com.vayunmathur.maps.data.SpecificFeature
import com.vayunmathur.maps.data.google.FuelPrice
import com.vayunmathur.maps.data.google.GooglePoiInfo
import com.vayunmathur.maps.data.google.PoiDayBusyness
import com.vayunmathur.maps.data.google.PoiHourBusyness
import com.vayunmathur.maps.data.google.PoiPopularTimes
import com.vayunmathur.maps.data.google.PoiSection
import com.vayunmathur.maps.data.google.StreetViewLink
import com.vayunmathur.maps.data.google.StreetViewPano
import com.vayunmathur.maps.data.transit.Departure
import com.vayunmathur.maps.data.transit.TransitStop
import com.vayunmathur.maps.data.transit.TripItinerary
import com.vayunmathur.maps.data.transit.TripStop
import com.vayunmathur.maps.domain.NavigationProgress
import com.vayunmathur.maps.domain.RouteService
import com.vayunmathur.maps.domain.RouteService.API.Lane
import com.vayunmathur.maps.domain.RouteService.API.Maneuver
import com.vayunmathur.maps.domain.RouteService.API.NavInstruction
import com.vayunmathur.maps.domain.RouteService.API.Stop
import com.vayunmathur.maps.domain.RouteService.API.StopDetails
import com.vayunmathur.maps.domain.RouteService.API.TransitDetails
import com.vayunmathur.maps.domain.RouteService.API.TransitLine
import com.vayunmathur.maps.platform.DeparturesState
import com.vayunmathur.maps.platform.NavigationSessionManager
import com.vayunmathur.maps.platform.PlacePanelActions
import com.vayunmathur.maps.platform.PlacePanelState
import com.vayunmathur.maps.platform.SearchActions
import com.vayunmathur.maps.platform.SearchResult
import com.vayunmathur.maps.platform.SearchUiState
import com.vayunmathur.maps.platform.TripItineraryState
import com.vayunmathur.maps.ui.map.MapSearchBar
import com.vayunmathur.maps.ui.map.WaypointList
import com.vayunmathur.maps.ui.nav.ArrivalSummary
import com.vayunmathur.maps.ui.nav.NavigationFailureCard
import com.vayunmathur.maps.ui.nav.NavigationStatusCard
import com.vayunmathur.maps.ui.nav.StepsSheet
import com.vayunmathur.maps.ui.streetview.StreetViewArrows
import com.vayunmathur.maps.ui.streetview.StreetViewPegman
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val CAR = "spec:width=1024dp,height=600dp,dpi=160"

/** Fixed fixture instant: 2026-01-20T12:00:00Z (Tuesday). */
private const val FIXED_NOW_EPOCH_MS = 1_768_910_400_000L

/** Fixed local Tuesday midday & late night for deterministic OSM opening-hours captures. */
private val FIXED_OPEN_TIME = LocalDateTime(2026, 1, 20, 12, 0)
private val FIXED_CLOSED_TIME = LocalDateTime(2026, 1, 20, 23, 0)

/**
 * Non-store screenshot captures (`group = "translate"`) providing red-box visual
 * context in `metadata_data/photos/maps/strings.json` for every remaining UI
 * string across search, place details, routes, navigation, transit boards,
 * layers, settings, globe body switcher, saved places, Street View, and Android Auto.
 */
class TranslatePreviews {

    private val ferryBuilding = SpecificFeature.GenericPlace(
        name = "Ferry Building",
        phone = "+1-415-555-0100",
        website = "https://example.com",
        openingHours = null,
        position = GeoPoint(-122.3933, 37.7955),
        poiType = 50,
        address = "1 Ferry Building, San Francisco, CA",
        rating = 4.6,
        reviewCount = 312,
        reviewSummary = "Lively waterfront market with local food stalls and bay views.",
    )

    private val embarcaderoStop = TransitStop(
        id = "us-CA-bart_EMBR",
        name = "Embarcadero Station",
        lat = 37.7929,
        lon = -122.3967,
    )

    private fun step(
        instruction: String,
        maneuver: Maneuver,
        meters: Double = 320.0,
        durationSeconds: Long = 60,
        travelMode: RouteService.TravelMode = RouteService.TravelMode.DRIVE,
        lanes: List<Lane> = emptyList(),
        transitDetails: TransitDetails? = null,
    ) = RouteService.Step(
        distanceMeters = meters,
        staticDuration = durationSeconds.seconds,
        polyline = emptyList(),
        navInstruction = NavInstruction(maneuver, instruction),
        travelMode = travelMode,
        transitDetails = transitDetails,
        lanes = lanes,
    )

    @PreviewTest
    @Preview(name = "90-search-status-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90SearchStatusStates() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    Modifier.fillMaxSize().padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SearchSheet(
                        state = SearchUiState(query = "", recents = emptyList(), searching = false),
                        actions = SearchActions.Noop,
                        autoFocus = false,
                    )
                    HorizontalDivider()
                    SearchSheet(
                        state = SearchUiState(query = "ferry", searching = true),
                        actions = SearchActions.Noop,
                        autoFocus = false,
                    )
                    HorizontalDivider()
                    SearchSheet(
                        state = SearchUiState(query = "xyzzy", results = emptyList(), searching = false),
                        actions = SearchActions.Noop,
                        autoFocus = false,
                    )
                    HorizontalDivider()
                    CategoryChips(
                        onCategory = {},
                        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
                        contentPadding = PaddingValues(horizontal = Spacing.lg),
                        scrollState = rememberScrollState(initial = 1200),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-search-recents-coords", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91SearchRecentsCoords() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().padding(vertical = 8.dp)) {
                    Box(Modifier.weight(1f)) {
                        SearchSheet(
                            state = SearchUiState(
                                query = "",
                                recents = listOf("Ferry Building", "Golden Gate Park"),
                                searching = false,
                            ),
                            actions = SearchActions.Noop,
                            autoFocus = false,
                        )
                    }
                    HorizontalDivider()
                    Box(Modifier.weight(1f)) {
                        SearchSheet(
                            state = SearchUiState(
                                query = "37.7749",
                                results = listOf(
                                    SearchResult(
                                        id = "pin-1",
                                        title = stringResource(R.string.dropped_pin),
                                        subtitle = null,
                                        lat = 37.7749,
                                        lon = -122.4194,
                                        category = null,
                                    ),
                                ),
                                searching = false,
                            ),
                            actions = SearchActions.Noop,
                            autoFocus = false,
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-map-chrome-controls", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92MapChromeControls() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                FakeMapPreview(Modifier.fillMaxSize())
                StreetViewPegman(camera = rememberCameraState())
                Column(
                    Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        WaypointList(
                            route = SpecificFeature.Route(listOf(null, ferryBuilding)),
                            onReorder = {},
                            onEditWaypoint = {},
                        )
                        CompassButton(
                            bearing = 42.0,
                            onResetNorth = {},
                            modifier = Modifier.align(Alignment.End),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = stringResource(R.string.no_contact_picker),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MapSearchBar(
                                onOpenSearch = {},
                                onContactAddress = {},
                                modifier = Modifier.weight(1f),
                            )
                            VoiceSearchButton(onResult = {}, showInPreview = true)
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-place-enriched-details", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93PlaceEnrichedDetails() {
        val enrichedPoi = GooglePoiInfo(
            category = "Market",
            priceText = "$$",
            fuelPrice = FuelPrice("$4.89", "Regular"),
            hours = listOf("Tuesday: 6 AM\u201310 PM"),
            photoUrls = listOf("https://example.com/photo1.jpg"),
            popularTimes = PoiPopularTimes(
                listOf(
                    PoiDayBusyness(
                        dayOfWeek = 2,
                        hours = listOf(
                            PoiHourBusyness(9, 35),
                            PoiHourBusyness(12, 85),
                            PoiHourBusyness(15, 55),
                            PoiHourBusyness(18, 70),
                        ),
                    ),
                ),
            ),
        )
        val panelState = PlacePanelState(
            poi = enrichedPoi,
            poiSection = PoiSection.DETAILS,
        )
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    PlaceSheetHeader(
                        panelState = panelState,
                        panelActions = PlacePanelActions.Noop,
                        inactiveNavigation = SpecificFeature.Route(listOf(null, ferryBuilding)),
                        feature = ferryBuilding,
                        requestDirections = {},
                    )
                    PlaceSheet(
                        poi = enrichedPoi,
                        selectedSection = PoiSection.DETAILS,
                        feature = ferryBuilding,
                        onDepartures = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-place-photos-restaurant-wiki", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94PlacePhotosRestaurantWiki() {
        val restaurant = SpecificFeature.Restaurant(
            name = "Waterfront Bistro",
            phone = "+1-415-555-0199",
            website = "https://example.com",
            menu = "https://example.com/menu",
            openingHours = null,
            position = GeoPoint(-122.3933, 37.7955),
        )
        val photosPoi = GooglePoiInfo(
            photoUrls = listOf("https://example.com/photo1.jpg", "https://example.com/photo2.jpg"),
        )
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PlaceActionRow(
                        feature = restaurant,
                        phone = restaurant.phone,
                        website = restaurant.website,
                        inactiveNavigation = null,
                        isSaved = false,
                        savedMatch = null,
                        onAddSaved = {},
                        onRemoveSaved = {},
                        requestDirections = {},
                        orderDeepLink = "fooddelivery://order/1",
                    )
                    PlaceSheet(
                        poi = null,
                        selectedSection = PoiSection.DETAILS,
                        feature = restaurant,
                    )
                    GooglePoiEnrichment(
                        info = photosPoi,
                        section = PoiSection.PHOTOS,
                    )
                    HorizontalDivider()
                    BottomSheetContent(
                        panelState = PlacePanelState(),
                        panelActions = PlacePanelActions.Noop,
                        selectedFeature = SpecificFeature.Admin2Label(
                            wikipedia = "https://en.wikipedia.org/wiki/San_Francisco",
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
    @Preview(name = "95-place-osm-hours", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95PlaceOsmHours() {
        val hours = OpeningHours.from("Mo-Su 08:00-21:00")
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    OsmHours(
                        openingHours = hours,
                        todayOverride = DayOfWeek.TUESDAY to "6 AM\u201310 PM",
                        now = FIXED_OPEN_TIME,
                        initialExpanded = true,
                    )
                    OsmHours(
                        openingHours = hours,
                        now = FIXED_CLOSED_TIME,
                        initialExpanded = false,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-route-states-rideshare", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96RouteStatesRideshare() {
        val routeFeature = SpecificFeature.Route(listOf(null, ferryBuilding))
        val veryShortRoute = RouteService.Route(
            duration = 30.seconds,
            distanceMeters = 45.0,
            polyline = emptyList(),
            step = emptyList(),
        )
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BottomSheetContent(
                        panelState = PlacePanelState(),
                        panelActions = PlacePanelActions.Noop,
                        selectedFeature = routeFeature,
                        route = null,
                        selectedRouteType = RouteService.TravelMode.DRIVE,
                        setSelectedRouteType = {},
                    )
                    HorizontalDivider()
                    RouteOptionCard(
                        route = veryShortRoute,
                        selected = true,
                        onClick = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                    HorizontalDivider()
                    ModeTab(
                        label = stringResource(R.string.route_taxi_title),
                        primary = "10:30 AM",
                        secondary = "$18\u201322",
                    )
                    RideshareBooking(
                        originLat = 37.7749,
                        originLng = -122.4194,
                        originLabel = "Market St",
                        destLat = 37.7955,
                        destLng = -122.3933,
                        destLabel = "Ferry Building",
                    )
                    Text(
                        stringResource(R.string.transit_detail_separator, "N-Judah", "4 stops"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider()
                    RouteSheet(
                        selectedFeature = routeFeature,
                        route = mapOf(RouteService.TravelMode.DRIVE to RouteService.EmptyRoute()),
                        selectedRouteType = RouteService.TravelMode.DRIVE,
                        setSelectedRouteType = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-route-transit-alternatives", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97RouteTransitAlternatives() {
        val nJudahLine = TransitLine(name = "N-Judah", nameShort = "N", color = "#00539B")
        val fMarketLine = TransitLine(name = "F-Market", nameShort = "F", color = "#C54A2A")
        val primarySteps = listOf(
            step(
                instruction = pluralStringResource(R.plurals.maneuver_walk_minutes, 4, 4),
                maneuver = Maneuver.STRAIGHT,
                travelMode = RouteService.TravelMode.WALK,
            ),
            step(
                instruction = stringResource(R.string.maneuver_wait, "5 min", "N-Judah"),
                maneuver = Maneuver.WAIT,
                travelMode = RouteService.TravelMode.TRANSIT,
            ),
            step(
                instruction = stringResource(R.string.maneuver_wait_at, "5 min", "N-Judah", "Market St"),
                maneuver = Maneuver.WAIT,
                travelMode = RouteService.TravelMode.TRANSIT,
            ),
            step(
                instruction = pluralStringResource(
                    R.plurals.maneuver_ride_transit,
                    3,
                    "N-Judah",
                    "Downtown",
                    "Ocean Beach",
                    3,
                ),
                maneuver = Maneuver.RIDE,
                travelMode = RouteService.TravelMode.TRANSIT,
                transitDetails = TransitDetails(
                    headsign = "Ocean Beach",
                    stopCount = 0,
                    transitLine = nJudahLine,
                    stopDetails = StopDetails("09:02", "08:50", Stop("Ocean Beach"), Stop("Downtown")),
                ),
            ),
            step(
                instruction = stringResource(R.string.continue_label),
                maneuver = Maneuver.RIDE,
                travelMode = RouteService.TravelMode.TRANSIT,
                transitDetails = TransitDetails(
                    headsign = "",
                    stopCount = 3,
                    transitLine = fMarketLine,
                    stopDetails = StopDetails("09:15", "09:05", Stop("Ferry Building"), Stop("Embarcadero")),
                ),
            ),
        )
        val primaryRoute = RouteService.Route(
            duration = 33.minutes,
            distanceMeters = 5200.0,
            polyline = emptyList(),
            step = primarySteps,
            departureTime = "08:42",
            arrivalTime = "09:15",
        )
        val altRoute = RouteService.Route(
            duration = 39.minutes,
            distanceMeters = 5600.0,
            polyline = emptyList(),
            step = primarySteps.takeLast(1),
            departureTime = "08:45",
            arrivalTime = "09:24",
        )
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    RouteSheet(
                        selectedFeature = SpecificFeature.Route(listOf(null, ferryBuilding)),
                        route = mapOf(RouteService.TravelMode.TRANSIT to primaryRoute),
                        selectedRouteType = RouteService.TravelMode.TRANSIT,
                        setSelectedRouteType = {},
                        alternatives = listOf(altRoute),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-maneuvers-named", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98ManeuversNamed() {
        val steps = listOf(
            step(stringResource(R.string.maneuver_depart, "Main Street"), Maneuver.DEPART),
            step(stringResource(R.string.maneuver_straight, "Market St"), Maneuver.STRAIGHT),
            step(stringResource(R.string.maneuver_turn_slight_left, "Main St"), Maneuver.TURN_SLIGHT_LEFT),
            step(stringResource(R.string.maneuver_turn_slight_right, "Main St"), Maneuver.TURN_SLIGHT_RIGHT),
            step(stringResource(R.string.maneuver_turn_sharp_left, "Alpine Rd"), Maneuver.TURN_SHARP_LEFT),
            step(stringResource(R.string.maneuver_turn_sharp_right, "Alpine Rd"), Maneuver.TURN_SHARP_RIGHT),
            step(stringResource(R.string.maneuver_uturn, "Main St"), Maneuver.UTURN_LEFT),
            step(stringResource(R.string.maneuver_ramp_left, "Hwy 101"), Maneuver.RAMP_LEFT),
            step(stringResource(R.string.maneuver_ramp_right, "Hwy 101"), Maneuver.RAMP_RIGHT),
            step(stringResource(R.string.maneuver_fork_left, "Downtown"), Maneuver.FORK_LEFT),
            step(stringResource(R.string.maneuver_fork_right, "Airport"), Maneuver.FORK_RIGHT),
            step(stringResource(R.string.maneuver_roundabout, "Main St"), Maneuver.ROUNDABOUT_RIGHT),
        )
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                StepsSheet(
                    steps = steps,
                    currentStepIndex = 0,
                    onClose = {},
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-maneuvers-unnamed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99ManeuversUnnamed() {
        val steps = listOf(
            step(stringResource(R.string.maneuver_depart_unnamed), Maneuver.DEPART),
            step(stringResource(R.string.maneuver_straight_unnamed), Maneuver.STRAIGHT),
            step(stringResource(R.string.maneuver_turn_slight_left_unnamed), Maneuver.TURN_SLIGHT_LEFT),
            step(stringResource(R.string.maneuver_turn_slight_right_unnamed), Maneuver.TURN_SLIGHT_RIGHT),
            step(stringResource(R.string.maneuver_turn_sharp_left_unnamed), Maneuver.TURN_SHARP_LEFT),
            step(stringResource(R.string.maneuver_turn_sharp_right_unnamed), Maneuver.TURN_SHARP_RIGHT),
            step(stringResource(R.string.maneuver_uturn_unnamed), Maneuver.UTURN_LEFT),
            step(stringResource(R.string.maneuver_ramp_left_unnamed), Maneuver.RAMP_LEFT),
            step(stringResource(R.string.maneuver_ramp_right_unnamed), Maneuver.RAMP_RIGHT),
            step(stringResource(R.string.maneuver_fork_left_unnamed), Maneuver.FORK_LEFT),
            step(stringResource(R.string.maneuver_fork_right_unnamed), Maneuver.FORK_RIGHT),
            step(stringResource(R.string.maneuver_roundabout_unnamed), Maneuver.ROUNDABOUT_RIGHT),
            step(stringResource(R.string.continue_label), Maneuver.MANEUVER_UNSPECIFIED),
        )
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                StepsSheet(
                    steps = steps,
                    currentStepIndex = 0,
                    onClose = {},
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "100-nav-lanes-speed-northup", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100NavLanesSpeedNorthUp() {
        val laneSteps = listOf(
            step("Continue on Market St", Maneuver.STRAIGHT, 400.0, 45),
            step(
                instruction = "Turn right onto 16th St",
                maneuver = Maneuver.TURN_RIGHT,
                meters = 350.0,
                durationSeconds = 40,
                lanes = listOf(
                    Lane(listOf(Maneuver.STRAIGHT), active = false),
                    Lane(listOf(Maneuver.STRAIGHT, Maneuver.TURN_RIGHT), active = true),
                ),
            ),
            step("Turn left onto Folsom St", Maneuver.TURN_LEFT, 500.0, 60),
        )
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                FakeMapPreview(Modifier.fillMaxSize())
                NavigationOverlay(
                    navState = NavigationSessionManager.NavState.Navigating(
                        NavigationProgress(
                            snappedPosition = GeoPoint(-122.4041, 37.7815),
                            segmentIndex = 4,
                            currentStepIndex = 0,
                            distanceAlongRoute = 120.0,
                            distanceRemaining = 1130.0,
                            distanceToNextManeuver = 280.0,
                            fractionComplete = 0.1,
                            etaEpochMs = FIXED_NOW_EPOCH_MS + 9 * 60_000L,
                            speedMps = 22.0f,
                            courseOverGround = 35f,
                            distanceOffRoute = 1.0,
                        ),
                    ),
                    steps = laneSteps,
                    autoFollow = true,
                    onRecenter = {},
                    onDismissArrival = {},
                    postedLimit = PostedLimit(kmh = 88, mph = 55, displayIsMph = true),
                    northUp = true,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "101-nav-steps-elevation", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101NavStepsElevation() {
        val steps = listOf(
            step("Head toward Twin Peaks Blvd", Maneuver.DEPART, 450.0, 90),
            step("Turn right onto Portola Dr", Maneuver.TURN_RIGHT, 850.0, 140),
        )
        val hillyRoute = RouteService.Route(
            duration = 12.minutes,
            distanceMeters = 1300.0,
            polyline = emptyList(),
            step = steps,
            elevationProfile = listOf(
                RouteService.ElevationPoint(0.0, 20.0),
                RouteService.ElevationPoint(450.0, 140.0),
                RouteService.ElevationPoint(1300.0, 60.0),
            ),
            ascentMeters = 120.0,
            descentMeters = 80.0,
        )
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                StepsSheet(
                    steps = steps,
                    currentStepIndex = 0,
                    onClose = {},
                    route = hillyRoute,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "102-nav-status-terminal", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102NavStatusTerminal() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(
                    Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    NavigationStatusCard(
                        text = stringResource(R.string.nav_status_starting),
                        showProgress = true,
                    )
                    NavigationStatusCard(
                        text = stringResource(R.string.nav_off_route),
                        showProgress = true,
                    )
                    NavigationFailureCard(
                        reason = stringResource(R.string.nav_error_no_location),
                        onDismiss = {},
                    )
                    NavigationFailureCard(
                        reason = stringResource(R.string.nav_error_recalc_failed),
                        onDismiss = {},
                    )
                    ArrivalSummary(
                        onDismiss = {},
                        destinationName = "Ferry Building",
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "103-layers-satellite-safety-soon", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103LayersSatelliteSafetySoon() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                LayersSheet(
                    onDismiss = {},
                    trafficEnabled = true,
                    onTrafficChange = {},
                    satelliteEnabled = true,
                    onSatelliteChange = {},
                    safetyEnabled = false,
                    onSafetyChange = {},
                    transitEnabled = true,
                    onTransitChange = {},
                    showSatellite = true,
                    safetyAvailable = false,
                )
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "104-departures-loaded-stale-at", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104DeparturesLoadedStaleAt() {
        val departures = listOf(
            Departure(
                line = "N",
                headsign = "Ocean Beach",
                scheduledMillis = FIXED_NOW_EPOCH_MS,
                realtimeMillis = FIXED_NOW_EPOCH_MS,
                delayMinutes = 0,
                realTime = true,
                platform = "2",
                mode = "TRAM",
                routeColor = "00539B",
                cancelled = false,
            ),
            Departure(
                line = "J",
                headsign = "Balboa Park",
                scheduledMillis = FIXED_NOW_EPOCH_MS + 3 * 60_000L,
                realtimeMillis = FIXED_NOW_EPOCH_MS + 6 * 60_000L,
                delayMinutes = 3,
                realTime = true,
                platform = "1",
                mode = "TRAM",
                routeColor = "FAA634",
                cancelled = false,
            ),
            Departure(
                line = "K",
                headsign = "Ingleside",
                scheduledMillis = FIXED_NOW_EPOCH_MS + 12 * 60_000L,
                realtimeMillis = FIXED_NOW_EPOCH_MS + 10 * 60_000L,
                delayMinutes = -2,
                realTime = true,
                platform = null,
                mode = "TRAM",
                routeColor = "569BBE",
                cancelled = false,
            ),
            Departure(
                line = "L",
                headsign = "SF Zoo",
                scheduledMillis = FIXED_NOW_EPOCH_MS + 15 * 60_000L,
                realtimeMillis = FIXED_NOW_EPOCH_MS + 15 * 60_000L,
                delayMinutes = 0,
                realTime = false,
                platform = null,
                mode = "TRAM",
                routeColor = "92278F",
                cancelled = true,
            ),
        )
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                DeparturesSheet(
                    state = DeparturesState.Loaded(
                        stop = embarcaderoStop,
                        departures = departures,
                        stale = true,
                        fetchedAtMillis = FIXED_NOW_EPOCH_MS - 3 * 60_000L,
                    ),
                    onDismiss = {},
                    onRefresh = {},
                    fixedNowMillis = FIXED_NOW_EPOCH_MS,
                    initialSheetValue = SheetValue.Expanded,
                )
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "105-departures-empty-stale", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105DeparturesEmptyStale() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                DeparturesSheet(
                    state = DeparturesState.Loaded(
                        stop = embarcaderoStop,
                        departures = emptyList(),
                        stale = true,
                        fetchedAtMillis = null,
                    ),
                    onDismiss = {},
                    onRefresh = {},
                    fixedNowMillis = FIXED_NOW_EPOCH_MS,
                    initialSheetValue = SheetValue.Expanded,
                )
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "106-departures-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106DeparturesUnavailable() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                DeparturesSheet(
                    state = DeparturesState.Loaded(
                        stop = embarcaderoStop,
                        departures = emptyList(),
                        unavailable = true,
                    ),
                    onDismiss = {},
                    onRefresh = {},
                    fixedNowMillis = FIXED_NOW_EPOCH_MS,
                    initialSheetValue = SheetValue.Expanded,
                )
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "107-departures-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107DeparturesLoading() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                DeparturesSheet(
                    state = DeparturesState.Loading(embarcaderoStop),
                    onDismiss = {},
                    onRefresh = {},
                    fixedNowMillis = FIXED_NOW_EPOCH_MS,
                    initialSheetValue = SheetValue.Expanded,
                )
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "108-trip-sheet-stops", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108TripSheetStops() {
        val itinerary = TripItinerary(
            routeName = "N",
            headsign = "Ocean Beach",
            routeColor = "00539B",
            mode = "TRAM",
            cancelled = false,
            stops = listOf(
                TripStop(
                    name = "Embarcadero",
                    lat = 37.7929,
                    lon = -122.3967,
                    arrivesMillis = FIXED_NOW_EPOCH_MS - 4 * 60_000L,
                    departsMillis = FIXED_NOW_EPOCH_MS - 4 * 60_000L,
                    motisId = "EMBR",
                ),
                TripStop(
                    name = "Montgomery St",
                    lat = 37.7894,
                    lon = -122.4013,
                    arrivesMillis = FIXED_NOW_EPOCH_MS - 2 * 60_000L,
                    departsMillis = FIXED_NOW_EPOCH_MS - 2 * 60_000L,
                    motisId = "MONT",
                ),
            ),
        )
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                TripSheet(
                    state = TripItineraryState.Loaded(itinerary),
                    onDismiss = {},
                    onStopTap = {},
                    fixedNowMillis = FIXED_NOW_EPOCH_MS,
                    initialSheetValue = SheetValue.Expanded,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "109-settings-themes-updates", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109SettingsThemesUpdates() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.settings)) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    SettingsSection(title = stringResource(R.string.settings_section_display)) {
                        SettingsRow(
                            title = stringResource(R.string.settings_theme),
                            supportingText = stringResource(R.string.settings_theme_light),
                            onClick = {},
                        )
                        SettingsRow(
                            title = stringResource(R.string.settings_theme),
                            supportingText = stringResource(R.string.settings_theme_dark),
                            onClick = {},
                        )
                    }
                    SettingsSection(title = stringResource(R.string.settings_section_map_data)) {
                        SettingsRow(
                            title = stringResource(R.string.settings_map_update),
                            supportingText = stringResource(R.string.settings_map_update_pending, 340),
                            onClick = {},
                        )
                        SettingsRow(
                            title = stringResource(R.string.settings_map_update),
                            supportingText = pluralStringResource(R.plurals.settings_map_update_applied, 7, 7),
                            onClick = {},
                        )
                        SettingsRow(
                            title = stringResource(R.string.settings_map_update),
                            supportingText = stringResource(R.string.settings_map_update_current),
                            onClick = {},
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "110-globe-bodies", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110GlobeBodies() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                FakeMapPreview(Modifier.fillMaxSize())
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MapBody.entries.forEach { body ->
                        BodyDropdown(selected = body, onSelect = {})
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "111-saved-places-empty-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111SavedPlacesEmptyMenu() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                SavedPlacesContent(
                    saved = emptyList(),
                    lists = emptyMap(),
                    backStack = NavBackStack<Route>(arrayOf(Route.SavedPlacesPage)),
                    onRename = {},
                    onAddToList = {},
                    onRemove = {},
                    onCreateList = {},
                    onDeleteList = {},
                    onRemoveFromList = { _, _ -> },
                )
                Card(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                ) {
                    Column {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.rename)) },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.saved_action_add_to_list)) },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.remove)) },
                            onClick = {},
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "112-street-view-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112StreetViewStates() {
        val pano = StreetViewPano(
            panoId = "demo-pano",
            lat = 37.7955,
            lng = -122.3933,
            headingDeg = 225.0,
            neighbors = listOf(
                StreetViewLink(
                    panoId = "next-pano",
                    lat = 37.7956,
                    lng = -122.3932,
                    bearingDeg = 45.0,
                    distanceM = 12.0,
                ),
            ),
        )
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                StreetViewArrows(
                    pano = pano,
                    camera = rememberPanoramaCameraState(),
                    onTravel = {},
                )
                Text(
                    stringResource(R.string.street_view_unavailable),
                    color = Color.White,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 80.dp),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "113-startup-gates", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview113StartupGates() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.downloading_basemap),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            LinearProgressIndicator(
                                progress = { 0.45f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    PermissionWall(
                        title = stringResource(R.string.grant_location_permission),
                        actionLabel = stringResource(R.string.grant_location_permission),
                        onRequest = {},
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "114-car-search-states", device = CAR, group = "translate", showSystemUi = false)
    @Composable
    fun Preview114CarSearchStates() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                CarTemplateView(
                    HostTemplate.MapWithContent(
                        content = HostTemplate.TemplateList(
                            title = stringResource(R.string.search),
                            sections = listOf(
                                HostUiSection(
                                    rows = listOf(
                                        HostUiRow(stringResource(R.string.car_voice_hint)) {},
                                        HostUiRow(stringResource(R.string.car_no_results)) {},
                                        HostUiRow(stringResource(R.string.car_searching)) {},
                                        HostUiRow(stringResource(R.string.car_route_failed)) {},
                                    ),
                                ),
                            ),
                        ),
                    ),
                )
            }
        }
    }
}
