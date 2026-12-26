package com.vayunmathur.maps.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.FreeHeightBottomSheetScaffold
import com.vayunmathur.library.ui.FreeHeightSheetState
import com.vayunmathur.library.ui.rememberFreeHeightSheetState
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.OverlayHostSlot
import com.vayunmathur.library.util.OverlayPage
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.maps.Route
import com.vayunmathur.maps.data.SpecificFeature
import com.vayunmathur.maps.domain.RouteService
import com.vayunmathur.maps.platform.PlacePanelActions
import com.vayunmathur.maps.platform.PlacePanelState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The route-level regression for the maps overlay port: [Route.PlaceSheet]
 * as an [OverlayPage] over the one persistent map host.
 *
 * The host is composed through the real [MainNavigation] graph with the
 * same entry shapes as `Navigation.kt` (host entry renders the map page's
 * sheet with an [OverlayHostSlot], the place entry renders only panel
 * content), a counting fake in the map slot, and the real hoisted sheet
 * state. Pushing and popping the overlay must swap only the sheet's
 * content: the map slot composes exactly once, never disposes, and the
 * very same sheet state object stays at its peek with the place panel,
 * then the browse fallback again after the pop. Before the port this
 * needed a second MapPage composition (Route.Navigating) or an internal
 * sheet stack; the map now stays a single host.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MapsOverlayRouteHostTest {

    @get:Rule
    val rule = createComposeRule()

    private val ferryBuilding = SpecificFeature.GenericPlace(
        name = "Ferry Building",
        phone = null,
        website = null,
        openingHours = null,
        position = GeoPoint(-122.3933, 37.7955),
    )

    @Test
    fun placeOverlayKeepsSingleHostMapAndSheetState() {
        var mapEntries = 0
        var mapDisposes = 0
        var mapInstances = 0
        var capturedSheetState: FreeHeightSheetState? = null
        var backStack: NavBackStack<Route>? = null

        rule.setContent {
            val stack = rememberNavBackStack<Route>(Route.MapPage)
            backStack = stack
            val sheetState = rememberFreeHeightSheetState()
            capturedSheetState = sheetState
            DynamicTheme {
                MainNavigation(backStack = stack) {
                    entry<Route.MapPage> {
                        FreeHeightBottomSheetScaffold(
                            state = sheetState,
                            sheetPeekHeight = 200.dp,
                            sheetContent = {
                                OverlayHostSlot {
                                    Text("BROWSE-PANEL")
                                }
                            },
                        ) { _ ->
                            Box(Modifier.fillMaxSize()) {
                                DisposableEffect(Unit) {
                                    mapEntries++
                                    onDispose { mapDisposes++ }
                                }
                                val instance = remember { ++mapInstances }
                                Text("MAP-SLOT-$instance")
                            }
                        }
                    }
                    entry<Route.PlaceSheet>(metadata = OverlayPage()) { route ->
                        // Marker first: the panel's own header (place name)
                        // is host-side chrome, so the entry's first visible
                        // row at the peek is this marker above the real panel.
                        Text("PLACE-PANEL")
                        BottomSheetContent(
                            panelState = PlacePanelState(),
                            panelActions = PlacePanelActions.Noop,
                            selectedFeature = route.feature,
                            route = null,
                            selectedRouteType = RouteService.TravelMode.DRIVE,
                            setSelectedRouteType = {},
                        )
                    }
                }
            }
        }
        rule.waitForIdle()

        // Host alone: browse fallback in the sheet, map composed once, sheet at peek.
        rule.onNodeWithText("MAP-SLOT-1").assertIsDisplayed()
        rule.onNodeWithText("BROWSE-PANEL").assertIsDisplayed()
        assertEquals(1, mapEntries)
        val sheetBefore = capturedSheetState
        assertTrue(
            sheetBefore != null && sheetBefore.liftPx > 0f,
            "sheet must rest at its peek, lift=${sheetBefore?.liftPx}",
        )
        val liftBefore = sheetBefore!!.liftPx

        // Push the place overlay: panel content arrives in the same sheet.
        rule.runOnIdle { backStack!!.add(Route.PlaceSheet(ferryBuilding)) }
        rule.waitForIdle()
        rule.onNodeWithText("PLACE-PANEL").assertIsDisplayed()
        rule.onNodeWithText("MAP-SLOT-1").assertIsDisplayed()
        assertEquals(1, mapEntries, "map slot must compose exactly once across the overlay push")
        assertEquals(0, mapDisposes, "map slot must not dispose across the overlay push")
        assertSame(sheetBefore, capturedSheetState, "the sheet state object must be the same instance")
        assertEquals(
            liftBefore,
            capturedSheetState!!.liftPx,
            1f,
            "sheet must stay at its peek across the overlay push",
        )
        assertEquals(
            0,
            rule.onAllNodesWithText("BROWSE-PANEL").fetchSemanticsNodes().size,
            "browse fallback is replaced in the panel, not stacked over it",
        )

        // Pop the overlay: the panel returns to the browse fallback, still
        // on the same host composition and sheet state.
        rule.runOnIdle { backStack!!.pop() }
        rule.waitForIdle()
        rule.onNodeWithText("BROWSE-PANEL").assertIsDisplayed()
        rule.onNodeWithText("MAP-SLOT-1").assertIsDisplayed()
        assertEquals(1, mapEntries, "map slot must compose exactly once across the overlay pop")
        assertEquals(0, mapDisposes, "map slot must not dispose across the overlay pop")
        assertSame(sheetBefore, capturedSheetState)
    }

    @Test
    fun routePlanOverPlaceSheetDoesNotCrashWithDuplicatePlaceSheetKey() {
        var mapEntries = 0
        var mapDisposes = 0
        var backStack: NavBackStack<Route>? = null

        rule.setContent {
            val stack = rememberNavBackStack<Route>(Route.MapPage)
            backStack = stack
            val sheetState = rememberFreeHeightSheetState()
            DynamicTheme {
                MainNavigation(backStack = stack) {
                    entry<Route.MapPage> {
                        FreeHeightBottomSheetScaffold(
                            state = sheetState,
                            sheetPeekHeight = 200.dp,
                            sheetContent = {
                                OverlayHostSlot {
                                    Text("BROWSE-PANEL")
                                }
                            },
                        ) { _ ->
                            Box(Modifier.fillMaxSize()) {
                                DisposableEffect(Unit) {
                                    mapEntries++
                                    onDispose { mapDisposes++ }
                                }
                                Text("MAP-HOST")
                            }
                        }
                    }
                    entry<Route.PlaceSheet>(metadata = OverlayPage()) { route ->
                        val label = (route.feature as? SpecificFeature.RoutableFeature)?.name ?: "unknown"
                        Text("PLACE:$label")
                    }
                    entry<Route.RoutePlanSheet>(metadata = OverlayPage()) { route ->
                        Text("ROUTE:${route.mode}:${route.waypoints.size}")
                    }
                    entry<Route.SearchSheet>(metadata = OverlayPage()) { route ->
                        Text("SEARCH:${route.waypointIndex}")
                    }
                }
            }
        }
        rule.waitForIdle()

        // Open PlaceSheet via sheet-stack mutation.
        rule.runOnIdle { backStack!!.mutateSheetStack { selectFeature(ferryBuilding) } }
        rule.waitForIdle()
        rule.onNodeWithText("PLACE:Ferry Building").assertIsDisplayed()

        // Directions pushes RoutePlanSheet over PlaceSheet — regression for the
        // duplicate SaveableStateProvider key crash on PlaceSheet.
        rule.runOnIdle { backStack!!.mutateSheetStack { directionsTo(ferryBuilding) } }
        rule.waitForIdle()
        rule.onNodeWithText("ROUTE:DRIVE:2").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("PLACE:Ferry Building").fetchSemanticsNodes().size)

        // Switch travel mode in place, then push SearchSheet for waypoint 0.
        rule.runOnIdle {
            backStack!!.setTopSheet(
                SheetRoute.RoutePlan(listOf(null, ferryBuilding), RouteService.TravelMode.TRANSIT),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("ROUTE:TRANSIT:2").assertIsDisplayed()

        rule.runOnIdle { backStack!!.pushSheet(SheetRoute.Search(waypointIndex = 0)) }
        rule.waitForIdle()
        rule.onNodeWithText("SEARCH:0").assertIsDisplayed()

        // Pop SearchSheet -> RoutePlanSheet -> PlaceSheet -> MapPage cleanly.
        rule.runOnIdle { backStack!!.pop() }
        rule.waitForIdle()
        rule.onNodeWithText("ROUTE:TRANSIT:2").assertIsDisplayed()

        rule.runOnIdle { backStack!!.pop() }
        rule.waitForIdle()
        rule.onNodeWithText("PLACE:Ferry Building").assertIsDisplayed()

        rule.runOnIdle { backStack!!.pop() }
        rule.waitForIdle()
        rule.onNodeWithText("BROWSE-PANEL").assertIsDisplayed()
        assertEquals(1, mapEntries)
        assertEquals(0, mapDisposes)
    }
}
