package com.vayunmathur.maps.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.vayunmathur.library.map.CameraState
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.ui.Messenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.maps.Route
import com.vayunmathur.maps.domain.searchBiasPoint
import com.vayunmathur.maps.domain.visibleBoundsOrWorld
import com.vayunmathur.maps.platform.MapsSearchViewModel
import com.vayunmathur.maps.platform.SearchActions
import com.vayunmathur.maps.platform.SelectedFeatureViewModel
import com.vayunmathur.maps.ui.dialogs.RESULT_CONTACT_ADDRESS_BAR
import com.vayunmathur.maps.ui.dialogs.RESULT_CONTACT_ADDRESS_SEARCH
import com.vayunmathur.maps.ui.dialogs.shouldShowGoogleConsent

/**
 * Map-page dialog wiring, extracted so MapPage.kt stays under the file
 * length limit: the first-launch Google consent route push and the contact
 * address chooser's result delivery. Returns the collapsed search bar's
 * deliver path (resolve + select straight onto the map), which is also the
 * single-address path and the bar chooser's result target.
 */
@Composable
internal fun MapContactAddressEffects(
    context: Context,
    backStack: NavBackStack<Route>,
    camera: CameraState,
    searchViewModel: MapsSearchViewModel,
    viewModel: SelectedFeatureViewModel,
    messenger: Messenger,
    noResultsMessage: String,
    userPosition: GeoPoint,
    searchActions: SearchActions?,
): (String) -> Unit {
    // First-launch Google consent is a dialog route destination: push it
    // once when the DataStore gate says it was never asked. The host records
    // the answer (which marks consent asked), so it never re-pushes. Warm
    // starts re-enter through onNewIntent into this same stack, and the
    // asked flag — not local state — keeps the dialog from returning.
    LaunchedEffect(Unit) {
        if (
            shouldShowGoogleConsent(com.vayunmathur.library.util.DataStoreUtils.getInstance(context)) &&
            backStack.backStack.none { it is Route.GoogleConsentDialog }
        ) {
            backStack.add(Route.GoogleConsentDialog)
        }
    }
    val deliverBarContactAddress: (String) -> Unit = { address ->
        val near = searchBiasPoint(camera.visibleBoundsOrWorld(), userPosition)
        searchViewModel.resolveAndSelect(address, near.latitude, near.longitude) { place ->
            if (place != null) {
                // Fly there and open the peek pane, the same direct-open
                // path a geo:/maps deep link takes.
                viewModel.selectAndFocus(place, zoom = (camera.position.zoom).coerceAtLeast(14.0))
            } else {
                messenger.show(noResultsMessage)
            }
        }
    }
    // Contact chooser results return through the result registry: the
    // search sheet's pick runs its search action, the bar's pick resolves.
    // ResultEffect collects from its first composition, so both targets go
    // through rememberUpdatedState or a pick would land on the search
    // action (and bias position) of whatever was composed at start.
    val currentSearchActions by rememberUpdatedState(searchActions)
    val currentDeliver by rememberUpdatedState(deliverBarContactAddress)
    ResultEffect<String>(RESULT_CONTACT_ADDRESS_SEARCH) { address ->
        currentSearchActions?.pickContactAddress(address)
    }
    ResultEffect<String>(RESULT_CONTACT_ADDRESS_BAR) { address ->
        currentDeliver(address)
    }
    return deliverBarContactAddress
}
