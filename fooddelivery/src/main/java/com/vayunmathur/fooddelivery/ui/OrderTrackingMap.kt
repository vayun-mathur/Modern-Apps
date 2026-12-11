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
import com.vayunmathur.fooddelivery.data.Order
import com.vayunmathur.library.map.CameraPosition
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.map.GestureOptions
import com.vayunmathur.library.map.MapOptions
import com.vayunmathur.library.map.VectorMap
import com.vayunmathur.library.map.rememberCameraState
import com.vayunmathur.library.ui.IconDeliveryDining
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconRestaurant
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.ConnectivityMonitor
import kotlin.math.max
import kotlin.math.min

/**
 * Restaurant, courier and destination on a vector map. Markers are positioned
 * from the camera projection, matching how findfamily overlays its map.
 */
@Composable
internal fun TrackingMap(
    order: Order,
    modifier: Modifier = Modifier,
) {
    val restaurant =
        order.merchant?.let { m ->
            val la = m.latitude
            val lo = m.longitude
            if (la != null && lo != null) GeoPoint(lo, la) else null
        }
    val destination =
        order.address?.let { a ->
            val la = a.latitude
            val lo = a.longitude
            if (la != null && lo != null) GeoPoint(lo, la) else null
        }
    val driver =
        order.driverPosition?.let { d ->
            val la = d.latitude
            val lo = d.longitude
            if (la != null && lo != null) GeoPoint(lo, la) else null
        }
    val points = listOfNotNull(restaurant, destination, driver)

    if (points.isEmpty()) {
        // Without coordinates a map would just be a blank tile grid.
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

    // Frame everything we know about; zoom is a rough fit from the spread of the points.
    val centre =
        GeoPoint(
            longitude = points.sumOf { it.longitude } / points.size,
            latitude = points.sumOf { it.latitude } / points.size,
        )
    val spread =
        max(
            points.maxOf { it.longitude } - points.minOf { it.longitude },
            points.maxOf { it.latitude } - points.minOf { it.latitude },
        )
    val zoom =
        when {
            spread <= 0.0 -> 15.0
            else -> min(16.0, max(10.0, Math.log(360.0 / spread) / Math.log(2.0)))
        }
    val camera = rememberCameraState(CameraPosition(target = centre, zoom = zoom))
    LaunchedEffect(centre, zoom) {
        camera.position = CameraPosition(target = centre, zoom = zoom)
    }

    Box(modifier) {
        VectorMap(
            cameraState = camera,
            options = MapOptions(gestureOptions = GestureOptions.TiltLocked),
            online = ConnectivityMonitor.isOnline,
        ) {
            // Distinct glyph per pin: restaurant, courier, destination home.
            restaurant?.let {
                MapMarker(it) { PinChrome(MaterialTheme.colorScheme.tertiary) { IconRestaurant() } }
            }
            destination?.let {
                MapMarker(it) { PinChrome(MaterialTheme.colorScheme.primary) { IconHome() } }
            }
            driver?.let {
                MapMarker(it) { PinChrome(MaterialTheme.colorScheme.secondary) { IconDeliveryDining() } }
            }
        }
    }
}

/**
 * The circular disc a pin's icon sits on. Stays app-side rather than moving into
 * `:library:map` with the positioning: it reads `colorScheme`, and that module has no
 * material3.
 */
@Composable
private fun PinChrome(
    color: Color,
    icon: @Composable () -> Unit,
) {
    Surface(color = color, shape = CircleShape, modifier = Modifier.size(32.dp)) {
        Box(contentAlignment = Alignment.Center) { icon() }
    }
}
