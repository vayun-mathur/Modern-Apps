package com.vayunmathur.library.image.decoders

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * SVG arc flags are single characters, not numbers: a generator may pack
 * them against each other and against the endpoint with no separator
 * (`A10 10 0 01100 0` is rx=10, ry=10, angle=0, large=0, sweep=1,
 * x=100, y=0). The parser must consume exactly one character per flag.
 */
@RunWith(RobolectricTestRunner::class)
class SvgPathArcFlagTest {

    @Test
    fun packedArcFlagsParseAndMoveCursorToEndpoint() {
        val parser = PathDataParser("M0 0 A10 10 0 01100 0")
        val path = parser.parse()
        assertFalse(path.isEmpty)
        assertEquals(100f to 0f, parser.cursorPosition())
    }

    @Test
    fun spacedArcFlagsStillParse() {
        val parser = PathDataParser("M0 0 A10 10 0 0 1 100 0")
        val path = parser.parse()
        assertFalse(path.isEmpty)
        assertEquals(100f to 0f, parser.cursorPosition())
    }

    @Test
    fun packedArcFlagsWithNegativeEndpoint() {
        val parser = PathDataParser("M100 0 A10 10 0 010 -50")
        val path = parser.parse()
        assertFalse(path.isEmpty)
        assertEquals(0f to -50f, parser.cursorPosition())
    }

    @Test
    fun relativePackedArcFlagsParse() {
        val parser = PathDataParser("M10 10 a10 10 0 0150 0")
        val path = parser.parse()
        assertFalse(path.isEmpty)
        assertEquals(60f to 10f, parser.cursorPosition())
    }
}
