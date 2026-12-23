package com.vayunmathur.library.util

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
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

/** BackdropPage route kind: scene calculation, live backdrop preservation, stacking, dialogs, insets. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class NavigationBackdropTest {

    @get:Rule val rule = createComposeRule()

    @Serializable data class Base(val name: String) : NavKey
    @Serializable data class Sheet(val id: Long) : NavKey
    @Serializable data class Modal(val id: Long) : NavKey

    private inline fun <reified T : NavKey> entryOf(
        key: NavKey,
        metadata: Map<String, Any> = emptyMap(),
    ): NavEntry<NavKey> {
        val scope = EntryProviderScope<NavKey>(key)
        with(scope) {
            entry<T>(metadata = metadata) { Text("entry") }
        }
        return scope.result!!
    }

    // ---- metadata & pure scene calculation ----

    @Test fun backdropPageMetadataIsMarkedAndCrossfades() {
        val metadata = BackdropPage()
        assertTrue(isBackdropMetadata(metadata))
        assertEquals(NavMotion.Sibling, metadata[NAV_MOTION_KEY])
        assertFalse(isBackdropMetadata(DetailPage()))
        assertFalse(isBackdropMetadata(OverlayPage()))
        assertFalse(isBackdropMetadata(null))
    }

    @Test fun backdropSceneKeepsBaseEntryOverlaidAndPeelsOneOnBack() {
        val base = entryOf<Base>(Base("home"))
        val sheet = entryOf<Sheet>(Sheet(1L), BackdropPage())
        val scene = backdropSceneFor(listOf(base, sheet))
        assertNotNull(scene)
        assertEquals(listOf(sheet), scene.entries)
        assertEquals(listOf(base), scene.overlaidEntries)
        assertEquals(listOf(base), scene.previousEntries)
        assertEquals(sheet.contentKey, scene.key)
    }

    @Test fun stackedBackdropsSkipEarlierBackdropsInOverlaidEntriesWhilePreservingBackStep() {
        val base = entryOf<Base>(Base("home"))
        val first = entryOf<Sheet>(Sheet(1L), BackdropPage())
        val second = entryOf<Sheet>(Sheet(2L), BackdropPage())
        val scene = backdropSceneFor(listOf(base, first, second))
        assertNotNull(scene)
        assertEquals(listOf(second), scene.entries)
        assertEquals(listOf(base), scene.overlaidEntries, "only non-backdrop base stays mounted underneath")
        assertEquals(listOf(base, first), scene.previousEntries, "back still steps from second to first")
    }

    @Test fun soleBackdropEntryReturnsNullForSinglePaneFallback() {
        val sheet = entryOf<Sheet>(Sheet(1L), BackdropPage())
        assertNull(backdropSceneFor(listOf(sheet)))
        assertNull(backdropSceneFor(listOf(sheet, entryOf<Sheet>(Sheet(2L), BackdropPage()))))
        assertNull(backdropSceneFor<NavKey>(emptyList()))
    }

    @Test fun plainDestinationOnTopOfBackdropReturnsNull() {
        val base = entryOf<Base>(Base("home"))
        val sheet = entryOf<Sheet>(Sheet(1L), BackdropPage())
        val detail = entryOf<Base>(Base("channel"))
        assertNull(backdropSceneFor(listOf(base, sheet, detail)))
    }

    // ---- composed behaviour via MainNavigation ----

    @Test fun backdropKeepsUnderlyingScreenComposedOnceAcrossPushAndPop() {
        var homeEntries = 0
        var homeDisposes = 0
        val stack = NavBackStack<NavKey>(arrayOf(Base("home")))
        rule.setContent {
            MaterialTheme {
                MainNavigation(backStack = stack) {
                    entry<Base> {
                        DisposableEffect(it.name) {
                            homeEntries++
                            onDispose { homeDisposes++ }
                        }
                        Text("BASE ${it.name}")
                    }
                    entry<Sheet>(metadata = BackdropPage()) {
                        Text("SHEET ${it.id}")
                    }
                }
            }
        }
        rule.onNodeWithText("BASE home").assertIsDisplayed()
        assertEquals(1, homeEntries)

        rule.runOnIdle { stack.add(Sheet(1L)) }
        rule.waitForIdle()
        rule.onNodeWithText("BASE home").assertIsDisplayed()
        rule.onNodeWithText("SHEET 1").assertIsDisplayed()
        assertEquals(1, homeEntries, "pushing a BackdropPage must not recreate the base screen")
        assertEquals(0, homeDisposes)

        rule.runOnIdle { stack.pop() }
        rule.waitForIdle()
        rule.onNodeWithText("BASE home").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("SHEET 1").fetchSemanticsNodes().size)
        assertEquals(1, homeEntries, "popping a BackdropPage must not recreate the base screen")
        assertEquals(0, homeDisposes)
    }

    @Test fun stackedBackdropsMountOnlyTopBackdropOverBaseScreen() {
        val activeSheets = mutableSetOf<Long>()
        val stack = NavBackStack<NavKey>(arrayOf(Base("channel"), Sheet(1L)))
        rule.setContent {
            MaterialTheme {
                MainNavigation(backStack = stack) {
                    entry<Base> { Text("BASE ${it.name}") }
                    entry<Sheet>(metadata = BackdropPage()) {
                        DisposableEffect(it.id) {
                            activeSheets.add(it.id)
                            onDispose { activeSheets.remove(it.id) }
                        }
                        Text("SHEET ${it.id}")
                    }
                }
            }
        }
        rule.waitForIdle()
        assertEquals(setOf(1L), activeSheets)
        rule.onNodeWithText("BASE channel").assertIsDisplayed()
        rule.onNodeWithText("SHEET 1").assertIsDisplayed()

        rule.runOnIdle { stack.add(Sheet(2L)) }
        rule.waitForIdle()
        assertEquals(setOf(2L), activeSheets, "stacked backdrops must not mount two sheets simultaneously")
        rule.onNodeWithText("BASE channel").assertIsDisplayed()
        rule.onNodeWithText("SHEET 2").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("SHEET 1").fetchSemanticsNodes().size)

        rule.runOnIdle { stack.pop() }
        rule.waitForIdle()
        assertEquals(setOf(1L), activeSheets)
        rule.onNodeWithText("BASE channel").assertIsDisplayed()
        rule.onNodeWithText("SHEET 1").assertIsDisplayed()
    }

    @Test fun dialogOnTopOfBackdropRendersAboveBackdropWithoutRecreatingIt() {
        var sheetEnters = 0
        var sheetDisposes = 0
        val stack = NavBackStack<NavKey>(arrayOf(Base("home"), Sheet(10L)))
        rule.setContent {
            MaterialTheme {
                MainNavigation(backStack = stack) {
                    entry<Base> { Text("BASE ${it.name}") }
                    entry<Sheet>(metadata = BackdropPage()) {
                        DisposableEffect(it.id) {
                            sheetEnters++
                            onDispose { sheetDisposes++ }
                        }
                        Text("SHEET ${it.id}")
                    }
                    entry<Modal>(metadata = DialogPage()) { Text("MODAL ${it.id}") }
                }
            }
        }
        rule.waitForIdle()
        assertEquals(1, sheetEnters)

        rule.runOnIdle { stack.add(Modal(99L)) }
        rule.waitForIdle()
        rule.onNodeWithText("MODAL 99").assertIsDisplayed()
        rule.onNodeWithText("SHEET 10").assertIsDisplayed()
        rule.onNodeWithText("BASE home").assertIsDisplayed()
        assertEquals(1, sheetEnters, "pushing a dialog over a backdrop must not recreate the backdrop")
        assertEquals(0, sheetDisposes)

        rule.runOnIdle { stack.pop() }
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText("MODAL 99").fetchSemanticsNodes().size)
        rule.onNodeWithText("SHEET 10").assertIsDisplayed()
        assertEquals(1, sheetEnters)
        assertEquals(0, sheetDisposes)
    }

    @Test fun backdropCoversHostBarsFullScreenAndResetsBottomInsetOwnership() {
        var baseOwnsInsets: Boolean? = null
        var backdropOwnsInsets: Boolean? = null
        val stack = NavBackStack<NavKey>(arrayOf(Base("home"), Sheet(1L)))
        rule.setContent {
            MaterialTheme {
                MainNavigation(
                    backStack = stack,
                    startBar = { Box(Modifier.width(72.dp).fillMaxHeight().testTag("start-bar")) },
                    bottomBar = { Box(Modifier.fillMaxWidth().height(64.dp).testTag("bottom-bar")) },
                    bottomBarOwnsInsets = true,
                ) {
                    entry<Base> {
                        baseOwnsInsets = LocalHostOwnsBottomInsets.current
                        Box(Modifier.fillMaxSize().testTag("base-content"))
                    }
                    entry<Sheet>(metadata = BackdropPage()) {
                        backdropOwnsInsets = LocalHostOwnsBottomInsets.current
                        Box(Modifier.fillMaxSize().testTag("backdrop-content"))
                    }
                }
            }
        }
        rule.waitForIdle()

        val startBounds = rule.onNodeWithTag("start-bar").getUnclippedBoundsInRoot()
        val bottomBounds = rule.onNodeWithTag("bottom-bar").getUnclippedBoundsInRoot()
        val baseBounds = rule.onNodeWithTag("base-content").getUnclippedBoundsInRoot()
        val backdropBounds = rule.onNodeWithTag("backdrop-content").getUnclippedBoundsInRoot()

        assertEquals(startBounds.right, baseBounds.left)
        assertEquals(bottomBounds.top, baseBounds.bottom)
        assertEquals(0.dp, backdropBounds.left)
        assertEquals(0.dp, backdropBounds.top)
        assertEquals(bottomBounds.bottom, backdropBounds.bottom)
        assertEquals(true, baseOwnsInsets)
        assertEquals(false, backdropOwnsInsets)
    }

    @Test fun backdropBlocksPointerPassthroughToUnderlyingScreen() {
        var underlyingClicks = 0
        val stack = NavBackStack<NavKey>(arrayOf(Base("home"), Sheet(1L)))
        rule.setContent {
            MaterialTheme {
                MainNavigation(backStack = stack) {
                    entry<Base> {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .clickable { underlyingClicks++ }
                                .testTag("under-clickable"),
                        )
                    }
                    entry<Sheet>(metadata = BackdropPage()) {
                        Box(Modifier.fillMaxSize().testTag("over-backdrop"))
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("over-backdrop").performClick()
        rule.waitForIdle()
        assertEquals(0, underlyingClicks)
    }
}
