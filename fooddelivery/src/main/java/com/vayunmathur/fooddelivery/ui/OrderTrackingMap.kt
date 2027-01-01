package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.library.map.CameraPosition
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.map.GestureOptions
import com.vayunmathur.library.map.MapOptions
import com.vayunmathur.library.map.VectorMap
import com.vayunmathur.library.map.rememberCameraState
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.ConnectivityMonitor

private const val DEFAULT_ZOOM = 14.5

/** Vector map backed by `data.maproj.org` tiles showing the saved delivery destination when known. */
@Composable
internal fun TrackingMap(
    destination: SavedAddress?,
    modifier: Modifier = Modifier,
) {
    val point =
        destination?.takeIf { it.hasCoordinates }?.let { addr ->
            GeoPoint(longitude = addr.longitude, latitude = addr.latitude)
        }
    if (point == null) {
        Surface(modifier = modifier, color = MaterialTheme.colorScheme.surfaceContainer) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.no_map_location),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    val camera = rememberCameraState(CameraPosition(target = point, zoom = DEFAULT_ZOOM))
    LaunchedEffect(point) {
        camera.position = CameraPosition(target = point, zoom = DEFAULT_ZOOM)
    }

    Box(modifier) {
        VectorMap(
            cameraState = camera,
            options = MapOptions(gestureOptions = GestureOptions.TiltLocked),
            online = ConnectivityMonitor.isOnline,
        ) {
            MapMarker(point) {
                PinChrome(MaterialTheme.colorScheme.primary) { IconHome() }
            }
        }
    }
}

@Composable
private fun PinChrome(
    color: Color,
    icon: @Composable () -> Unit,
) {
    Surface(color = color, shape = CircleShape, modifier = Modifier.size(32.dp)) {
        Box(contentAlignment = Alignment.Center) { icon() }
    }
}
