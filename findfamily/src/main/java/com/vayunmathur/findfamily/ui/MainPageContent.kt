package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ExperimentalMaterial3ExpressiveApi
import com.vayunmathur.library.ui.FreeHeightBottomSheetScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.TopAppBarOverlay
import com.vayunmathur.library.ui.dynamicLightColorScheme
import com.vayunmathur.library.ui.rememberFreeHeightSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.vayunmathur.findfamily.platform.FamilyListActions
import com.vayunmathur.findfamily.platform.MainPageActions
import com.vayunmathur.findfamily.platform.MainPageUiState
import com.vayunmathur.findfamily.platform.PersonActions
import com.vayunmathur.library.ui.isExpandedWidth
import kotlin.time.ExperimentalTime

@Composable
fun MainPageContent(
    state: MainPageUiState,
    familyActions: FamilyListActions,
    actions: MainPageActions,
    map: @Composable () -> Unit,
    // The one sheet state for this host. Owned here (or hoisted by a test)
    // and created exactly once: MainPage is the single persistent host
    // entry, and OverlayPage routes deliver their panel content into its
    // sheet instead of re-entering this page, so nothing recreates it.
    sheetState: com.vayunmathur.library.ui.FreeHeightSheetState = rememberFreeHeightSheetState(),
    // Explicit panel content for previews/tests only (see MainSheetContent).
    overlayContent: (@Composable () -> Unit)? = null,
) {

    // Under Layoutlib (store-listing previews) there is no frame clock or real layout pass,
    // so animation/offset-driven effects either no-op or hang the render. Skip them in
    // inspection mode; the page still lays out (peeked sheet + top bar + FAB) statically.
    val inPreview = LocalInspectionMode.current
    // Expanded windows use the side-panel layout below instead of the bottom sheet.
    val expanded = isExpandedWidth() && !inPreview

    val peekHeight = SheetPeekHeight

    // The FAB sits on top of the always-light map, so color it from a light dynamic
    // scheme regardless of the app's (possibly dark) theme. Captured OUTSIDE the
    // scaffold to avoid the library's in-scaffold color-resolution quirk. Remembered
    // so we don't rebuild the whole palette on every recomposition.
    val context = LocalContext.current
    val lightScheme = remember(context) { dynamicLightColorScheme(context) }
    val fabContainerColor = lightScheme.primaryContainer
    val fabContentColor = lightScheme.onPrimaryContainer

    // The sheet's visible height when settled at its peek, captured ONCE. Overlays then
    // sit at their default position minus the height the sheet has grown beyond that,
    // clamped <= 0, so they move 1:1 with the sheet. The peek is constant whenever
    // overlays show, so a single capture stays correct across list/detail.
    val collapsedSheetLift = remember { mutableFloatStateOf(Float.NaN) }
    if (!inPreview) {
        LaunchedEffect(sheetState) {
            snapshotFlow { sheetState.liftPx }.collect { lift ->
                if (lift > 0f && collapsedSheetLift.floatValue.isNaN()) {
                    collapsedSheetLift.floatValue = lift
                }
            }
        }
    }

    if (expanded) {
        FindFamilyWideLayout(
            map = {
                Box(Modifier.fillMaxSize()) {
                    map()
                    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                        MaterialTheme(colorScheme = lightScheme) {
                            MapOverlayBar(state, actions)
                        }
                    }
                    MainFabOverlay(
                        state = state,
                        actions = actions,
                        peekHeight = 0.dp,
                        sheetLiftPx = { 0 },
                        fabContainerColor = fabContainerColor,
                        fabContentColor = fabContentColor,
                        lightScheme = lightScheme,
                        inPreview = inPreview,
                    )
                }
            },
            panel = { modifier ->
                // Same bottom-panel swap as the phone sheet, in the side
                // panel: selection routes replace the family list here too.
                Box(modifier) {
                    MainSheetContent(
                        state = state,
                        familyActions = familyActions,
                        overlayContent = overlayContent,
                    )
                }
            },
        )
        return
    }

    // The repo's own sheet scaffold, not Material 3's BottomSheetScaffold: the
    // Material 3 scaffold's anchored-draggable sheet consumes the drag gestures
    // over the whole content area, so the map underneath never pans (the people
    // overlay, which follows the camera in Compose, still moved — the basemap
    // did not). FreeHeightBottomSheetScaffold keeps its drag on the sheet itself
    // and leaves the content's gestures alone, which is why maps uses it over
    // the same map.
    FreeHeightBottomSheetScaffold(
        state = sheetState,
        sheetPeekHeight = peekHeight,
        sheetContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        // The overlay panel content changes with the route on top; a new key
        // makes the sheet re-probe how tall the new content may grow instead
        // of capping it at the old. The ids are the route's arguments, read
        // as data for the map — the panel itself comes from the route entry.
        contentKey = state.selectedUserId ?: state.selectedWaypointId ?: state.isLoading,
        sheetContent = {
            MainSheetContent(
                state = state,
                familyActions = familyActions,
                overlayContent = overlayContent,
            )
        }
    ) { _ ->
        // Full-bleed map slot; overlays (FAB, history bar) sit just above the collapsed
        // sheet peek and lift upward as the sheet expands.
        Box(Modifier.fillMaxSize()) {
            // Lift overlays above their peek baseline as the sheet grows:
            // -(current - settledPeekHeight), clamped to <= 0. Uses the settled peek
            // height (sampled above) so transitions never push overlays off-screen.
            val sheetLiftPx: () -> Int = {
                val base = collapsedSheetLift.floatValue
                if (!base.isNaN()) (-(sheetState.liftPx - base)).roundToInt().coerceAtMost(0) else 0
            }

            map()

            // The chrome that used to be the top bar, floating over the map instead. Colored
            // from the light scheme for the same reason the FAB below is: the map is always
            // light, whatever the app's theme.
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                MaterialTheme(colorScheme = lightScheme) {
                    MapOverlayBar(state, actions)
                }
            }

            MainFabOverlay(
                state = state,
                actions = actions,
                peekHeight = peekHeight,
                sheetLiftPx = sheetLiftPx,
                fabContainerColor = fabContainerColor,
                fabContentColor = fabContentColor,
                lightScheme = lightScheme,
                inPreview = inPreview,
            )
            
        }
    }
}
