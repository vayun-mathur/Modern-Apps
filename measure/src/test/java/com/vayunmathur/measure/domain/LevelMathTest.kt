package com.vayunmathur.measure.domain

import com.vayunmathur.measure.ui.components.edgeBubbleNormalizedOffset
import com.vayunmathur.measure.ui.components.surfaceBubbleNormalizedOffset
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val G = 9.80665

class LevelMathTest {

    /**
     * Android `TYPE_GRAVITY` / static `TYPE_ACCELEROMETER` vector when stood on an edge and tilted.
     *
     * Android's gravity sensor points physically UPWARD (toward the sky) in device coordinates
     * (+X right edge, +Y top edge, +Z out of screen):
     * - [rotationDeg] = 0 (upright portrait, bottom edge down) -> `(0, +G, 0)`
     * - [rotationDeg] = 90 (rotated 90° CCW, left edge down) -> `(+G, 0, 0)`
     * - [rotationDeg] = 180 (upside down, top edge down) -> `(0, -G, 0)`
     * - [rotationDeg] = 270 (rotated 90° CW, right edge down) -> `(-G, 0, 0)`
     *
     * Positive [errorDeg] rotates the phone further CCW so the right end of the horizontal bar is higher.
     */
    private fun standingGravity(rotationDeg: Double, errorDeg: Double = 0.0) =
        Math.toRadians(rotationDeg + errorDeg).let { a ->
            Triple(G * sin(a), G * cos(a), 0.0)
        }

    /**
     * Maps a Compose Canvas displacement `(cu, cv)` (`+u` screen right, `+v` screen down)
     * into physical device `(X, Y)` coordinates (`+X` right edge, `+Y` top edge) for a given
     * Android `Display.getRotation()` value in degrees.
     */
    private fun canvasToDevice(cu: Double, cv: Double, displayRotationDeg: Int): Pair<Double, Double> {
        val d = Math.toRadians(displayRotationDeg.toDouble())
        val dx = cu * cos(d) - cv * sin(d)
        val dy = -cu * sin(d) - cv * cos(d)
        return dx to dy
    }

    /** Applies Compose `Modifier.rotate(alphaDeg)` (clockwise in canvas `(u, v)`) to `(lx, ly)`. */
    private fun rotateCanvas(lx: Double, ly: Double, alphaDeg: Float): Pair<Double, Double> {
        val a = Math.toRadians(alphaDeg.toDouble())
        return (lx * cos(a) - ly * sin(a)) to (lx * sin(a) + ly * cos(a))
    }

    @Test
    fun `upright portrait is detected and reads level`() {
        val (x, y, z) = standingGravity(0.0)
        val r = LevelMath.fromGravity(x, y, z)
        assertEquals(HeldOrientation.Portrait, r.orientation)
        assertEquals(0.0, r.edgeAngleDeg, 1e-6)
        assertTrue(!r.isFlat)
    }

    @Test
    fun `landscape left edge down is detected and reads level`() {
        val (x, y, z) = standingGravity(90.0)
        val r = LevelMath.fromGravity(x, y, z)
        assertEquals(HeldOrientation.LandscapeLeft, r.orientation)
        assertEquals(0.0, r.edgeAngleDeg, 1e-6)
    }

    @Test
    fun `upside down portrait is detected and reads level`() {
        val (x, y, z) = standingGravity(180.0)
        val r = LevelMath.fromGravity(x, y, z)
        assertEquals(HeldOrientation.PortraitUpsideDown, r.orientation)
        assertEquals(0.0, r.edgeAngleDeg, 1e-6)
    }

    @Test
    fun `landscape right edge down is detected and reads level`() {
        val (x, y, z) = standingGravity(270.0)
        val r = LevelMath.fromGravity(x, y, z)
        assertEquals(HeldOrientation.LandscapeRight, r.orientation)
        assertEquals(0.0, r.edgeAngleDeg, 1e-6)
    }

    @Test
    fun `the same tilt error reads identically in all four orientations`() {
        // This is the whole point of measuring against the nearest quarter turn:
        // a 3 degree slope is 3 degrees however the phone happens to be held.
        for (rotation in listOf(0.0, 90.0, 180.0, 270.0)) {
            val (x, y, z) = standingGravity(rotation, errorDeg = 3.0)
            val r = LevelMath.fromGravity(x, y, z)
            assertEquals(
                3.0,
                r.edgeAngleDeg,
                1e-6,
                "rotation $rotation should still report a 3 degree error",
            )
        }
    }

    @Test
    fun `tilt sign is consistent across orientations`() {
        for (rotation in listOf(0.0, 90.0, 180.0, 270.0)) {
            val (x, y, z) = standingGravity(rotation, errorDeg = -2.5)
            val r = LevelMath.fromGravity(x, y, z)
            assertEquals(-2.5, r.edgeAngleDeg, 1e-6, "rotation $rotation sign flipped")
        }
    }

    @Test
    fun `flat screen up is detected as flat`() {
        val r = LevelMath.fromGravity(0.0, 0.0, G)
        assertTrue(r.isFlat)
        assertEquals(HeldOrientation.Flat, r.orientation)
    }

    @Test
    fun `flat screen down is detected as flat`() {
        val r = LevelMath.fromGravity(0.0, 0.0, -G)
        assertTrue(r.isFlat)
        assertEquals(HeldOrientation.Flat, r.orientation)
    }

    @Test
    fun `a phone stood on edge is not treated as flat`() {
        val (x, y, z) = standingGravity(0.0)
        assertTrue(!LevelMath.fromGravity(x, y, z).isFlat)
    }

    @Test
    fun `flat surface bubble floats uphill for all four tilts in portrait`() {
        val a = Math.toRadians(5.0)
        val s = G * sin(a)
        val c = G * cos(a)

        // Top edge lifted (+Y higher): pitch > 0, bubble moves UP (-canvasY).
        val topUp = LevelMath.fromGravity(0.0, +s, c)
        assertEquals(5.0, topUp.pitchDeg, 1e-6)
        assertEquals(0.0, topUp.rollDeg, 1e-6)
        val (topX, topY) = surfaceBubbleNormalizedOffset(topUp.pitchDeg, topUp.rollDeg)
        assertEquals(0f, topX, 1e-5f)
        assertTrue(topY < 0f, "top-up tilt must move bubble toward top of screen (-y), got $topY")

        // Bottom edge lifted (-Y higher): pitch < 0, bubble moves DOWN (+canvasY).
        val bottomUp = LevelMath.fromGravity(0.0, -s, c)
        assertEquals(-5.0, bottomUp.pitchDeg, 1e-6)
        assertEquals(0.0, bottomUp.rollDeg, 1e-6)
        val (botX, botY) = surfaceBubbleNormalizedOffset(bottomUp.pitchDeg, bottomUp.rollDeg)
        assertEquals(0f, botX, 1e-5f)
        assertTrue(botY > 0f, "bottom-up tilt must move bubble toward bottom of screen (+y), got $botY")

        // Right edge lifted (+X higher): roll > 0, bubble moves RIGHT (+canvasX).
        val rightUp = LevelMath.fromGravity(+s, 0.0, c)
        assertEquals(0.0, rightUp.pitchDeg, 1e-6)
        assertEquals(5.0, rightUp.rollDeg, 1e-6)
        val (rightX, rightY) = surfaceBubbleNormalizedOffset(rightUp.pitchDeg, rightUp.rollDeg)
        assertTrue(rightX > 0f, "right-up tilt must move bubble toward right of screen (+x), got $rightX")
        assertEquals(0f, rightY, 1e-5f)

        // Left edge lifted (-X higher): roll < 0, bubble moves LEFT (-canvasX).
        val leftUp = LevelMath.fromGravity(-s, 0.0, c)
        assertEquals(0.0, leftUp.pitchDeg, 1e-6)
        assertEquals(-5.0, leftUp.rollDeg, 1e-6)
        val (leftX, leftY) = surfaceBubbleNormalizedOffset(leftUp.pitchDeg, leftUp.rollDeg)
        assertTrue(leftX < 0f, "left-up tilt must move bubble toward left of screen (-x), got $leftX")
        assertEquals(0f, leftY, 1e-5f)
    }

    @Test
    fun `flat surface bubble floats uphill across all display rotations face up and face down`() {
        val a = Math.toRadians(6.0)
        val s = G * sin(a)
        val c = G * cos(a)
        val tilts = listOf(
            "top-up" to Triple(0.0, +s, c),
            "bottom-up" to Triple(0.0, -s, c),
            "right-up" to Triple(+s, 0.0, c),
            "left-up" to Triple(-s, 0.0, c),
            "top-right-up" to Triple(+s, +s, c),
            "bottom-left-up" to Triple(-s, -s, c),
        )
        for (zSign in listOf(1.0, -1.0)) {
            for (displayRot in listOf(0, 90, 180, 270)) {
                for ((label, vec) in tilts) {
                    val (sx, sy, szAbs) = vec
                    val sz = zSign * szAbs
                    val r = LevelMath.fromGravity(sx, sy, sz, displayRotationDeg = displayRot)
                    assertTrue(r.isFlat, "$label disp=$displayRot zSign=$zSign should be flat")
                    val (cu, cv) = surfaceBubbleNormalizedOffset(r.pitchDeg, r.rollDeg)
                    val (bx, by) = canvasToDevice(cu.toDouble(), cv.toDouble(), displayRot)
                    // Physical bubble direction in device (X, Y) must align with uphill (sx, sy).
                    val cosSim = (bx * sx + by * sy) / (hypot(bx, by) * hypot(sx, sy))
                    assertTrue(
                        cosSim > 0.999,
                        "flat $label disp=$displayRot zSign=$zSign bubble inverted/misaligned: cosSim=$cosSim",
                    )
                }
            }
        }
    }

    @Test
    fun `edge bubble floats toward the higher end in all four held orientations and all display rotations`() {
        val orientations = listOf(
            0.0 to HeldOrientation.Portrait,
            90.0 to HeldOrientation.LandscapeLeft,
            180.0 to HeldOrientation.PortraitUpsideDown,
            270.0 to HeldOrientation.LandscapeRight,
        )
        for ((rot, expectedOrientation) in orientations) {
            for (errorDeg in listOf(5.0, -5.0)) {
                val (sx, sy, sz) = standingGravity(rot, errorDeg)
                for (displayRot in listOf(0, 90, 180, 270)) {
                    val r = LevelMath.fromGravity(sx, sy, sz, displayRotationDeg = displayRot)
                    assertTrue(!r.isFlat)
                    assertEquals(expectedOrientation, r.orientation, "rot=$rot err=$errorDeg disp=$displayRot")
                    assertEquals(errorDeg, r.edgeAngleDeg, 1e-6, "rot=$rot err=$errorDeg disp=$displayRot")

                    val uiRot = LevelMath.uiRotation(r.quadrant, displayRot)
                    val n = edgeBubbleNormalizedOffset(r.edgeAngleDeg).toDouble()
                    val (cu, cv) = rotateCanvas(n, 0.0, uiRot)
                    val (bx, by) = canvasToDevice(cu, cv, displayRot)
                    // Bubble displacement (bx, by) must have positive projection onto world-up (sx, sy).
                    val dot = bx * sx + by * sy
                    assertTrue(
                        dot > 0.0,
                        "edge rot=$rot err=$errorDeg disp=$displayRot uiRot=$uiRot bubble moved downhill: dot=$dot",
                    )
                }
            }
        }
    }

    @Test
    fun `ui rotation cancels out when autorotate followed the device`() {
        // Device on its left side (quadrant 1) and the activity rotated with it:
        // nothing left to correct.
        assertEquals(0f, LevelMath.uiRotation(quadrant = 1, displayRotationDeg = 90))
        assertEquals(0f, LevelMath.uiRotation(quadrant = 2, displayRotationDeg = 180))
        assertEquals(0f, LevelMath.uiRotation(quadrant = 3, displayRotationDeg = 270))
    }

    @Test
    fun `ui rotation compensates when autorotate is off`() {
        // Device on its left side but the activity stayed in portrait, so the bubble
        // has to be turned by the full quarter to stay horizontal in the world.
        assertEquals(90f, LevelMath.uiRotation(quadrant = 1, displayRotationDeg = 0))
        assertEquals(180f, LevelMath.uiRotation(quadrant = 2, displayRotationDeg = 0))
        assertEquals(270f, LevelMath.uiRotation(quadrant = 3, displayRotationDeg = 0))
    }

    @Test
    fun `ui rotation stays in range for negative quadrants`() {
        val v = LevelMath.uiRotation(quadrant = -1, displayRotationDeg = 0)
        assertTrue(v in 0f..359f, "got $v")
    }
}
