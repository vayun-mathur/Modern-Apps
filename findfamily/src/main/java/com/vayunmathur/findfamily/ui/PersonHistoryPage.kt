package com.vayunmathur.findfamily.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.data.toGeoPoint
import com.vayunmathur.findfamily.platform.FindFamilyViewModel
import com.vayunmathur.library.map.CameraPosition
import com.vayunmathur.library.map.GestureOptions
import com.vayunmathur.library.map.MapOptions
import com.vayunmathur.library.map.VectorMap
import com.vayunmathur.library.map.rememberCameraState
import com.vayunmathur.library.util.ConnectivityMonitor
import com.vayunmathur.library.util.NavBackStack

/**
 * Full-screen location history for one person (`Route.PersonHistory`).
 *
 * A real screen on the navigation stack, not a mode of the map page: it
 * owns its own camera and map, centred on the position the scrubber
 * selects, and back pops to the live map page underneath (which always
 * shows the present, so returning needs no present-restoring step).
 * Entering the screen drops any historical pin left over from an
 * earlier visit or another person.
 */
@Composable
fun PersonHistoryPage(
    backStack: NavBackStack<Route>,
    ffViewModel: FindFamilyViewModel,
    userId: Long,
) {
    LaunchedEffect(userId) { ffViewModel.mapState.clearHistoricalPosition() }

    val users by ffViewModel.users.collectAsState()
    val user = users.firstOrNull { it.id == userId }
    val userPositions by ffViewModel.latestLocationByUser.collectAsState()
    val historicalPosition by ffViewModel.historicalPosition.collectAsState()

    val camera = rememberCameraState()
    // Open centred on the person's latest fix; scrubbing then moves the
    // camera to each historical position as it is selected.
    val latestPosition = userPositions[userId]?.coord?.toGeoPoint()
    LaunchedEffect(latestPosition) {
        if (latestPosition != null && historicalPosition == null &&
            camera.position.target.longitude == 0.0 && camera.position.target.latitude == 0.0
        ) {
            camera.animateTo(camera.position.copy(target = latestPosition, zoom = 15.0))
        }
    }
    LaunchedEffect(historicalPosition) {
        historicalPosition?.let {
            camera.animateTo(camera.position.copy(target = it, zoom = 15.0))
        }
    }

    PersonHistoryContent(
        userName = user?.name ?: "",
        onBack = { backStack.pop() },
        map = {
            VectorMap(
                cameraState = camera,
                zoomRange = 0f..20f,
                options = MapOptions(gestureOptions = GestureOptions.TiltLocked),
                online = ConnectivityMonitor.isOnline,
            ) {
                val hist = historicalPosition
                if (user != null && hist != null) {
                    MapMarker(hist) {
                        UserPicture(user, 70.dp)
                    }
                }
            }
        },
        scrubber = {
            if (user != null) {
                HistoryScrubber(backStack, ffViewModel, userId) {
                    ffViewModel.mapState.setHistoricalPosition(it)
                }
            }
        },
    )
}
