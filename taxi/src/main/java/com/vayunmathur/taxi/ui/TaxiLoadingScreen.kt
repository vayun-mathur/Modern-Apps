package com.vayunmathur.taxi.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.map.CameraPosition
import com.vayunmathur.library.map.CameraState
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.map.GestureOptions
import com.vayunmathur.library.map.MapOptions
import com.vayunmathur.library.map.VectorMap
import com.vayunmathur.library.map.rememberCameraState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.ConnectivityMonitor
import com.vayunmathur.taxi.R

/**
 * Startup loading screen for `Route.Loading`: keeps the home Ride top bar and
 * live [VectorMap] visible (inside the persistent bottom navigation host with
 * Ride selected) with the scaffold's pull-to-refresh indicator while local
 * account and pending-ride state hydrate, leaving the booking/results area
 * clean with no empty-state or sign-in prompts.
 */
@Composable
fun TaxiLoadingScreen(
    camera: CameraState = rememberCameraState(CameraPosition(GeoPoint(-122.4194, 37.7749), 12.0)),
) {
    AppScaffold(
        title = stringResource(R.string.nav_ride),
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        if (isExpandedWidth()) {
            TaxiRideWideLayout(
                map = { mapModifier ->
                    RideMapPane(
                        camera = camera,
                        routeOverlay = null,
                        pickup = null,
                        destination = null,
                        modifier = mapModifier,
                    )
                },
                panel = { panelModifier -> Box(panelModifier) },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else {
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val mapHeight = narrowMapHeightDp(maxHeight.value.toInt()).dp
                Column(Modifier.fillMaxSize()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(mapHeight)
                            .clip(RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)),
                    ) {
                        VectorMap(
                            cameraState = camera,
                            route = null,
                            modifier = Modifier.fillMaxSize(),
                            options = MapOptions(gestureOptions = GestureOptions.TiltLocked),
                            online = ConnectivityMonitor.isOnline,
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}
