package com.vayunmathur.photos.ui

import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.photos.Route
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Input routing for the persistent basemap host (see [photosMapInputGate]):
 * the host behind the NavDisplay receives pan gestures only while the Map
 * route is on top. While another route covers it, a drag that the covering
 * scene leaves unconsumed (here: a plain scene with no scaffold of its own
 * to absorb it) must be swallowed by the gate, never pan the hidden map.
 *
 * Regression shape behind this test: the Map route used to be a
 * transparent AppScaffold over the host, and the scaffold's full-size
 * Surface absorbed every gesture (0 pans reached the host in a bisect
 * probe; a plain scene let 13 through). MapPage is now a scaffold-free
 * overlay, and this test pins the remaining half of the contract — the
 * gate — against the production modifier Navigation.kt applies.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhotosMapInputRoutingTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun mapReceivesGesturesOnlyWhileMapRouteIsOnTop() {
        var pans = 0
        var backStack: NavBackStack<Route>? = null

        rule.setContent {
            val stack = rememberNavBackStack<Route>(Route.Gallery)
            backStack = stack
            val topRoute = stack.backStack.lastOrNull()
            DynamicTheme {
                Box(Modifier.fillMaxSize()) {
                    // The persistent host slot with the production gate.
                    Box(
                        Modifier
                            .fillMaxSize()
                            .photosMapInputGate(active = topRoute is Route.Map)
                            .pointerInput(Unit) {
                                detectTransformGestures { _, pan, _, _ ->
                                    if (pan.x != 0f) pans++
                                }
                            },
                    )
                    MainNavigation(backStack = stack, containerColor = Color.Transparent) {
                        entry<Route.Gallery>(metadata = SiblingPage()) { Text("GALLERY") }
                        entry<Route.Map>(metadata = SiblingPage()) { Text("MAP-OVERLAY") }
                    }
                }
            }
        }
        rule.waitForIdle()

        // Covered (Gallery on top, Map never opened is irrelevant here —
        // the host slot stands in for the ever-opened host): no pan leaks.
        rule.onRoot().performTouchInput { swipeLeft() }
        rule.waitForIdle()
        assertEquals(0, pans, "covered map must not receive pan gestures")

        // Map on top: the same swipe reaches the host.
        rule.runOnIdle { backStack!!.add(Route.Map) }
        rule.waitForIdle()
        rule.onRoot().performTouchInput { swipeLeft() }
        rule.waitForIdle()
        assertTrue(pans > 0, "map must receive pan gestures while Map is on top")

        // Covered again: routing closes with the route.
        rule.runOnIdle { backStack!!.pop() }
        rule.waitForIdle()
        val pansWhenCoveredAgain = pans
        rule.onRoot().performTouchInput { swipeLeft() }
        rule.waitForIdle()
        assertEquals(pansWhenCoveredAgain, pans, "map must stop receiving gestures once covered again")
    }
}
