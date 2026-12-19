package com.vayunmathur.findfamily.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.vayunmathur.findfamily.data.LocationValue
import com.vayunmathur.findfamily.data.Waypoint
import com.vayunmathur.findfamily.data.toGeoPoint
import com.vayunmathur.findfamily.ui.dialogs.GpsFallbackWarningDialog
import com.vayunmathur.library.map.CameraState
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation

@Composable
internal fun MainPageEffects(
    camera: CameraState,
    selectedUserId: Long?,
    selfUserId: Long,
    userPositions: Map<Long, LocationValue>,
    selectedWaypointId: Long?,
    waypoints: List<Waypoint>,
    watchSelected: Boolean = false,
    watchLocation: WearWatchLocation? = null,
    showGpsWarning: Boolean,
    onShowGpsWarning: (Boolean) -> Unit,
) {
    // Open on "my location": cold start lands with nothing selected and the camera at
    // the default (0,0). Once the self fix is in, centre on it once. Skipped when a
    // selection/deep-link takes over, when the camera is already placed (restored
    // across rotation/process-death, or the user panned before the fix arrived), and
    // after the first centring so later fixes never fight the user's gestures.
    var centredOnSelf by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(selfUserId, userPositions, selectedUserId, selectedWaypointId, watchSelected) {
        if (centredOnSelf) return@LaunchedEffect
        if (selfUserId <= 0L) return@LaunchedEffect
        if (selectedUserId != null || watchSelected || (selectedWaypointId != null && selectedWaypointId != 0L)) {
            centredOnSelf = true
            return@LaunchedEffect
        }
        if (camera.position.target.longitude != 0.0 || camera.position.target.latitude != 0.0) {
            centredOnSelf = true
            return@LaunchedEffect
        }
        val selfPosition = userPositions[selfUserId]?.coord?.toGeoPoint() ?: return@LaunchedEffect
        centredOnSelf = true
        camera.animateTo(
            camera.position.copy(
                target = selfPosition,
                zoom = 15.0
            )
        )
    }

    // The live map always shows the present: selecting a person centres on
    // their latest fix. Historical positions belong to the history screen.
    LaunchedEffect(selectedUserId) {
        if (selectedUserId != null) {
            val targetPosition = userPositions[selectedUserId]?.coord?.toGeoPoint()
            targetPosition?.let {
                camera.animateTo(
                    camera.position.copy(
                        target = it,
                        zoom = 15.0
                    )
                )
            }
        }
    }

    LaunchedEffect(selectedWaypointId) {
        if (selectedWaypointId != null && selectedWaypointId != 0L) {
            val waypoint = waypoints.find { it.id == selectedWaypointId }
            waypoint?.coord?.toGeoPoint()?.let {
                camera.animateTo(
                    camera.position.copy(
                        target = it,
                        zoom = 15.0
                    )
                )
            }
        }
    }

    LaunchedEffect(watchSelected) {
        if (watchSelected) {
            watchLocation?.let { watch ->
                camera.animateTo(
                    camera.position.copy(
                        target = GeoPoint(watch.lonE7 / 1e7, watch.latE7 / 1e7),
                        zoom = 15.0,
                    )
                )
            }
        }
    }

    if (showGpsWarning) {
        GpsFallbackWarningDialog { onShowGpsWarning(false) }
    }
}
