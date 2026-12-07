package com.vayunmathur.library.util

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.navigation3.runtime.NavEntry
import kotlinx.serialization.Serializable
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** OverlayPage route kind: scene calculation, host-slot delivery, back-stack behaviour. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class NavigationOverlayTest {

    @get:Rule val rule = createComposeRule()

    @Serializable data class Host(val route: String = "host") : NavKey
    @Serializable data class Panel(val id: Long) : NavKey
    @Serializable data class Plain(val route: String) : NavKey

    private inline fun <reified T : NavKey> entryOf(key: NavKey, metadata: Map<String, Any> = emptyMap()): NavEntry<NavKey> {
        val scope = EntryProviderScope<NavKey>(key)
        // Reuse the production entry DSL so metadata/contentKey match MainNavigation exactly.
        with(scope) {
            entry<T>(metadata = metadata) { Text("entry") }
        }
        return scope.result!!
    }

    // ---- metadata ----

    @Test fun overlayPageMetadataIsMarkedAndCrossfades() {
        val metadata = OverlayPage()
        assertTrue(isOverlayMetadata(metadata))
        assertEquals(NavMotion.Sibling, metadata[NAV_MOTION_KEY])
        assertFalse(isOverlayMetadata(DetailPage()))
        assertFalse(isOverlayMetadata(null))
        assertFalse(isOverlayMetadata(emptyMap()))
    }

    // ---- scene calculation (pure) ----

    @Test fun overlaySceneContainsOverlayEntryOverHost() {
        val host = entryOf<Host>(Host())
        val panel = entryOf<Panel>(Panel(7L), OverlayPage())
        val scene = overlaySceneFor(listOf(host, panel))
        assertNotNull(scene)
        assertEquals(listOf(host, panel), scene.entries, "overlay scene holds host and overlay in one scene")
        assertEquals(listOf(host), scene.overlaidEntries, "host stays composed underneath")
        assertEquals(listOf(host), scene.previousEntries)
        assertEquals(host.contentKey, scene.key, "scene key is the host key so the host does not transition")
    }

    @Test fun plainTopReturnsNullSoNextStrategyDecides() {
        val host = entryOf<Host>(Host())
        val plain = entryOf<Plain>(Plain("detail"))
        val scene = overlaySceneFor(listOf(host, plain))
        assertNull(scene, "a plain destination is not an overlay scene")
    }

    @Test fun plainDetailOnTopOfOverlayReplacesStack() {
        val host = entryOf<Host>(Host())
        val panel = entryOf<Panel>(Panel(1L), OverlayPage())
        val plain = entryOf<Plain>(Plain("detail"))
        // Top is plain: the overlay strategy stands down, so the plain
        // scene (single-pane/list-detail) replaces the whole rendering.
        val scene = overlaySceneFor(listOf(host, panel, plain))
        assertNull(scene)
    }

    @Test fun stackedOverlaysPeelOneAtATime() {
        val host = entryOf<Host>(Host())
        val first = entryOf<Panel>(Panel(1L), OverlayPage())
        val second = entryOf<Panel>(Panel(2L), OverlayPage())
        val scene = overlaySceneFor(listOf(host, first, second))
        assertNotNull(scene)
        assertEquals(listOf(host, first, second), scene.entries, "host plus both overlays in one scene; only the topmost publishes")
        assertEquals(listOf(host, first), scene.overlaidEntries)
    }

    @Test fun emptyEntriesReturnNull() {
        assertNull(overlaySceneFor<NavKey>(emptyList()))
    }

    // ---- composed behaviour via MainNavigation ----

    @Test fun overlayDeliversContentIntoHostSlotAndHostComposesOnce() {
        var hostEntries = 0
        var hostDisposes = 0
        val stack = NavBackStack<NavKey>(arrayOf(Host()))
        rule.setContent {
            MaterialTheme {
                MainNavigation(backStack = stack) {
                    entry<Host> {
                        DisposableEffect(Unit) {
                            hostEntries++
                            onDispose { hostDisposes++ }
                        }
                        Column {
                            Text("HOST-MAP")
                            OverlayHostSlot { Text("FAMILY-LIST") }
                        }
                    }
                    entry<Panel>(metadata = OverlayPage()) {
                        Text("PERSON-PANEL ${it.id}")
                    }
                    entry<Plain> { Text("PLAIN ${it.route}") }
                }
            }
        }
        rule.onNodeWithText("HOST-MAP").assertIsDisplayed()
        rule.onNodeWithText("FAMILY-LIST").assertIsDisplayed()
        assertEquals(1, hostEntries)

        rule.runOnIdle { stack.add(Panel(7L)) }
        rule.waitForIdle()
        // Panel content now renders inside the host's slot; the host map
        // above it never left composition.
        rule.onNodeWithText("PERSON-PANEL 7").assertIsDisplayed()
        rule.onNodeWithText("HOST-MAP").assertIsDisplayed()
        assertEquals(1, hostEntries, "host must not be recreated by pushing an overlay")
        assertEquals(0, hostDisposes)

        // A second overlay replaces the first in the same slot (pushOrReplace shape).
        rule.runOnIdle { stack.pushOrReplace(Panel(8L)) }
        rule.waitForIdle()
        rule.onNodeWithText("PERSON-PANEL 8").assertIsDisplayed()
        assertEquals(1, hostEntries)

        // Back (pop) returns the slot to its fallback; host still composed once.
        rule.runOnIdle { stack.pop() }
        rule.waitForIdle()
        rule.onNodeWithText("FAMILY-LIST").assertIsDisplayed()
        rule.onNodeWithText("HOST-MAP").assertIsDisplayed()
        assertEquals(1, hostEntries, "host must not be recreated by popping an overlay")
        assertEquals(0, hostDisposes)
    }

    @Test fun plainDetailOnTopOfOverlayReplacesRenderingThenBackRestoresOverlay() {
        val stack = NavBackStack<NavKey>(arrayOf(Host(), Panel(3L)))
        rule.setContent {
            MaterialTheme {
                MainNavigation(backStack = stack) {
                    entry<Host> {
                        Column {
                            Text("HOST-MAP")
                            OverlayHostSlot { Text("FAMILY-LIST") }
                        }
                    }
                    entry<Panel>(metadata = OverlayPage()) { Text("PERSON-PANEL ${it.id}") }
                    entry<Plain> { Text("PLAIN ${it.route}") }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("PERSON-PANEL 3").assertIsDisplayed()

        rule.runOnIdle { stack.add(Plain("detail")) }
        rule.waitForIdle()
        rule.onNodeWithText("PLAIN detail").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("PERSON-PANEL 3").fetchSemanticsNodes().size, "plain detail replaces the overlay rendering")

        rule.runOnIdle { stack.pop() }
        rule.waitForIdle()
        rule.onNodeWithText("PERSON-PANEL 3").assertIsDisplayed()
        rule.onNodeWithText("HOST-MAP").assertIsDisplayed()
    }

    @Test fun overlayWithoutHostSlotRendersBottomPanelFallback() {
        val stack = NavBackStack<NavKey>(arrayOf(Plain("home"), Panel(5L)))
        rule.setContent {
            MaterialTheme {
                MainNavigation(backStack = stack) {
                    entry<Plain> { Text("PLAIN ${it.route}") }
                    entry<Panel>(metadata = OverlayPage()) { Text("PERSON-PANEL ${it.id}") }
                }
            }
        }
        rule.waitForIdle()
        // No OverlayHostSlot under this overlay: the scene's own bottom
        // panel renders the entry, over the still-composed host beneath.
        rule.onNodeWithText("PERSON-PANEL 5").assertIsDisplayed()
        rule.onNodeWithText("PLAIN home").assertIsDisplayed()
    }

}
