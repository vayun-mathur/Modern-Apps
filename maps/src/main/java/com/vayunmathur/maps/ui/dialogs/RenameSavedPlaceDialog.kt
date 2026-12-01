package com.vayunmathur.maps.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.maps.R
import com.vayunmathur.maps.Route
import com.vayunmathur.maps.data.SavedPlace
import com.vayunmathur.maps.platform.SavedPlacesViewModel

/**
 * Rename dialog for one saved place, hosted as the
 * `Route.RenameSavedPlaceDialog` destination (`DialogPage()`). The place
 * identity travels in the route; confirming renames through the
 * saved-places ViewModel (the list underneath is flow-driven, so no result
 * needs to travel back) and pops.
 */
@Composable
fun RenameSavedPlaceDialog(
    backStack: NavBackStack<Route>,
    viewModel: SavedPlacesViewModel,
    route: Route.RenameSavedPlaceDialog,
) {
    TextEntryDialog(
        title = stringResource(R.string.saved_rename_title),
        initial = route.name,
        confirmLabel = stringResource(UiR.string.rename),
        onDismiss = { backStack.pop() },
        onConfirm = { newName ->
            viewModel.renameSaved(SavedPlace(route.name, route.lat, route.lon), newName)
            backStack.pop()
        },
    )
}
