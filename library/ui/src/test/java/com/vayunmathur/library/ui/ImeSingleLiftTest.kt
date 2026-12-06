package com.vayunmathur.library.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.BottomNavBarItem
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The keyboard must lift hosted content exactly once in a
 * MainNavigation + BottomNavBar composition: the bar claims the IME
 * (its height grows by the keyboard), and the hosted screen's scaffold
 * must not fold the same IME into its content padding again.
 *
 * Robolectric cannot raise a real keyboard (its window-inset dispatch
 * drops the IME type), so the keyboard height is injected through the
 * production seams — `BottomNavBar(windowInsets)`,
 * `MainNavigation(hostBottomInsets)` and the scaffold's
 * `contentWindowInsets` — all backed by one live insets object whose
 * bottom flips from 0 to [IME_PX], the seam shape OpenAssistant's
 * composer test uses.
 */
@RunWith(RobolectricTestRunner::class)
class ImeSingleLiftTest {

    @get:Rule val rule = createComposeRule()

    private object Home : NavKey

    private var imePx by mutableIntStateOf(0)

    private val liveIme = object : WindowInsets {
        override fun getLeft(density: Density, layoutDirection: LayoutDirection): Int = 0
        override fun getTop(density: Density): Int = 0
        override fun getRight(density: Density, layoutDirection: LayoutDirection): Int = 0
        override fun getBottom(density: Density): Int = imePx
    }

    @Test fun keyboardLiftsHostedContentExactlyOnce() {
        imePx = 0
        var scaffoldBottom = (-1).dp
        var density = 1f
        val stack = NavBackStack(arrayOf(Home))
        rule.setContent {
            DynamicTheme {
                density = LocalDensity.current.density
                MainNavigation(
                    backStack = stack,
                    bottomBar = {
                        BottomNavBar(windowInsets = liveIme) {
                            BottomNavBarItem(
                                selected = true,
                                onClick = {},
                                icon = { Text("I") },
                                label = "Tab",
                            )
                        }
                    },
                    hostBottomInsets = liveIme,
                ) {
                    entry<Home> {
                        Scaffold(contentWindowInsets = liveIme) { pad ->
                            scaffoldBottom = pad.calculateBottomPadding()
                            Box(Modifier.fillMaxSize().padding(pad)) {
                                Text("BottomMarker", Modifier.align(Alignment.BottomStart))
                            }
                        }
                    }
                }
            }
        }
        rule.onNodeWithText("BottomMarker").assertIsDisplayed()
        rule.onNodeWithText("Tab").assertIsDisplayed()
        val markerBefore = rule.onNodeWithText("BottomMarker").fetchSemanticsNode().boundsInRoot
        val barBefore = rule.onNodeWithText("Tab").fetchSemanticsNode().boundsInRoot

        rule.runOnIdle { imePx = IME_PX }
        rule.waitForIdle()

        val markerAfter = rule.onNodeWithText("BottomMarker").fetchSemanticsNode().boundsInRoot
        val barAfter = rule.onNodeWithText("Tab").fetchSemanticsNode().boundsInRoot
        val markerLift = markerBefore.bottom - markerAfter.bottom
        val barLift = barBefore.bottom - barAfter.bottom
        // The bar rides on top of the keyboard: it lifts by the IME height.
        assertTrue(barLift > IME_PX - 2f, "bar did not ride above IME: lift=$barLift")
        // Hosted content lifts by the same single IME height — a second
        // application in the scaffold's padding would make this 2x.
        assertEquals(
            IME_PX.toFloat(), markerLift, absoluteTolerance = 2f,
            "content lifted ${markerLift}px for a ${IME_PX}px keyboard (double application)",
        )
        assertEquals(
            0.dp, scaffoldBottom,
            "hosted scaffold padded for an IME the host bar already owns",
        )
        assertTrue(density > 0f)
    }

    @Test fun scaffoldDropsBottomImeWhenHostOwnsBottomInsets() {
        // The device-critical half of the fix, isolated from consumed
        // insets: with NO consumeWindowInsets ancestor at all, a scaffold
        // under a host that owns the bottom insets must still not fold
        // the IME into its content padding. (Robolectric's consume
        // propagation works, so the end-to-end test above cannot tell
        // the old NavDisplay-consume mechanism from this one; on device
        // that propagation did not reach the scaffold, which is why the
        // keyboard was applied twice.)
        var scaffoldBottom = (-1).dp
        imePx = IME_PX
        rule.setContent {
            DynamicTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.vayunmathur.library.util.LocalHostOwnsBottomInsets provides true,
                ) {
                    Scaffold(contentWindowInsets = liveIme) { pad ->
                        scaffoldBottom = pad.calculateBottomPadding()
                        Box(Modifier.fillMaxSize().padding(pad)) {
                            Text("OwnedMarker", Modifier.align(Alignment.BottomStart))
                        }
                    }
                }
            }
        }
        rule.onNodeWithText("OwnedMarker").assertIsDisplayed()
        assertEquals(0.dp, scaffoldBottom)
    }

    @Test fun scaffoldOwnsImeWhenNoHostBarClaimsIt() {
        var scaffoldBottom = (-1).dp
        var density = 1f
        imePx = IME_PX
        rule.setContent {
            DynamicTheme {
                density = LocalDensity.current.density
                Scaffold(contentWindowInsets = liveIme) { pad ->
                    scaffoldBottom = pad.calculateBottomPadding()
                    Box(Modifier.fillMaxSize().padding(pad)) {
                        Text("SoloMarker", Modifier.align(Alignment.BottomStart))
                    }
                }
            }
        }
        rule.onNodeWithText("SoloMarker").assertIsDisplayed()
        // No host bar: the scaffold is the single IME owner, so its
        // content bottom padding is exactly the IME height.
        assertEquals((IME_PX / density).dp, scaffoldBottom)
    }

    private companion object {
        // Small enough to fit the Robolectric display with room for the
        // bar and the marker above it; large enough that a double
        // application (600px) is unmistakable against a single (300px).
        const val IME_PX = 300
    }
}
