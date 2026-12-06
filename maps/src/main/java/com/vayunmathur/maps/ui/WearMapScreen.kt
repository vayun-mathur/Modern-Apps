package com.vayunmathur.maps.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.maps.data.WearMapsStore

/**
 * Map home page: just the rendered region with the user (and route, when
 * the phone is navigating) on it. No phone-directed text, buttons or
 * actions: the watch shows the map standalone from the locally stored
 * snapshot, and [WearMapCanvas] still draws the (empty) map before the
 * first snapshot arrives.
 */
@Composable
fun WearMapScreen(store: WearMapsStore) {
    val snapshot by store.snapshot.collectAsState()
    val route by store.route.collectAsState()
    val position by store.position.collectAsState()
    WearMapContent(snapshot = snapshot, route = route, position = position)
}

/** Stateless map behind [WearMapScreen]: snapshot/route/position are parameters for previews. */
@Composable
internal fun WearMapContent(
    snapshot: com.vayunmathur.library.wearlink.maps.WearMapSnapshot?,
    route: com.vayunmathur.library.wearlink.maps.WearRouteState?,
    position: com.vayunmathur.library.wearlink.maps.WearPosition?,
) {
    WearMapCanvas(snapshot = snapshot, route = route, position = position)
}
