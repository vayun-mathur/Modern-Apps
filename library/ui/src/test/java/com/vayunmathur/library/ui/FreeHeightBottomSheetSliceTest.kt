package com.vayunmathur.library.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regression: a header-less sheet (FindFamily's family list passes no
 * `sheetHeader`) must still be placed at its peek. The placement gate used
 * to read content height from `onSizeChanged`, which only fires once the
 * sheet is placed — so a header-less sheet never placed, never reported a
 * size, and stayed invisible forever (only the nav gesture pill showed).
 */
@RunWith(RobolectricTestRunner::class)
class FreeHeightBottomSheetSliceTest {

    @get:Rule val rule = createComposeRule()

    @Test fun headerLessSheetRendersContentAtPeek() {
        rule.setContent {
            MaterialTheme {
                FreeHeightBottomSheetScaffold(
                    sheetPeekHeight = 200.dp,
                    sheetContent = { Text("Maya Chen") },
                ) { _ ->
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        rule.onNodeWithText("Maya Chen").assertIsDisplayed()
    }

    @Test fun headerLessSheetRendersSwappedContent() {
        rule.setContent {
            MaterialTheme {
                FreeHeightBottomSheetScaffold(
                    sheetPeekHeight = 200.dp,
                    contentKey = "person-1",
                    sheetContent = { Text("Ravi Patel") },
                ) { _ ->
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        rule.onNodeWithText("Ravi Patel").assertIsDisplayed()
    }

    @Test fun sheetRecoversWhenFirstMeasurementWasDegenerate() {
        // Device sequence the peek fallback cannot cover: the state's first
        // measurement lands while the available height is still zero, which
        // used to mark the state measured with the sheet snapped to zero.
        // From there no later measurement revived it and no drag could move
        // it (`growBy` no-ops at zero), so the host showed map + FAB only.
        val state = FreeHeightSheetState(androidx.compose.material3.SheetValue.PartiallyExpanded)
        runBlocking { state.onMeasured(peek = 0f, expanded = 0f) }
        rule.setContent {
            MaterialTheme {
                FreeHeightBottomSheetScaffold(
                    state = state,
                    sheetPeekHeight = 200.dp,
                    sheetContent = { Text("Maya Chen") },
                ) { _ ->
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        rule.onNodeWithText("Maya Chen").assertIsDisplayed()
    }

    @Test fun sheetContentEndsAtSheetBottomEdge() {
        // The scaffold counts the navigation bar once, in the sheet height
        // itself; it must not also pad the sheet content above the bottom
        // edge. Bottom-aligned sheet content therefore reaches the window's
        // bottom edge (Robolectric reports a zero navigation-bar inset, so
        // the sheet bottom is the window bottom), and sheet content owns
        // any further end inset in its own contentPadding/end padding.
        rule.setContent {
            MaterialTheme {
                FreeHeightBottomSheetScaffold(
                    sheetPeekHeight = 200.dp,
                    sheetContent = {
                        Box(Modifier.fillMaxSize()) {
                            Text("Bottom edge", Modifier.align(androidx.compose.ui.Alignment.BottomStart))
                        }
                    },
                ) { _ ->
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        val windowBottom = rule.onRoot().fetchSemanticsNode().boundsInWindow.bottom
        val contentBottom = rule.onNodeWithText("Bottom edge").fetchSemanticsNode().boundsInWindow.bottom
        kotlin.test.assertEquals(windowBottom, contentBottom, 1f)
    }
}
