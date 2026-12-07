package com.vayunmathur.maps.ui
import androidx.compose.foundation.layout.Column
import com.vayunmathur.maps.data.SpecificFeature
import com.vayunmathur.maps.data.SavedPlace
import com.vayunmathur.maps.platform.PlacePanelActions

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.library.ui.FreeHeightBottomSheetScaffold
import com.vayunmathur.library.util.OverlayHostSlot
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.unit.Dp
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.maps.ui.theme.MapChromeMetrics
import com.vayunmathur.maps.platform.SearchActions
import com.vayunmathur.maps.ui.directionsTo
import com.vayunmathur.maps.ui.popSheet
import com.vayunmathur.maps.ui.selectFeature
import com.vayunmathur.maps.platform.rememberPlacePanelState
import androidx.compose.runtime.remember
import com.vayunmathur.maps.platform.SearchUiState

/**
 * The compact bottom sheets: search over place, both wrapping the shared map
 * box. Extracted from MapPage so no ui file exceeds the [FileLength] limit.
 *
 * The search sheet is the outer of the two, so it draws over the place pane
 * rather than fighting it for the bottom of the window. Its content lambda is
 * empty while search is closed, which the scaffold treats as "no sheet" and
 * does not place — so this wrapper costs nothing at all on the browse screen.
 */
@Composable
internal fun MapPageScope.MapSheets(
    searchActions: SearchActions?,
    searchState: SearchUiState,
) {
    // Non-null here: MapPage only reaches the sheets on compact widths, where
    // the scope was built with the real states (wide gets nulls and returns
    // through MapWideHost before ever arriving here).
    val sheet = searchSheetState ?: return
    val placeSheet = sheetState ?: return
    FreeHeightBottomSheetScaffold({
        if (searchActions != null) {
            // Host slot for the Route.SearchSheet OverlayPage entry: in the
            // app the entry's SearchSheet renders here; the fallback is the
            // same sheet bound by this host (previews/standalone).
            OverlayHostSlot {
            SearchSheet(
                searchState,
                searchActions,
                // Top breathing room only. IME padding lives on the scaffold
                // root below, not here: this content is measured at a capped
                // height (the sheet's current offset), so padding inside it
                // shrinks the rows without lifting the sheet, and the keys
                // would still cover the field. Padding the scaffold root
                // shrinks the whole layout, which places the sheet above the
                // keyboard. Keep this free of inset modifiers so the sheet
                // is not double-counted once the scaffold lifts it.
                Modifier.padding(top = Spacing.sm),
                onShowContactChooser = { addresses ->
                    backStack.add(
                        com.vayunmathur.maps.Route.ContactAddressChooserDialog(
                            addresses,
                            com.vayunmathur.maps.ui.dialogs.RESULT_CONTACT_ADDRESS_SEARCH,
                        )
                    )
                },
            )
            }
        }
    },
        // Ride above the keyboard: the field keeps focus while typing, and
        // the activity is edge-to-edge (MaActivity.enableEdgeToEdge), which
        // disables the manifest's adjustResize — the container does not
        // shrink on its own, and the scaffold only reads the navigation and
        // status bars as values. Without this the peek-0.35 search sheet
        // sits under the keys, input included.
        Modifier.imePadding(),
        sheet,
        // Roughly a third of the room the sheet has: enough to open on the field, the chips and
        // the first result or two, and no more. This is a floor as much as an opening height —
        // a drag cannot take the sheet below its peek — so a taller one would mean the map could
        // never be more than half uncovered for as long as search is open, which is the opposite
        // of the point. A fraction rather than a dp because it is a statement about the window,
        // not about the sheet's own type: it has to hold on a tablet and in landscape, and it
        // must not move when the user changes font size.
        sheetPeekFraction = 0.35f,
        // The phase, not just "is search open": the three phases with nothing to list are a fixed
        // height, so a sheet that opened on one of them has learned a ceiling that would trap the
        // results list at it once results arrive.
        contentKey = searchState.phase.takeIf { searchRoute != null },
    ) { _ ->
        FreeHeightBottomSheetScaffold({
            // Padding only when there is something to pad. An unconditional wrapper measures its
            // own padding even with no content, which defeats the scaffold's "don't place a sheet
            // that measured to nothing" guard and leaves a bare handle on screen.
            if (selectedFeature != null) {
                val panelState = rememberPlacePanelState(viewModel, savedPlacesViewModel, poiSection)
                val panelActions = rememberPanelActions()
                Column(Modifier.padding(horizontal = Spacing.lg).padding(top = Spacing.sm)) {
                    // Host slot for the Place/RoutePlan/AdminLabel OverlayPage
                    // entries: the entry's panel content renders here in the
                    // app; with a search parked on top (or outside a navigation
                    // host) the fallback below binds the same content locally.
                    if (sheetTop is SheetRoute.Search) {
                    BottomSheetContent(
                        panelState = panelState,
                        panelActions = panelActions,
                        selectedFeature = selectedFeature,
                        route = route,
                        selectedRouteType = selectedRouteType,
                        setSelectedRouteType = onRouteMode,
                        navState = navState,
                        onStartNavigation = onStartNavigating,
                        alternatives = alternatives,
                        selectedAlternative = selectedAlternative,
                        onSelectAlternative = onSelectAlternative,
                    )
                    } else {
                    OverlayHostSlot {
                    BottomSheetContent(
                        panelState = panelState,
                        panelActions = panelActions,
                        selectedFeature = selectedFeature,
                        route = route,
                        selectedRouteType = selectedRouteType,
                        setSelectedRouteType = onRouteMode,
                        navState = navState,
                        onStartNavigation = onStartNavigating,
                        alternatives = alternatives,
                        selectedAlternative = selectedAlternative,
                        onSelectAlternative = onSelectAlternative,
                    )
                    }
                    }
                }
            }
        },
            Modifier,
            placeSheet,
            MapChromeMetrics.sheetPeekHeight,
            // The peek is measured off this rather than taken from sheetPeekHeight, so a place
            // peeks at exactly its title through its action row whatever the font scale. A
            // selection with no header falls back to the fixed height.
            sheetHeader = {
                val panelState = rememberPlacePanelState(viewModel, savedPlacesViewModel, poiSection)
                val panelActions = rememberPanelActions()
                BottomSheetHeader(
                    panelState = panelState,
                    panelActions = panelActions,
                    selectedFeature = selectedFeature,
                    setSelectedFeature = onSelectFeature(),
                    inactiveNavigation = inactiveNavigation,
                    modifier = Modifier.padding(horizontal = Spacing.lg).padding(top = Spacing.sm),
                )
            },
            // The selection, the route-type, the POI tab AND the enrichment
            // identity: each names a different content height. The tab because
            // Details content teaches the scaffold a low ceiling that would
            // trap the taller Reviews list; the enrichment signature because
            // late-arriving reviews/photos grow the content after measurement.
            // Coarse (counts/presence, not the lists) so progressive streaming
            // settles the key instead of resetting it on every partial. Wide
            // layout has no sheet (MapSidePanel) and needs no key.
            contentKey = listOf(selectedFeature, selectedRouteType, poiSection, poiEnrichmentKey),
        ) { _ ->
            MapContentBox(Modifier.fillMaxSize())
        }
    }
}

/** Panel actions binding the sheet-stack setters for this host. */
@androidx.compose.runtime.Composable
internal fun MapPageScope.rememberPanelActions(): PlacePanelActions {
    val feature = selectedFeature
    return remember(feature, backStack) {
        object : PlacePanelActions {
            override fun setPoiSection(section: com.vayunmathur.maps.data.google.PoiSection) {
                onPoiSection(section)
            }
            override fun addSaved() {
                (feature as? SpecificFeature.RoutableFeature)?.let { savedPlacesViewModel.addSaved(it) }
            }
            override fun removeSaved(place: com.vayunmathur.maps.data.SavedPlace) {
                savedPlacesViewModel.removeSaved(place)
            }
            override fun openNearestStop(lat: Double, lon: Double) {
                pushDepartures(lat, lon, null)
            }
        }
    }
}

/** Interpret a header/content selection callback as a stack transition. */
internal fun MapPageScope.onSelectFeature(): (SpecificFeature?) -> Unit = { feature ->
    when {
        feature == null -> backStack.popSheetRoute()
        feature is SpecificFeature.Route -> {
            val dest = feature.waypoints.lastOrNull()
            if (dest != null) backStack.mutateSheetStack { directionsTo(dest) } else backStack.mutateSheetStack { selectFeature(feature) }
        }
        else -> backStack.mutateSheetStack { selectFeature(feature) }
    }
}

/**
 * The bottom inset a maps sheet owns, in one count: navigation-bar
 * clearance plus design padding. The shared sheet scaffold counts the
 * navigation bar once in its sheet height and pads nothing inside, so
 * scrollable sheet content puts this total in its contentPadding.bottom
 * (revealed only at the end of the scroll) and fixed sheet content ends
 * with it as bottom padding.
 */
@Composable
internal fun mapsSheetBottomPadding(design: Dp): Dp =
    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + design
