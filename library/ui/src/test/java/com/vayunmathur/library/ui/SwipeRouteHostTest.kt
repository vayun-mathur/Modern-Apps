package com.vayunmathur.library.ui

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavKey
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [SwipeRouteHost] over sibling routes: a swipe switches the route on top
 * of the stack (never grows it, so Back still lands on the parent), tab
 * taps are the same switch, and the host's bottom bar is rendered by the
 * host — outside the swiping content — throughout.
 */
@RunWith(RobolectricTestRunner::class)
class SwipeRouteHostTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private object Parent : NavKey

    private object First : NavKey

    private object Second : NavKey

    private object Third : NavKey

    private fun setHost(stack: NavBackStack<NavKey>) {
        rule.setContent {
            SwipeRouteHost(
                backStack = stack,
                tabs = listOf(
                    RouteTab(First, "First"),
                    RouteTab(Second, "Second"),
                    RouteTab(Third, "Third"),
                ),
                bottomBar = { Text("Bottom bar") },
            ) { route ->
                Box(Modifier.fillMaxSize()) {
                    Text(
                        when (route) {
                            First -> "Page one"
                            Second -> "Page two"
                            Third -> "Page three"
                            else -> "Other page"
                        },
                    )
                }
            }
        }
    }

    @Test fun swipeLeftMovesToNextSiblingWithoutGrowingStack() {
        val stack = NavBackStack(arrayOf<NavKey>(Parent, First))
        setHost(stack)
        rule.onNodeWithText("Page one").assertIsDisplayed()
        rule.onNodeWithText("Bottom bar").assertIsDisplayed()

        rule.onRoot().performTouchInput { swipeLeft() }
        rule.waitForIdle()

        assertEquals(listOf(Parent, Second), stack.backStack)
        rule.onNodeWithText("Page two").assertIsDisplayed()
        rule.onNodeWithText("Bottom bar").assertIsDisplayed()
    }

    @Test fun swipeRightMovesToPreviousSiblingAndBackReturnsToParent() {
        val stack = NavBackStack(arrayOf<NavKey>(Parent, Second))
        setHost(stack)

        rule.onRoot().performTouchInput { swipeRight() }
        rule.waitForIdle()

        assertEquals(listOf(Parent, First), stack.backStack)
        stack.pop()
        assertEquals(listOf(Parent), stack.backStack)
    }

    @Test fun tabTapIsSameSwitchAsSwipe() {
        val stack = NavBackStack(arrayOf<NavKey>(Parent, First))
        setHost(stack)

        rule.onNodeWithText("Third").performClick()
        rule.waitForIdle()

        assertEquals(listOf(Parent, Third), stack.backStack)
        rule.onNodeWithText("Page three").assertIsDisplayed()
    }

    @Test fun hiddenChromeDoesNotDoubleInsetInnerTopBar() {
        val stack = NavBackStack(arrayOf<NavKey>(Parent))
        val statusBarPx = 120
        rule.runOnUiThread {
            WindowCompat.setDecorFitsSystemWindows(rule.activity.window, false)
        }
        rule.setContent {
            DynamicTheme {
                SwipeRouteHost(
                    backStack = stack,
                    tabs = listOf(RouteTab(First, "First"), RouteTab(Second, "Second")),
                    showChrome = { it == First || it == Second },
                    topBar = { TopAppBar(title = { Text("Siblings") }) },
                ) {
                    LazyListScaffold(title = "ParentTitle") {
                        item { Text("Row 0") }
                    }
                }
            }
        }
        fun dispatchStatusBar(topPx: Int) {
            rule.runOnUiThread {
                val content = rule.activity.findViewById<ViewGroup>(android.R.id.content)
                val target = content.getChildAt(0) ?: content
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, topPx, 0, 0))
                    .build()
                ViewCompat.dispatchApplyWindowInsets(target, insets)
            }
            rule.waitForIdle()
        }
        dispatchStatusBar(statusBarPx)
        val hostedTop = rule.onNodeWithText("ParentTitle").getUnclippedBoundsInRoot().top

        dispatchStatusBar(0)
        val zeroInsetTop = rule.onNodeWithText("ParentTitle").getUnclippedBoundsInRoot().top
        // With 120px status bar, top shifts by 1x status bar, NOT 2x.
        val deltaDp = (hostedTop - zeroInsetTop).value
        val expectedDp = statusBarPx / rule.density.density
        kotlin.test.assertTrue(
            kotlin.math.abs(deltaDp - expectedDp) < 2f,
            "expected 1x status bar shift (~${expectedDp}dp), got ${deltaDp}dp (hosted=$hostedTop, zero=$zeroInsetTop)",
        )
    }
}
