package com.vayunmathur.games.wordmaker.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the word wheel's back-to-front draw order. [LetterChooser] renders by iterating
 * [WHEEL_LAYERS_IN_DRAW_ORDER], so this order is the rendered z-order: connection lines
 * must sit behind the letter tiles (each tile's background chip and glyph), never
 * crossing over a letter. There is no filled background layer, so the board behind
 * the wheel shows through.
 */
class WheelLayerOrderTest {

    @Test fun linesAreBehindLetterTiles() {
        val order = WHEEL_LAYERS_IN_DRAW_ORDER
        assertTrue(order.indexOf(WheelLayer.CONNECTION_LINES) < order.indexOf(WheelLayer.LETTER_TILES))
    }

    @Test fun drawOrderCoversEveryLayerExactlyOnce() {
        assertEquals(WheelLayer.entries.toSet(), WHEEL_LAYERS_IN_DRAW_ORDER.toSet())
        assertEquals(WheelLayer.entries.size, WHEEL_LAYERS_IN_DRAW_ORDER.size)
        assertEquals(
            listOf(
                WheelLayer.CONNECTION_LINES,
                WheelLayer.LETTER_TILES,
            ),
            WHEEL_LAYERS_IN_DRAW_ORDER,
        )
    }
}
