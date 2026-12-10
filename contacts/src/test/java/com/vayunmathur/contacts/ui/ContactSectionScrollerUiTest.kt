package com.vayunmathur.contacts.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ContactSectionScrollerUiTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun thumbSizeIsPresetNonSquareAndUnchangedAcrossSections() {
        val state = LazyListState()
        val sections =
            linkedMapOf(
                FAVORITES_KEY to 0,
                "I" to 10,
                "W" to 20,
            )
        rule.setContent {
            DynamicTheme {
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
                        items(40) { i -> Text("Row $i", Modifier.fillMaxWidth().height(80.dp)) }
                    }
                    ContactSectionScroller(state = state, sectionIndex = sections, itemCount = 40)
                }
            }
        }

        val starBounds = rule.onNodeWithTag(SCROLLER_THUMB_TAG).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(SCROLLER_THUMB_WIDTH.value, starBounds.width.value, 0.5f)
        assertEquals(SCROLLER_THUMB_HEIGHT.value, starBounds.height.value, 0.5f)
        assertTrue(starBounds.width < starBounds.height, "badge should be taller than wide")

        runBlocking { state.scrollToItem(10) }
        rule.waitForIdle()
        rule.onNodeWithText("I").assertIsDisplayed()
        val iBounds = rule.onNodeWithTag(SCROLLER_THUMB_TAG).getUnclippedBoundsInRoot()

        runBlocking { state.scrollToItem(20) }
        rule.waitForIdle()
        rule.onNodeWithText("W").assertIsDisplayed()
        val wBounds = rule.onNodeWithTag(SCROLLER_THUMB_TAG).getUnclippedBoundsInRoot()

        assertEquals(starBounds.width.value, iBounds.width.value, 0.5f)
        assertEquals(starBounds.height.value, iBounds.height.value, 0.5f)
        assertEquals(starBounds.width.value, wBounds.width.value, 0.5f)
        assertEquals(starBounds.height.value, wBounds.height.value, 0.5f)
    }

    @Test
    fun scrollerHidesAfterIdleAndReappearsOnScroll() {
        val state = LazyListState()
        val sections = linkedMapOf("A" to 0, "B" to 15, "C" to 30)
        rule.setContent {
            DynamicTheme {
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
                        items(45) { i -> Text("Row $i", Modifier.fillMaxWidth().height(80.dp)) }
                    }
                    ContactSectionScroller(state = state, sectionIndex = sections, itemCount = 45)
                }
            }
        }

        rule.onNodeWithTag(SCROLLER_THUMB_TAG).assertIsDisplayed()

        // Advance past the hide delay and fade-out duration: badge disappears.
        rule.mainClock.advanceTimeBy(SCROLLER_HIDE_DELAY_MS + 1000L)
        rule.waitForIdle()
        rule.onNodeWithTag(SCROLLER_THUMB_TAG).assertDoesNotExist()

        // Scrolling brings it right back with the new letter.
        runBlocking { state.scrollToItem(15) }
        rule.waitForIdle()
        rule.onNodeWithTag(SCROLLER_THUMB_TAG).assertIsDisplayed()
        rule.onNodeWithText("B").assertIsDisplayed()

        // Idle again hides it once more.
        rule.mainClock.advanceTimeBy(SCROLLER_HIDE_DELAY_MS + 1000L)
        rule.waitForIdle()
        rule.onNodeWithTag(SCROLLER_THUMB_TAG).assertDoesNotExist()
    }
}
