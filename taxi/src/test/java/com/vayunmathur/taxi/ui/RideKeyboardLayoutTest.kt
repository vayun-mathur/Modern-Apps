package com.vayunmathur.taxi.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the keyboard-height mappings behind the Ride screen layout.
 *
 * The shared Scaffold folds the IME into the content padding, so when the
 * keyboard opens the content height handed to these mappings shrinks by the
 * keyboard height. The mappings are the whole fix for "destination field
 * hidden behind the keyboard" (map yields, suggestions stop growing), so
 * their exact breakpoints are pinned here.
 */
class RideKeyboardLayoutTest {

    @Test
    fun narrowMapKeepsFullHeightOnTallWindows() {
        assertEquals(220, narrowMapHeightDp(891))
        assertEquals(220, narrowMapHeightDp(800))
        assertEquals(220, narrowMapHeightDp(688))
    }

    @Test
    fun narrowMapYieldsWhenKeyboardShrinksContent() {
        assertEquals(160, narrowMapHeightDp(500))
        assertEquals(128, narrowMapHeightDp(400))
    }

    @Test
    fun narrowMapNeverVanishes() {
        assertEquals(104, narrowMapHeightDp(312))
        assertEquals(104, narrowMapHeightDp(200))
        assertEquals(104, narrowMapHeightDp(0))
    }

    @Test
    fun narrowMapShrinksMonotonicallyWithAvailableHeight() {
        var previous = narrowMapHeightDp(200)
        for (available in 225..900 step 25) {
            val height = narrowMapHeightDp(available)
            assertTrue(height >= previous, "map grew as window shrank at $available")
            previous = height
        }
    }

    @Test
    fun suggestionListGrowsRowByRowUpToFourRows() {
        assertEquals(0, suggestionListMaxHeightDp(0))
        assertEquals(68, suggestionListMaxHeightDp(1))
        assertEquals(136, suggestionListMaxHeightDp(2))
        assertEquals(272, suggestionListMaxHeightDp(4))
    }

    @Test
    fun suggestionListCapsBeyondFourRows() {
        assertEquals(272, suggestionListMaxHeightDp(5))
        assertEquals(272, suggestionListMaxHeightDp(25))
        assertEquals(0, suggestionListMaxHeightDp(-3))
    }
}
