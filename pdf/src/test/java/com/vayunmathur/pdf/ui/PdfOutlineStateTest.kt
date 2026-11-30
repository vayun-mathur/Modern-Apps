package com.vayunmathur.pdf.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.vayunmathur.library.ui.DrawerValue
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.WindowWidthClass
import com.vayunmathur.library.ui.rememberDrawerState
import com.vayunmathur.pdf.platform.SafeOutlineItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Issue #952: the outline drawer opened by itself after a
 * portrait -> landscape -> portrait rotation. The drawer's open intent is
 * owned explicitly by [PdfOutlineState]; width changes are layout only and
 * must never create or destroy that intent.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfOutlineStateTest {

    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val rotationRoundTrip = listOf(
        WindowWidthClass.Compact,
        WindowWidthClass.Medium,
        WindowWidthClass.Expanded,
        WindowWidthClass.Medium,
        WindowWidthClass.Compact,
    )

    @Test fun drawerStartsClosedAndWidthChangesNeverOpenIt() {
        val state = PdfOutlineState()
        assertFalse(state.drawerOpen)
        for (width in rotationRoundTrip) {
            state.onWidthClassChanged(width)
            assertFalse(state.drawerOpen, "width $width must not open the drawer")
        }
        assertEquals(WindowWidthClass.Compact, state.widthClass)
        assertFalse(state.showsSidePane)
    }

    @Test fun widePaneIsLayoutOnlyAndLeavesDrawerIntentAlone() {
        val state = PdfOutlineState()
        state.onWidthClassChanged(WindowWidthClass.Expanded)
        assertTrue(state.showsSidePane)
        assertFalse(state.drawerOpen)
        state.onWidthClassChanged(WindowWidthClass.Compact)
        assertFalse(state.showsSidePane)
        assertFalse(state.drawerOpen)
    }

    @Test fun explicitOpenInPortraitSurvivesRotationRoundTrip() {
        val state = PdfOutlineState()
        state.openDrawer()
        for (width in rotationRoundTrip) {
            state.onWidthClassChanged(width)
            assertTrue(state.drawerOpen, "explicit open must survive width $width")
        }
    }

    @Test fun scrimDismissalClearsIntentAndStaysClosedAcrossWidths() {
        val state = PdfOutlineState()
        state.openDrawer()
        state.onDrawerDismissed()
        assertFalse(state.drawerOpen)
        for (width in rotationRoundTrip) {
            state.onWidthClassChanged(width)
            assertFalse(state.drawerOpen)
        }
    }

    @Test fun savedIntentRestoresThroughTheSaverConstructor() {
        // The Saver persists only the boolean intent; restoring is the
        // constructor the Saver's restore lambda calls.
        assertTrue(PdfOutlineState(true).drawerOpen)
        assertFalse(PdfOutlineState(false).drawerOpen)
        val state = PdfOutlineState()
        state.openDrawer()
        assertTrue(state.drawerOpen)
        state.closeDrawer()
        assertFalse(state.drawerOpen)
    }

    /**
     * Full binding regression: the real [BindPdfOutlineDrawer] +
     * [PdfOutlineDrawer] across a simulated width round trip. Width is the
     * state the binding consumes, so driving it stands in for rotation
     * (the host activity handles rotation via configChanges and never
     * recreates, which is exactly why the draggable value used to drift).
     */
    @Test fun boundDrawerFollowsIntentAcrossWidthRoundTrip() {
        var width by mutableStateOf(WindowWidthClass.Compact)
        lateinit var outlineState: PdfOutlineState
        lateinit var drawerState: com.vayunmathur.library.ui.DrawerState
        rule.setContent {
            DynamicTheme {
                val os = rememberPdfOutlineState()
                val ds = rememberDrawerState(DrawerValue.Closed)
                outlineState = os
                drawerState = ds
                BindPdfOutlineDrawer(os, ds, width)
                PdfOutlineDrawer(
                    outline = listOf(SafeOutlineItem(0, 0, "Cover")),
                    drawerState = ds,
                    onSelectPage = {},
                ) { Text("Body") }
            }
        }
        rule.onNodeWithText("Body").assertIsDisplayed()
        rule.runOnIdle {
            assertFalse(outlineState.drawerOpen)
            assertEquals(DrawerValue.Closed, drawerState.currentValue)
        }

        // portrait -> landscape -> portrait: drawer must stay closed.
        for (w in rotationRoundTrip.drop(1)) {
            width = w
            rule.waitForIdle()
            rule.runOnIdle {
                assertFalse(outlineState.drawerOpen, "width $w opened the drawer by itself")
                assertEquals(DrawerValue.Closed, drawerState.currentValue, "width $w")
            }
        }

        // Explicit open in portrait survives the same round trip.
        rule.runOnIdle { outlineState.openDrawer() }
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(DrawerValue.Open, drawerState.currentValue) }
        for (w in rotationRoundTrip.drop(1)) {
            width = w
            rule.waitForIdle()
            rule.runOnIdle {
                assertTrue(outlineState.drawerOpen)
                assertEquals(DrawerValue.Open, drawerState.currentValue, "width $w")
            }
        }

        // Explicit close in portrait also survives.
        rule.runOnIdle { outlineState.closeDrawer() }
        rule.waitForIdle()
        for (w in rotationRoundTrip.drop(1)) {
            width = w
            rule.waitForIdle()
            rule.runOnIdle { assertEquals(DrawerValue.Closed, drawerState.currentValue, "width $w") }
        }
    }
}
