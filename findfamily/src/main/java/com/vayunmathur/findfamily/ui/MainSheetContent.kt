package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.findfamily.platform.FamilyListActions
import com.vayunmathur.findfamily.platform.MainPageUiState
import com.vayunmathur.library.util.OverlayHostSlot

@Composable
internal fun MainSheetContent(
    state: MainPageUiState,
    familyActions: FamilyListActions,
    // Explicit panel content for previews/tests, which compose this host
    // without a navigation graph. In the app this is null and the panel
    // content arrives from the current OverlayPage route entry instead.
    overlayContent: (@Composable () -> Unit)? = null,
) {
    // The sheet's own content is kept taller than the peek: the free-height
    // sheet learns its expansion ceiling from how tall its content measures,
    // so content no taller than the peek would leave the sheet unable to grow
    // past it. A fresh install has no family members, so FamilyListSheet is
    // close to empty without this floor.
    //
    // Bottom-panel host for the overlay routes: Route.PersonSheet /
    // Route.WaypointSheet (and Route.FirstRunSheet) are OverlayPage entries
    // whose content the navigation layer delivers into this slot, so the
    // map stays reachable — in particular to drag a saved place to a new
    // centre — while this sheet (and its state, owned by MainPageContent)
    // is composed exactly once. With no overlay up, the panel shows the
    // family list. Selection itself is not read here: it is the route.
    Box(Modifier.heightIn(min = SheetPeekHeight + SheetMinContentMargin)) {
        if (overlayContent != null) {
            overlayContent()
        } else {
            OverlayHostSlot {
                FamilyListSheet(state.familyList, familyActions)
            }
        }
    }
}
