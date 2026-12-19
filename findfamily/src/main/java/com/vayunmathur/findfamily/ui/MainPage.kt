package com.vayunmathur.findfamily.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.WatchDeviceLocationStore
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.platform.FamilyListUiState
import com.vayunmathur.findfamily.platform.FindFamilyViewModel
import com.vayunmathur.findfamily.platform.MainPageUiState
import com.vayunmathur.findfamily.platform.Platform
import com.vayunmathur.findfamily.platform.RingController
import com.vayunmathur.findfamily.platform.UwbSessionManager
import com.vayunmathur.findfamily.sync.WearFindFamilySync
import com.vayunmathur.library.map.CameraPosition
import com.vayunmathur.library.map.rememberCameraState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ExperimentalMaterial3ExpressiveApi
import com.vayunmathur.library.util.NavBackStack

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MainPage(
    platform: Platform,
    backStack: NavBackStack<Route>,
    ffViewModel: FindFamilyViewModel,
) {
    // Selection lives in the back stack: the top destination (if it is a
    // person/waypoint overlay route) supplies the ids the map/camera react
    // to, as data. The panel content itself is not built here — the overlay
    // route's entry delivers it into this host's sheet (see
    // Navigation.kt / MainSheetContent), and this page is composed once as
    // the single host underneath any overlay.
    val topRoute = backStack.backStack.lastOrNull()
    val selectedUserId = (topRoute as? Route.PersonSheet)?.userId
    val selectedWaypointId = (topRoute as? Route.WaypointSheet)?.waypointId
    val watchSelected = topRoute is Route.WatchSheet
    var showGpsWarning by rememberSaveable { mutableStateOf(false) }
    val usingGpsFallback by ffViewModel.usingGpsFallback.collectAsState()

    val waypointRange by ffViewModel.waypointRange.collectAsState()

    val temporaryLinks by ffViewModel.temporaryLinks.collectAsState()
    val waypoints by ffViewModel.waypoints.collectAsState()

    val users by ffViewModel.users.collectAsState()
    val connectedUsers = remember(users) {
        users.filter {
            it.requestStatus == RequestStatus.MUTUAL_CONNECTION ||
                it.requestStatus == RequestStatus.AWAITING_RESPONSE
        }
    }
    val awaitingRequestUsers = remember(users) {
        users.filter { it.requestStatus == RequestStatus.AWAITING_REQUEST }
    }
    val usersByLocationName = remember(users) {
        users.groupBy({ it.locationName }, { it.name })
    }
    val userPositions by ffViewModel.latestLocationByUser.collectAsState()

    val context = LocalContext.current
    val watchLocation by WatchDeviceLocationStore.get(context).latest.collectAsState()
    val isRinging by RingController.ringing.collectAsState()
    val wearSyncState by WearFindFamilySync.get(context).state.collectAsState()
    val selfUserId by Networking.useridFlow.collectAsState()

    val watchWaypointName = remember(watchLocation, waypoints) {
        resolveWatchWaypointName(watchLocation, waypoints)
    }
    var geocodedWatchPlace by remember(watchLocation?.latE7, watchLocation?.lonE7) { mutableStateOf<String?>(null) }
    LaunchedEffect(watchLocation?.latE7, watchLocation?.lonE7, watchWaypointName) {
        geocodedWatchPlace = if (watchWaypointName == null && watchLocation != null) {
            reverseGeocodeWatchPlace(context, watchLocation!!)
        } else {
            null
        }
    }
    val watchPlaceName = watchWaypointName ?: geocodedWatchPlace

    // The selected contact (from the sheet route on top of the stack),
    // resolved from the full user list. Drives the map highlight.
    val selectedUser = selectedUserId?.let { id -> users.firstOrNull { it.id == id } }

    val (familyActions, mainActions) = rememberMainPageActions(
        ffViewModel = ffViewModel,
        backStack = backStack,
        platform = platform,
        onShowGpsWarning = { showGpsWarning = it },
    )
    

    val state = MainPageUiState(
        usingGpsFallback = usingGpsFallback,
        isLoading = topRoute is Route.Loading,
        selectedUserId = selectedUserId,
        selectedWaypointId = selectedWaypointId,
        watchSelected = watchSelected,
        canFindNearby = selectedUserId != null && selfUserId != 0L && selectedUserId != selfUserId &&
            UwbSessionManager.isAvailable(context),
        familyList = FamilyListUiState(
            connectedUsers = connectedUsers,
            awaitingRequestUsers = awaitingRequestUsers,
            temporaryLinks = temporaryLinks,
            waypoints = waypoints,
            locationByUser = userPositions,
            userNamesByLocationName = usersByLocationName,
            watchLocation = watchLocation,
            watchPlaceName = watchPlaceName,
            isRinging = isRinging,
            companionPresent = wearSyncState.companionPresent,
        ),
    )

    // Owned here, not by MapView: the two animateTo effects below drive it, and MapView is
    // reached through MainPageContent's stateless `map` slot. This was previously a
    // process-global `val camera` in MapView.kt for exactly that reason. rememberSaveable
    // inside rememberCameraState now also carries it across rotation and process death.
    //
    // Seeded from the device's cached fix (LocationManager.getLastKnownLocation via
    // Platform): synchronous, so cold start opens centred on the user with no DB or
    // fresh-fix wait. Applies only on first composition — a restored camera wins.
    // Read once: the initial expression would otherwise re-query LocationManager on
    // every recomposition.
    val seedTarget = remember { platform.lastKnownDeviceLocation() }
    val camera = rememberCameraState(
        initial = seedTarget?.let { CameraPosition(target = it, zoom = 15.0) }
            ?: CameraPosition()
    )

    MainPageContent(
        state = state,
        familyActions = familyActions,
        actions = mainActions,
        map = {
            MainMapSlot(
                ffViewModel = ffViewModel,
                camera = camera,
                selectedUserId = selectedUserId,
                selectedUser = selectedUser,
                selectedWaypointId = selectedWaypointId,
                waypointRange = waypointRange,
                onUserClick = { userId ->
                    ffViewModel.mapState.clearHistoricalPosition()
                    backStack.pushOrReplace(Route.PersonSheet(userId)) {
                        it is Route.Loading || it is Route.PersonSheet || it is Route.WatchSheet || it is Route.WaypointSheet
                    }
                },
                onWatchClick = {
                    ffViewModel.mapState.clearHistoricalPosition()
                    backStack.pushOrReplace(Route.WatchSheet) {
                        it is Route.Loading || it is Route.PersonSheet || it is Route.WatchSheet || it is Route.WaypointSheet
                    }
                },
                onMapClick = {
                    // Tapping the map away from any marker returns the bottom
                    // panel to the family list.
                    if (topRoute is Route.PersonSheet || topRoute is Route.WatchSheet || topRoute is Route.WaypointSheet) {
                        backStack.pop()
                    }
                },
            )
            
        }
    )

    MainPageEffects(
        camera = camera,
        selectedUserId = selectedUserId,
        selfUserId = selfUserId,
        userPositions = userPositions,
        selectedWaypointId = selectedWaypointId,
        waypoints = waypoints,
        watchSelected = watchSelected,
        watchLocation = watchLocation,
        showGpsWarning = showGpsWarning,
        onShowGpsWarning = { showGpsWarning = it },
    )

}
