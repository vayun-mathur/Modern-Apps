package com.vayunmathur.maps.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.maps.R
import com.vayunmathur.maps.Route
import com.vayunmathur.maps.platform.SavedPlacesViewModel

/**
 * Create-list dialog, hosted as the `Route.CreateSavedListDialog`
 * destination (`DialogPage()`). Confirming creates the list through the
 * saved-places ViewModel (the page underneath is flow-driven, so no result
 * needs to travel back) and pops.
 */
@Composable
fun CreateSavedListDialog(
    backStack: NavBackStack<Route>,
    viewModel: SavedPlacesViewModel,
) {
    TextEntryDialog(
        title = stringResource(R.string.saved_lists_new),
        initial = "",
        confirmLabel = stringResource(UiR.string.create),
        onDismiss = { backStack.pop() },
        onConfirm = { name ->
            viewModel.createList(name)
            backStack.pop()
        },
    )
}
