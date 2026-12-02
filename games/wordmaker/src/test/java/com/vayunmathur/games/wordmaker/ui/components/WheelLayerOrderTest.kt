package com.vayunmathur.games.wordmaker.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the word circle's back-to-front draw order. [LetterChooser] renders by iterating
 * [WHEEL_LAYERS_IN_DRAW_ORDER], so this order is the rendered z-order: connection lines
 * must sit in front of the circle background but behind the letter tiles (each tile's
 * background chip and glyph), never crossing over a letter.
 */
class WheelLayerOrderTest {

    @Test fun linesAreBehindLetterTilesButInFrontOfTheCircleBackground() {
        val order = WHEEL_LAYERS_IN_DRAW_ORDER
        assertTrue(order.indexOf(WheelLayer.CIRCLE_BACKGROUND) < order.indexOf(WheelLayer.CONNECTION_LINES))
        assertTrue(order.indexOf(WheelLayer.CONNECTION_LINES) < order.indexOf(WheelLayer.LETTER_TILES))
    }

    @Test fun drawOrderCoversEveryLayerExactlyOnce() {
        assertEquals(WheelLayer.entries.toSet(), WHEEL_LAYERS_IN_DRAW_ORDER.toSet())
        assertEquals(WheelLayer.entries.size, WHEEL_LAYERS_IN_DRAW_ORDER.size)
        assertEquals(
            listOf(
                WheelLayer.CIRCLE_BACKGROUND,
                WheelLayer.CONNECTION_LINES,
                WheelLayer.LETTER_TILES,
            ),
            WHEEL_LAYERS_IN_DRAW_ORDER,
        )
    }
}
