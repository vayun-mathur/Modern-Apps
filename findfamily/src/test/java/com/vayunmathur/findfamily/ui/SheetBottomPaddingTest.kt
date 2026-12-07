package com.vayunmathur.findfamily.ui

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The sheet bottom inset is counted exactly once: navigation-bar
 * clearance plus design padding, nothing else. Before the fix the family
 * list stacked the scaffold's navigation-bar gutter, a
 * navigationBarsPadding() on the list, and a 24.dp content padding —
 * at a 24.dp gesture navigation bar that was 24 + 24 + 24 = 72.dp of
 * space under the last card at rest, 48.dp of it excess.
 */
class SheetBottomPaddingTest {

    @Test fun gestureNavBarCountsOnce() {
        assertEquals(48.dp, sheetBottomPadding(24.dp, 24.dp))
    }

    @Test fun threeButtonNavBarCountsOnce() {
        assertEquals(72.dp, sheetBottomPadding(48.dp, 24.dp))
    }

    @Test fun zeroInsetLeavesDesignPaddingOnly() {
        assertEquals(24.dp, sheetBottomPadding(0.dp, 24.dp))
        assertEquals(16.dp, sheetBottomPadding(0.dp, 16.dp))
    }
}
