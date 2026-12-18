package com.vayunmathur.pdf.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.IntSize
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfPageScrollerTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun scrollerAutoHidesWhenIdleAndReappearsOnScroll() {
        val scroll =
            SafePdfScrollState().apply {
                viewportSize = IntSize(612, 800)
                pageCount = 4
            }
        val zoom = SafePdfZoomState()
        rule.setContent { DynamicTheme { PdfPageScroller(scroll, zoom, 4) } }

        rule.onNodeWithText("1 / 4").assertIsDisplayed()

        // Still visible before the idle delay expires.
        rule.mainClock.advanceTimeBy(PDF_SCROLLER_HIDE_DELAY_MS - 500L)
        rule.waitForIdle()
        rule.onNodeWithText("1 / 4").assertIsDisplayed()

        // Hides after the idle delay + fade-out.
        rule.mainClock.advanceTimeBy(1500L)
        rule.waitForIdle()
        rule.onNodeWithText("1 / 4").assertDoesNotExist()

        // Scrolling brings it back with the updated page number.
        rule.runOnUiThread { scroll.scrollToPage(2, zoom.zoom) }
        rule.waitForIdle()
        rule.onNodeWithText("3 / 4").assertIsDisplayed()

        // Staying in an active scroll keeps it visible past the idle timeout.
        rule.runOnUiThread { scroll.isScrolling = true }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(PDF_SCROLLER_HIDE_DELAY_MS + 2000L)
        rule.waitForIdle()
        rule.onNodeWithText("3 / 4").assertIsDisplayed()

        // Ending the scroll starts the hide timer again.
        rule.runOnUiThread { scroll.isScrolling = false }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(PDF_SCROLLER_HIDE_DELAY_MS + 1000L)
        rule.waitForIdle()
        rule.onNodeWithText("3 / 4").assertDoesNotExist()
    }

    @Test
    fun scrollerShowsRomanNumeralPageLabelsWhenPresent() {
        val labels = listOf("i", "ii", "iii", "iv", "1", "2")
        val scroll =
            SafePdfScrollState().apply {
                viewportSize = IntSize(612, 800)
                pageCount = labels.size
            }
        val zoom = SafePdfZoomState()
        rule.setContent {
            DynamicTheme {
                PdfPageScroller(scroll = scroll, zoom = zoom, pageCount = labels.size, pageLabels = labels)
            }
        }

        rule.onNodeWithText("i · 1/6").assertIsDisplayed()

        rule.runOnUiThread { scroll.scrollToPage(3, zoom.zoom) }
        rule.waitForIdle()
        rule.onNodeWithText("iv · 4/6").assertIsDisplayed()
    }
}
