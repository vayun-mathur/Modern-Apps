package com.vayunmathur.findfamily.ui

// FIXTURE RELATIVE-TIME EXCEPTION: timestamps are seeded relative to the wall clock the code under test reads internally, so the fresh/expired/relative-time branch under test keeps its meaning; a fixed past instant would silently change that branch.

import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.platform.FamilyListActions
import com.vayunmathur.findfamily.platform.FamilyListUiState
import com.vayunmathur.findfamily.platform.MainPageActions
import com.vayunmathur.findfamily.platform.MainPageUiState
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.FreeHeightSheetState
import com.vayunmathur.library.ui.rememberFreeHeightSheetState
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.OverlayPage
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.library.util.rememberOverlayLoadingNavBackStack
import kotlin.time.Clock
import org.junit.Rule
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The route-level regression the bottom-sheet loss family never had:
 * `Route.PersonSheet` as an [OverlayPage] over the one persistent
 * [MainPageContent] host.
 *
 * The host is composed through the real [MainNavigation] graph with the
 * same entry shapes as `Navigation.kt` (host entry renders the page,
 * person entry renders only panel content), a counting fake in the map
 * slot, and the real hoisted sheet state. Pushing and popping the overlay
 * must swap only the sheet's content: the map slot composes exactly once,
 * never disposes, and the very same sheet state object stays at its peek
 * with the person content, then the family list again after the pop.
 */
@RunWith(AndroidJUnit4::class)
class OverlayRouteHostTest {

    @get:Rule
    val rule = createComposeRule()

    private fun user(id: Long, name: String) = User(
        name = name,
        photo = null,
        locationName = "Home",
        sendingEnabled = true,
        requestStatus = RequestStatus.MUTUAL_CONNECTION,
        lastLocationChangeTime = Clock.System.now(),
        id = id,
    )

    @Test
    fun personOverlayKeepsSingleHostMapAndSheetState() {
        var mapEntries = 0
        var mapDisposes = 0
        var mapInstances = 0
        var capturedSheetState: FreeHeightSheetState? = null
        var backStack: NavBackStack<Route>? = null

        rule.setContent {
            val stack = rememberNavBackStack<Route>(Route.MainPage)
            backStack = stack
            val sheetState = rememberFreeHeightSheetState()
            capturedSheetState = sheetState
            val state = MainPageUiState(
                familyList = FamilyListUiState(connectedUsers = listOf(user(1L, "Ann"))),
            )
            DynamicTheme {
                MainNavigation(backStack = stack) {
                    entry<Route.MainPage> {
                        MainPageContent(
                            state = state,
                            familyActions = FamilyListActions.Noop,
                            actions = MainPageActions.Noop,
                            sheetState = sheetState,
                            map = {
                                DisposableEffect(Unit) {
                                    mapEntries++
                                    onDispose { mapDisposes++ }
                                }
                                val instance = remember { ++mapInstances }
                                Text("MAP-SLOT-$instance")
                            },
                        )
                    }
                    entry<Route.PersonSheet>(metadata = OverlayPage()) {
                        Text("PERSON-PANEL ${it.userId}")
                    }
                    entry<Route.WaypointSheet>(metadata = OverlayPage()) {
                        Text("WAYPOINT-PANEL ${it.waypointId}")
                    }
                }
            }
        }
        rule.waitForIdle()

        // Host alone: family list in the sheet, map composed once, sheet at peek.
        rule.onNodeWithText("MAP-SLOT-1").assertIsDisplayed()
        rule.onNodeWithText("Ann").assertIsDisplayed()
        assertEquals(1, mapEntries)
        val sheetBefore = capturedSheetState
        assertTrue(sheetBefore != null && sheetBefore.liftPx > 0f, "sheet must rest at its peek, lift=${sheetBefore?.liftPx}")
        val liftBefore = sheetBefore!!.liftPx

        // Push the person overlay: panel content arrives in the same sheet.
        rule.runOnIdle { backStack!!.add(Route.PersonSheet(1L)) }
        rule.waitForIdle()
        rule.onNodeWithText("PERSON-PANEL 1").assertIsDisplayed()
        rule.onNodeWithText("MAP-SLOT-1").assertIsDisplayed()
        assertEquals(1, mapEntries, "map slot must compose exactly once across the overlay push")
        assertEquals(0, mapDisposes, "map slot must not dispose across the overlay push")
        assertSame(sheetBefore, capturedSheetState, "the sheet state object must be the same instance")
        assertEquals(liftBefore, capturedSheetState!!.liftPx, 1f, "sheet must stay at its peek across the overlay push")
        assertEquals(
            0,
            rule.onAllNodesWithText("Ann").fetchSemanticsNodes().size,
            "family list is replaced in the panel, not stacked over it",
        )

        // Replace with the waypoint overlay in the same slot (pushOrReplace shape).
        rule.runOnIdle {
            backStack!!.pushOrReplace(Route.WaypointSheet(5L)) {
                it is Route.PersonSheet || it is Route.WaypointSheet
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("WAYPOINT-PANEL 5").assertIsDisplayed()
        assertEquals(1, mapEntries)
        assertSame(sheetBefore, capturedSheetState)

        // Pop: the panel returns to the family list, host and sheet untouched.
        rule.runOnIdle { backStack!!.pop() }
        rule.waitForIdle()
        rule.onNodeWithText("Ann").assertIsDisplayed()
        rule.onNodeWithText("MAP-SLOT-1").assertIsDisplayed()
        assertEquals(1, mapEntries, "map slot must compose exactly once across the overlay pop")
        assertEquals(0, mapDisposes, "map slot must not dispose across the overlay pop")
        assertSame(sheetBefore, capturedSheetState, "the sheet state object must survive the pop")
        assertEquals(liftBefore, capturedSheetState!!.liftPx, 1f, "sheet must still rest at its peek after the pop")
    }

    @Test
    fun loadingOverlayKeepsMapMountedAndHidesEmptyPromptUntilReady() {
        var mapEntries = 0
        var mapDisposes = 0
        var ready by mutableStateOf(false)
        var capturedSheetState: FreeHeightSheetState? = null

        rule.setContent {
            val stack = rememberOverlayLoadingNavBackStack<Route>(
                host = Route.MainPage,
                loading = Route.Loading,
                ready = ready,
            )
            val sheetState = rememberFreeHeightSheetState()
            capturedSheetState = sheetState
            val state = MainPageUiState(
                isLoading = stack.backStack.lastOrNull() is Route.Loading,
                familyList = FamilyListUiState(),
            )
            DynamicTheme {
                MainNavigation(backStack = stack) {
                    entry<Route.MainPage> {
                        MainPageContent(
                            state = state,
                            familyActions = FamilyListActions.Noop,
                            actions = MainPageActions.Noop,
                            sheetState = sheetState,
                            map = {
                                DisposableEffect(Unit) {
                                    mapEntries++
                                    onDispose { mapDisposes++ }
                                }
                                Text("LIVE-MAP")
                            },
                        )
                    }
                    entry<Route.Loading>(metadata = OverlayPage()) {
                        FindFamilyLoadingSheet()
                    }
                }
            }
        }
        rule.waitForIdle()

        // While loading: live map stays mounted, empty-state text is hidden.
        rule.onNodeWithText("LIVE-MAP").assertIsDisplayed()
        assertEquals(1, mapEntries)
        assertEquals(0, rule.onAllNodesWithText("No family yet", substring = true).fetchSemanticsNodes().size)
        val sheetBefore = capturedSheetState

        // Once ready flips true: loading overlay dismisses and reveals empty family list without remounting map.
        rule.runOnIdle { ready = true }
        rule.waitForIdle()
        rule.onNodeWithText("LIVE-MAP").assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText("No family yet", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals(1, mapEntries, "map must stay mounted across loading dismissal")
        assertEquals(0, mapDisposes, "map must not dispose across loading dismissal")
        assertSame(sheetBefore, capturedSheetState)
    }
}
