package com.vayunmathur.library.image.decoders

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins the SVG smooth-curve reflection rule: `S`/`T` reflect the previous
 * segment's control point only when that segment was itself a cubic/quadratic
 * curve. After any other command (move, line, close, ...) the first control
 * point is the current point, so the curve starts without a kink.
 *
 * The parser state is driven through [parsePathData]-equivalent parsing of a
 * prefix, then the dispatcher state for the incoming `S`/`T` token is set
 * exactly as `consumeCommand` sets it, and the reflected control is read back.
 */
@RunWith(RobolectricTestRunner::class)
class SvgPathSmoothReflectionTest {

    @Test
    fun smoothCubicAfterLineStartsAtCursor() {
        val parser = PathDataParser("M10 10 L30 10")
        parser.parse()
        // A stale cubic control from an earlier, unrelated curve.
        parser.recordCubicControl(0f, 0f)
        parser.command = 'S'
        assertEquals(30f to 10f, parser.reflectedCubicControl())
    }

    @Test
    fun smoothCubicAfterMoveStartsAtCursor() {
        val parser = PathDataParser("M25 40")
        parser.parse()
        parser.recordCubicControl(100f, 100f)
        parser.command = 'S'
        assertEquals(25f to 40f, parser.reflectedCubicControl())
    }

    @Test
    fun smoothQuadraticAfterLineStartsAtCursor() {
        val parser = PathDataParser("M10 10 L30 10")
        parser.parse()
        parser.recordQuadControl(0f, 0f)
        parser.command = 'T'
        assertEquals(30f to 10f, parser.reflectedQuadControl())
    }

    @Test
    fun smoothCubicAfterCubicReflectsPreviousControl() {
        val parser = PathDataParser("M0 0 C10 10 20 10 30 0")
        parser.parse()
        parser.command = 'S'
        // Previous cubic's second control was (20, 10); cursor is (30, 0), so
        // the reflection is (40, -10).
        assertEquals(40f to -10f, parser.reflectedCubicControl())
    }

    @Test
    fun smoothQuadraticAfterQuadraticReflectsPreviousControl() {
        val parser = PathDataParser("M0 0 Q10 10 20 0")
        parser.parse()
        parser.command = 'T'
        // Previous quad control was (10, 10); cursor is (20, 0) -> (30, -10).
        assertEquals(30f to -10f, parser.reflectedQuadControl())
    }

    @Test
    fun secondSmoothCubicInOneGroupReflectsFirst() {
        // The second S segment in the same command group must reflect the
        // first S segment's control (20, 10) about its end point (30, 0),
        // even though the group was preceded by a line.
        val parser = PathDataParser("M0 0 L10 0 S20 10 30 0 40 -10 50 0")
        parser.parse()
        parser.command = 'S'
        // Last cubic control is now (40, -10); cursor is (50, 0) -> (60, 10).
        assertEquals(60f to 10f, parser.reflectedCubicControl())
    }
}
