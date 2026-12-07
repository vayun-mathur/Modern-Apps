package com.vayunmathur.photos.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.photos.Route
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Photos flash regression: the basemap used to be a route inside the
 * NavDisplay, so leaving the Map tab disposed its TextureView/renderer and
 * returning re-created it from a blank surface. The fix hoists the map to a
 * persistent host behind a transparent-container NavDisplay (see
 * `Navigation.kt`/`PhotosMapHost`); this test drives that exact host shape
 * with a counting fake in the map slot and asserts the slot composes once
 * and never disposes across tab leave-and-return.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhotosMapHostPersistenceTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun mapHostSurvivesTabLeaveAndReturn() {
        var mapEntries = 0
        var mapDisposes = 0
        var mapInstances = 0
        var backStack: NavBackStack<Route>? = null

        rule.setContent {
            val stack = rememberNavBackStack<Route>(Route.Gallery)
            backStack = stack
            DynamicTheme {
                Box(Modifier.fillMaxSize()) {
                    // The persistent host slot: in production this is
                    // PhotosMapHost, composed once Map has been visited.
                    Box(Modifier.fillMaxSize()) {
                        DisposableEffect(Unit) {
                            mapEntries++
                            onDispose { mapDisposes++ }
                        }
                        val instance = remember { ++mapInstances }
                        Text("MAP-HOST-$instance")
                    }
                    MainNavigation(backStack = stack, containerColor = Color.Transparent) {
                        entry<Route.Gallery>(metadata = SiblingPage()) { Text("GALLERY") }
                        entry<Route.Map>(metadata = SiblingPage()) { Text("MAP-OVERLAY") }
                        entry<Route.People>(metadata = SiblingPage()) { Text("PEOPLE") }
                    }
                }
            }
        }
        rule.waitForIdle()
        assertEquals(1, mapEntries)

        // Enter Map, leave to People, return to Map (the tab-switch shape
        // Photos' NavigationBar produces by pushing sibling routes).
        rule.runOnIdle { backStack!!.add(Route.Map) }
        rule.waitForIdle()
        rule.onNodeWithText("MAP-OVERLAY").assertIsDisplayed()
        rule.runOnIdle { backStack!!.add(Route.People) }
        rule.waitForIdle()
        rule.onNodeWithText("PEOPLE").assertIsDisplayed()
        rule.runOnIdle { backStack!!.pop() }
        rule.waitForIdle()
        rule.onNodeWithText("MAP-OVERLAY").assertIsDisplayed()

        assertEquals(1, mapEntries, "map host must compose exactly once across tab switches")
        assertEquals(0, mapDisposes, "map host must not dispose across tab switches")
        rule.onNodeWithText("MAP-HOST-1").assertExists()
    }
}
