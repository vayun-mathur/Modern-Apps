package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.data.WatchDeviceLocationStore
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.platform.FindFamilyViewModel
import com.vayunmathur.findfamily.platform.RingController
import com.vayunmathur.findfamily.platform.WatchActions
import com.vayunmathur.findfamily.platform.WatchUiState
import com.vayunmathur.findfamily.sync.WearFindFamilySync
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.wearlink.findfamily.wearDistanceMeters
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Bottom-panel content for the owner's paired watch (`Route.WatchSheet`, an
 * `OverlayPage` route). Delivered by the navigation layer into the one
 * persistent map host's bottom panel (see `MainSheetContent`); back returns
 * the panel to the family list.
 */
@Composable
fun WatchSheet(
    backStack: NavBackStack<Route>,
    ffViewModel: FindFamilyViewModel,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val watchLocation by WatchDeviceLocationStore.get(context).latest.collectAsState()
    val isRinging by RingController.ringing.collectAsState()
    val waypoints by ffViewModel.waypoints.collectAsState()
    val userPositions by ffViewModel.latestLocationByUser.collectAsState()
    val selfUserId by Networking.useridFlow.collectAsState()

    // Request a fresh watch fix whenever the user opens the watch detail page.
    LaunchedEffect(Unit) {
        WearFindFamilySync.get(context).requestWatchLocationAsync()
    }

    val waypointName = remember(watchLocation, waypoints) {
        resolveWatchWaypointName(watchLocation, waypoints)
    }
    var geocodedPlace by remember(watchLocation?.latE7, watchLocation?.lonE7) { mutableStateOf<String?>(null) }
    LaunchedEffect(watchLocation?.latE7, watchLocation?.lonE7, waypointName) {
        geocodedPlace = if (waypointName == null && watchLocation != null) {
            reverseGeocodeWatchPlace(context, watchLocation!!)
        } else {
            null
        }
    }

    val distanceMeters = remember(watchLocation, userPositions, selfUserId) {
        val watch = watchLocation ?: return@remember null
        val selfCoord = userPositions[selfUserId]?.coord ?: return@remember null
        wearDistanceMeters(
            (selfCoord.lat * 1e7).roundToInt(),
            (selfCoord.lon * 1e7).roundToInt(),
            watch.latE7,
            watch.lonE7,
        )
    }

    val watchActions = remember(backStack, context, scope) {
        object : WatchActions {
            override fun ringWatch() {
                scope.launch { WearFindFamilySync.get(context).ringWatch() }
            }

            override fun stopRinging() {
                RingController.stop(context)
            }

            override fun findWatch() {
                backStack.add(Route.DeviceFindWatch)
            }
        }
    }

    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = sheetBottomPadding(16.dp)),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WatchDetailSheet(
            state = WatchUiState(
                watchLocation = watchLocation,
                placeName = waypointName ?: geocodedPlace,
                distanceMeters = distanceMeters,
                isRinging = isRinging,
            ),
            actions = watchActions,
        )
    }
}
