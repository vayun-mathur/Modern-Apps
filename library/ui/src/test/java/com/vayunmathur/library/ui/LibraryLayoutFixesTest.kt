package com.vayunmathur.library.ui

import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.util.LocalHostOwnsBottomInsets
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The shared-library layout fixes: inset-ownership publication in the
 * swipe host, FAB clearance in the list scaffolds, and the free-height
 * sheet's IME shrinkage math. Expanded-width tabbed-pager ownership
 * lives in [ExpandedTabbedPagerOwnershipTest] (it needs a wide window).
 */
@RunWith(RobolectricTestRunner::class)
class LibraryLayoutFixesTest {

    @get:Rule val rule = createComposeRule()

    private object Parent : NavKey
    private object First : NavKey
    private object Second : NavKey

    // ---- SwipeRouteHost ownership (L-UI-3) ----

    @Test fun swipeHostPublishesOwnershipWhenBottomBarRenders() {
        var owns = false
        var probed = false
        val stack = NavBackStack(arrayOf<NavKey>(Parent, First))
        rule.setContent {
            SwipeRouteHost(
                backStack = stack,
                tabs = listOf(RouteTab(First, "First"), RouteTab(Second, "Second")),
                bottomBar = { Text("Bottom bar") },
            ) {
                owns = LocalHostOwnsBottomInsets.current
                probed = true
                Text("Page")
            }
        }
        rule.onNodeWithText("Page").assertIsDisplayed()
        rule.waitForIdle()
        assertTrue(probed)
        assertTrue(owns, "rendered bottom bar must publish host ownership")
    }

    @Test fun swipeHostPublishesNothingWithoutBottomBar() {
        var owns = true
        val stack = NavBackStack(arrayOf<NavKey>(Parent, First))
        rule.setContent {
            SwipeRouteHost(
                backStack = stack,
                tabs = listOf(RouteTab(First, "First"), RouteTab(Second, "Second")),
            ) {
                owns = LocalHostOwnsBottomInsets.current
                Text("Page")
            }
        }
        rule.onNodeWithText("Page").assertIsDisplayed()
        rule.waitForIdle()
        assertFalse(owns, "no bottom bar: hosted screens keep owning the IME")
    }

    @Test fun swipeHostForcedOwnershipPublishesBeforeBarMeasures() {
        var owns = false
        val stack = NavBackStack(arrayOf<NavKey>(Parent, First))
        rule.setContent {
            SwipeRouteHost(
                backStack = stack,
                tabs = listOf(RouteTab(First, "First"), RouteTab(Second, "Second")),
                bottomBarOwnsInsets = true,
            ) {
                owns = LocalHostOwnsBottomInsets.current
                Text("Page")
            }
        }
        rule.onNodeWithText("Page").assertIsDisplayed()
        assertTrue(owns)
    }

    @Test fun swipeHostPreservesOuterOwnership() {
        var owns = false
        val stack = NavBackStack(arrayOf<NavKey>(Parent, First))
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                LocalHostOwnsBottomInsets provides true,
            ) {
                SwipeRouteHost(
                    backStack = stack,
                    tabs = listOf(RouteTab(First, "First"), RouteTab(Second, "Second")),
                ) {
                    owns = LocalHostOwnsBottomInsets.current
                    Text("Page")
                }
            }
        }
        rule.onNodeWithText("Page").assertIsDisplayed()
        assertTrue(owns, "an outer host's ownership must survive this host")
    }

    // ---- LazyListScaffold FAB clearance ----

    @Test fun listBottomPaddingAddsClearanceOnlyWithFab() {
        assertEquals(20.dp, listBottomPadding(20.dp, hasFab = false))
        assertEquals(20.dp + FabClearance, listBottomPadding(20.dp, hasFab = true))
        assertEquals(88.dp, FabClearance)
    }

    @Test fun lazyListScaffoldAddsFabClearanceWhenFabRenders() {
        var density = 1f
        rule.setContent {
            density = LocalDensity.current.density
            val state = rememberLazyListState()
            LazyListScaffold(
                title = "Feed",
                state = state,
                floatingActionButton = { FloatingActionButton(onClick = {}) { Text("+") } },
            ) {
                items(30) { Text("Row $it") }
            }
            // Stash the state where the assertion below can read its layout.
            fabState = state
        }
        rule.onNodeWithText("Row 0").assertIsDisplayed()
        rule.waitForIdle()
        val expectedPx = (88 * density).toInt()
        assertEquals(
            expectedPx, fabState!!.layoutInfo.afterContentPadding,
            "FAB clearance must be in the list's after-content padding",
        )
    }

    @Test fun lazyListScaffoldHasNoFabClearanceWithoutFab() {
        rule.setContent {
            val state = rememberLazyListState()
            LazyListScaffold(title = "Feed", state = state) {
                items(30) { Text("Row $it") }
            }
            fabState = state
        }
        rule.onNodeWithText("Row 0").assertIsDisplayed()
        rule.waitForIdle()
        assertEquals(0, fabState!!.layoutInfo.afterContentPadding)
    }

    @Test fun lazyListScaffoldClearanceFollowsStateGatedFab() {
        var showFab by mutableStateOf(false)
        var density = 1f
        rule.setContent {
            density = LocalDensity.current.density
            val state = rememberLazyListState()
            LazyListScaffold(
                title = "Feed",
                state = state,
                floatingActionButton = {
                    if (showFab) FloatingActionButton(onClick = {}) { Text("+") }
                },
            ) {
                items(30) { Text("Row $it") }
            }
            fabState = state
        }
        rule.waitForIdle()
        assertEquals(0, fabState!!.layoutInfo.afterContentPadding)
        rule.runOnIdle { showFab = true }
        rule.waitForIdle()
        assertEquals((88 * density).toInt(), fabState!!.layoutInfo.afterContentPadding)
    }

    // ---- FreeHeightBottomSheet IME union (L-UI-5) ----

    @Test fun freeHeightAvailableShrinksByImeAboveNavBar() {
        // No keyboard: exactly the old container-minus-status-bar room.
        assertEquals(900, freeHeightAvailablePx(1000, 100, navBarPx = 50, imePx = 0))
        // Keyboard taller than the nav bar: room shrinks by the difference only.
        assertEquals(600, freeHeightAvailablePx(1000, 100, navBarPx = 50, imePx = 350))
        // Keyboard at/below the nav bar it covers: no double subtraction.
        assertEquals(900, freeHeightAvailablePx(1000, 100, navBarPx = 50, imePx = 50))
        assertEquals(900, freeHeightAvailablePx(1000, 100, navBarPx = 50, imePx = 30))
        // Never negative, however tall the keyboard claims to be.
        assertEquals(0, freeHeightAvailablePx(400, 100, navBarPx = 50, imePx = 900))
    }

    private companion object {
        var fabState: androidx.compose.foundation.lazy.LazyListState? = null
    }
}

/**
 * Expanded-width [TabbedPagerScaffold] ownership (L-UI-2): on a wide
 * window the tabs move to a rail and only the leading bottom bar stays
 * at the bottom — when that bar renders, the pager/content must publish
 * `LocalHostOwnsBottomInsets` exactly as the compact branches do.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1000dp-h1400dp")
class ExpandedTabbedPagerOwnershipTest {

    @get:Rule val rule = createComposeRule()

    private object First : NavKey
    private object Second : NavKey

    @Test fun pagerExpandedPublishesOwnershipWhenLeadingBarRenders() {
        var owns = false
        rule.setContent {
            TabbedPagerScaffold(
                tabs = listOf(
                    PagerTab("First", content = {
                        owns = LocalHostOwnsBottomInsets.current
                        Text("Page one")
                    }),
                    PagerTab("Second", content = { Text("Page two") }),
                ),
                leadingBottomBar = { Text("now-playing") },
            )
        }
        rule.onNodeWithText("Page one").assertIsDisplayed()
        rule.waitForIdle()
        assertTrue(owns, "expanded pager must publish ownership when its bottom bar renders")
    }

    @Test fun pagerExpandedPublishesNothingWhenLeadingBarEmpty() {
        var owns = true
        rule.setContent {
            TabbedPagerScaffold(
                tabs = listOf(
                    PagerTab("First", content = {
                        owns = LocalHostOwnsBottomInsets.current
                        Text("Page one")
                    }),
                    PagerTab("Second", content = { Text("Page two") }),
                ),
            )
        }
        rule.onNodeWithText("Page one").assertIsDisplayed()
        rule.waitForIdle()
        assertFalse(owns, "no bottom bar: pages keep owning the IME")
    }

    @Test fun routeExpandedPublishesOwnershipWhenLeadingBarRenders() {
        var owns = false
        val stack = NavBackStack(arrayOf<NavKey>(First))
        rule.setContent {
            TabbedPagerScaffold(
                backStack = stack,
                tabs = listOf(RouteTab(First, "First"), RouteTab(Second, "Second")),
                leadingBottomBar = { Text("now-playing") },
            ) {
                owns = LocalHostOwnsBottomInsets.current
                Text("Page one")
            }
        }
        rule.onNodeWithText("Page one").assertIsDisplayed()
        rule.waitForIdle()
        assertTrue(owns, "route-backed expanded host must publish ownership")
    }

    @Test fun routeExpandedPublishesNothingWhenLeadingBarEmpty() {
        var owns = true
        val stack = NavBackStack(arrayOf<NavKey>(First))
        rule.setContent {
            TabbedPagerScaffold(
                backStack = stack,
                tabs = listOf(RouteTab(First, "First"), RouteTab(Second, "Second")),
            ) {
                owns = LocalHostOwnsBottomInsets.current
                Text("Page one")
            }
        }
        rule.onNodeWithText("Page one").assertIsDisplayed()
        rule.waitForIdle()
        assertFalse(owns)
    }
}
