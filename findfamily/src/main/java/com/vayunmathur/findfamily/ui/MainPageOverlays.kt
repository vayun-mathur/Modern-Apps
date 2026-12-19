package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import com.vayunmathur.library.ui.OverlayAction
import com.vayunmathur.library.ui.TopAppBarOverlay
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.platform.MainPageActions
import com.vayunmathur.findfamily.platform.MainPageUiState
import com.vayunmathur.library.ui.IconMyLocation

/**
 * Transparent top app bar over the map ([TopAppBarOverlay] draws no
 * container). With a person or waypoint selected it carries the back
 * button (back to the family list) and, for another person with UWB
 * available, the Find Nearby action. The GPS fallback warning stays here
 * in every state.
 */
@Composable
internal fun MapOverlayBar(
    state: MainPageUiState,
    actions: MainPageActions,
) {
    val gpsWarningDescription = stringResource(R.string.gps_fallback_warning_content_description)
    val findNearbyDescription = stringResource(R.string.find_nearby_content_description)

    val overlayActions: List<OverlayAction> = listOfNotNull(
        if (state.canFindNearby) {
            OverlayAction(
                icon = {
                    Box(Modifier.semantics { contentDescription = findNearbyDescription }) {
                        IconMyLocation()
                    }
                },
                contentDescription = findNearbyDescription,
                onClick = { actions.findNearby() }
            )
        } else null,
        if (state.usingGpsFallback) {
            OverlayAction(
                icon = {
                    // Use Image (not the tinting IconWarning) so the
                    // custom yellow-and-red drawable keeps both colors.
                    Image(
                        painter = painterResource(R.drawable.ic_warning_gps),
                        contentDescription = gpsWarningDescription
                    )
                },
                contentDescription = gpsWarningDescription,
                onClick = { actions.onGpsWarningClick() }
            )
        } else null,
    )

    TopAppBarOverlay(
        onNavigateBack = if (state.selectedUserId != null || state.selectedWaypointId != null || state.watchSelected) {
            { actions.onNavigateBack() }
        } else null,
        actions = overlayActions,
    )
}
