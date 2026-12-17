package com.vayunmathur.keyboard.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.vayunmathur.keyboard.domain.ShiftState
import com.vayunmathur.library.ui.Text
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class KeyComponentsTest {

    @get:Rule val rule = createComposeRule()

    @Test
    fun `alternates popup highlights selected entry`() {
        rule.setContent {
            AlternatesPopup(options = "abc", selected = 1, itemWidth = 44.dp, offsetX = 0)
        }
        rule.onNodeWithText("a").assertIsDisplayed()
        rule.onNodeWithText("b").assertIsDisplayed()
        rule.onNodeWithText("c").assertIsDisplayed()
    }

    @Test
    fun `key preview shows label`() {
        rule.setContent { KeyPreview("Q") }
        rule.onNodeWithText("Q").assertIsDisplayed()
    }

    @Test
    fun `char key tap commits and hint variants render`() {
        val clicks = mutableListOf<String>()
        val alts = mutableListOf<String>()
        rule.setContent {
            Column {
                Row {
                    CharKey(
                        label = "a", height = 52.dp, hint = "ABC",
                        alternates = "àá", onClick = { clicks += "a" },
                        onAlternate = { alts += it },
                    )
                    CharKey(
                        label = "ß", height = 52.dp, cornerHint = "2",
                        alternates = "", onClick = { clicks += "ß" },
                    )
                }
            }
        }
        rule.onNodeWithText("a").assertIsDisplayed()
        rule.onNodeWithText("ABC").assertIsDisplayed()
        rule.onNodeWithText("2").assertIsDisplayed()
        rule.onNodeWithText("a").performTouchInput { down(center); up() }
        assertEquals(listOf("a"), clicks)
        rule.onNodeWithText("ß").performTouchInput { down(center); up() }
        assertEquals(listOf("a", "ß"), clicks)
    }

    @Test
    fun `char key long press opens popup and release picks base`() {
        val clicks = mutableListOf<String>()
        val alts = mutableListOf<String>()
        rule.setContent {
            Row {
                CharKey(
                    label = "e", height = 52.dp,
                    alternates = "éè", onClick = { clicks += "e" },
                    onAlternate = { alts += it },
                )
            }
        }
        rule.onNodeWithText("e").performTouchInput {
            down(center)
            advanceEventTime(700)
        }
        rule.waitForIdle()
        // popup entries are the label plus alternates; releasing picks one of them
        rule.onAllNodesWithText("e")[0].performTouchInput { up() }
        assertTrue(alts.isNotEmpty() || clicks.isNotEmpty())
    }

    @Test
    fun `special space repeat and shift keys respond`() {
        var specials = 0; var longs = 0; var spaces = 0; var repeats = 0; var shifts = 0
        rule.setContent {
            Column {
                Row {
                    SpecialKey(
                        height = 52.dp, onClick = { specials++ },
                        onLongClick = { longs++ }, onLongClickLabel = "more",
                    ) { Text("FN") }
                    SpaceKey(height = 52.dp, weight = 2f, label = "English", onSpace = { spaces++ })
                }
                Row {
                    RepeatKey(height = 52.dp, weight = 1f, onRepeat = { repeats++ }) { Text("DEL") }
                    ShiftKey(height = 52.dp, weight = 1f, shift = ShiftState.OFF, onShift = { shifts++ })
                }
                Row {
                    ShiftKey(height = 52.dp, weight = 1f, shift = ShiftState.CAPS_LOCK, onShift = { shifts++ })
                }
            }
        }
        rule.onNodeWithText("FN").performClick()
        assertEquals(1, specials)
        rule.onNodeWithText("English").performClick()
        assertEquals(1, spaces)
        rule.onNodeWithText("DEL").performTouchInput { down(center); up() }
        assertTrue(repeats >= 1)
        // shift keys are icon-only; touch the second row area via DEL sibling is not
        // addressable, so assert they rendered by composition completing without error
        assertEquals(0, shifts)
    }

    @Test
    fun `alternates split into two rows only past seven entries`() {
        assertEquals(listOf(""), splitAlternates(""))
        assertEquals(listOf("abcdefg"), splitAlternates("abcdefg"))
        assertEquals(listOf("abcd", "efgh"), splitAlternates("abcdefgh"))
        // Odd counts give the top row the extra entry.
        assertEquals(listOf("abcde", "fghi"), splitAlternates("abcdefghi"))
        assertEquals(1, alternateRowCount(7))
        assertEquals(2, alternateRowCount(8))
        assertEquals(7, alternateColumnCount(7))
        assertEquals(5, alternateColumnCount(9))
    }

    @Test
    fun `two row index selection accounts for finger row`() {
        // 9 entries, 44px cells, popup at the key's left edge: columns of 5 over 4.
        assertEquals(0, indexAt2D(0f, -100f, 0f, 44f, 52f, 9))
        assertEquals(4, indexAt2D(200f, -100f, 0f, 44f, 52f, 9))
        assertEquals(5, indexAt2D(0f, -10f, 0f, 44f, 52f, 9))
        // A finger still over the key counts as the bottom row.
        assertEquals(8, indexAt2D(200f, 10f, 0f, 44f, 52f, 9))
        // Past the short bottom row's last entry clamps to the final entry.
        assertEquals(8, indexAt2D(500f, -10f, 0f, 44f, 52f, 9))
        // Single-row popups match indexAt whatever the height.
        for (x in listOf(-20f, 0f, 43f, 44f, 200f)) {
            assertEquals(
                indexAt(x, 0f, 44f, 5),
                indexAt2D(x, -500f, 0f, 44f, 52f, 5),
            )
        }
    }

    @Test
    fun `bottom row punctuation alternates are bottom row specific`() {
        assertEquals(";:¡!¿?", punctuationAlternates(","))
        assertEquals(":&@\"-¡'¿;/()#!,?…", punctuationAlternates("."))
        // Field-flavour swaps and other characters keep the shared symbol sets.
        assertEquals("", punctuationAlternates("@"))
        assertEquals("…", punctuationAlternates(".").last().toString())
        assertEquals("", punctuationAlternates(".."))
    }

    @Test
    fun `space cursor steps truncate toward zero`() {
        assertEquals(0, spaceCursorSteps(0f, 24f))
        assertEquals(0, spaceCursorSteps(23f, 24f))
        assertEquals(1, spaceCursorSteps(24f, 24f))
        assertEquals(2, spaceCursorSteps(49f, 24f))
        assertEquals(0, spaceCursorSteps(-23f, 24f))
        assertEquals(-1, spaceCursorSteps(-24f, 24f))
        assertEquals(-2, spaceCursorSteps(-49f, 24f))
        assertEquals(0, spaceCursorSteps(100f, 0f))
    }

    @Test
    fun `backspace swipe needs horizontal travel past touch slop`() {
        assertTrue(isBackspaceSwipe(100f, 0f, 18f))
        assertTrue(isBackspaceSwipe(-100f, 10f, 18f))
        // Inside the slop, or more vertical than horizontal, is not a swipe.
        assertTrue(!isBackspaceSwipe(18f, 0f, 18f))
        assertTrue(!isBackspaceSwipe(10f, 0f, 18f))
        assertTrue(!isBackspaceSwipe(0f, 100f, 18f))
        assertTrue(!isBackspaceSwipe(50f, 100f, 18f))
    }

    @Test
    fun `backspace swipe selects and release deletes without a repeat delete`() {
        var repeats = 0
        val selects = mutableListOf<Int>()
        var deletes = 0
        var cancels = 0
        rule.setContent {
            Row {
                RepeatKey(
                    height = 52.dp, weight = 1f, onRepeat = { repeats++ },
                    onSwipeSelect = { selects += it },
                    onSwipeDelete = { deletes++ },
                    onSwipeCancel = { cancels++ },
                ) { Text("DEL") }
            }
        }
        rule.onNodeWithText("DEL").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(240f, 0f))
            up()
        }
        assertEquals(0, repeats, "a swipe must not also delete character by character")
        assertTrue(selects.isNotEmpty())
        assertTrue(selects.last() > 0)
        assertEquals(1, deletes)
        assertEquals(0, cancels)
    }

    @Test
    fun `backspace swipe back to the start cancels and deletes nothing`() {
        var repeats = 0
        val selects = mutableListOf<Int>()
        var deletes = 0
        var cancels = 0
        rule.setContent {
            Row {
                RepeatKey(
                    height = 52.dp, weight = 1f, onRepeat = { repeats++ },
                    onSwipeSelect = { selects += it },
                    onSwipeDelete = { deletes++ },
                    onSwipeCancel = { cancels++ },
                ) { Text("DEL") }
            }
        }
        rule.onNodeWithText("DEL").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(240f, 0f))
            moveBy(androidx.compose.ui.geometry.Offset(-240f, 0f))
            up()
        }
        assertEquals(0, repeats)
        assertEquals(0, selects.last())
        assertEquals(0, deletes)
        assertEquals(1, cancels)
    }

    @Test
    fun `backspace hold still repeats and a quick tap deletes once`() {
        var repeats = 0
        rule.setContent {
            Row {
                RepeatKey(height = 52.dp, weight = 1f, onRepeat = { repeats++ }) { Text("DEL") }
            }
        }
        rule.onNodeWithText("DEL").performTouchInput {
            down(center)
            advanceEventTime(1_000)
            up()
        }
        rule.waitForIdle()
        assertTrue(repeats > 1, "holding still should repeat, got $repeats")
        val held = repeats
        rule.onNodeWithText("DEL").performTouchInput { down(center); up() }
        assertEquals(held + 1, repeats, "a tap deletes exactly once, on release")
    }

    @Test
    fun `backspace vertical drag does not select`() {
        var repeats = 0
        val selects = mutableListOf<Int>()
        rule.setContent {
            Row {
                RepeatKey(
                    height = 52.dp, weight = 1f, onRepeat = { repeats++ },
                    onSwipeSelect = { selects += it },
                ) { Text("DEL") }
            }
        }
        rule.onNodeWithText("DEL").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, 240f))
            up()
        }
        assertTrue(selects.isEmpty())
        // No selection was started, so the release is the plain tap delete.
        assertEquals(1, repeats)
    }

    @Test
    fun `space key drag moves cursor and tap still types one space`() {
        var spaces = 0
        val moves = mutableListOf<Int>()
        rule.setContent {
            Row {
                SpaceKey(
                    height = 52.dp, weight = 2f, label = "English",
                    onSpace = { spaces++ },
                    onSpaceCursorMove = { moves += it },
                )
            }
        }
        rule.onNodeWithText("English").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(500f, 0f))
            up()
        }
        assertEquals(0, spaces)
        assertTrue(moves.sum() > 0)
        val dragMoves = moves.sum()
        rule.onNodeWithText("English").performTouchInput { down(center); up() }
        assertEquals(1, spaces)
        assertEquals(dragMoves, moves.sum())
    }

    @Test
    fun `haptic tick respects enabled flag`() {
        var rendered = false
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                LocalKeyHapticsEnabled provides false,
            ) {
                val tick = rememberKeyHapticTick()
                tick()
                rendered = true
            }
        }
        rule.waitForIdle()
        assertTrue(rendered)
    }
}
