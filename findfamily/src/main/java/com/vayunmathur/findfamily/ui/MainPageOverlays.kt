package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.Image
import com.vayunmathur.library.ui.OverlayAction
import com.vayunmathur.library.ui.TopAppBarOverlay
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.platform.MainPageActions
import com.vayunmathur.findfamily.platform.MainPageUiState

@Composable
internal fun MapOverlayBar(
    state: MainPageUiState,
    actions: MainPageActions,
) {
    val gpsWarningDescription = stringResource(R.string.gps_fallback_warning_content_description)

    // Selection-scoped actions (Find Nearby / verify) live on the
    // PersonSheet / WaypointSheet destinations. The map's own overlay only
    // carries the GPS warning; there is no overflow/menu icon on this page.
    val overlayActions: List<OverlayAction> = listOfNotNull(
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
        onNavigateBack = null,
        actions = overlayActions,
        title = {
            RelayStatusChip(
                relayConnected = state.relayConnected,
                lastLocationMillis = state.lastLocationMillis,
            )
        }
    )
}
