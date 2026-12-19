package com.vayunmathur.measure.domain

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure gravity-to-tilt maths, split out from the sensor plumbing so every device
 * orientation can be unit tested without physically turning a phone.
 */
object LevelMath {
    /** |z| this close to 1 g means the screen faces up or down. */
    const val FLAT_GRAVITY_THRESHOLD = 8.0

    /** Level reading derived from gravity: pitch, roll, edge angle, quadrant, flatness, and held orientation. */
    data class Reading(
        val pitchDeg: Double,
        val rollDeg: Double,
        val edgeAngleDeg: Double,
        val quadrant: Int,
        val isFlat: Boolean,
        val orientation: HeldOrientation,
    )

    /**
     * Derives flat surface pitch/roll and upright edge level readings from Android's
     * `TYPE_GRAVITY` (or static `TYPE_ACCELEROMETER`) vector, which points physically
     * upward toward the sky in the device frame (+X right edge, +Y top edge, +Z out of screen).
     *
     * @param x sensor X component (positive when the right edge is higher than the left)
     * @param y sensor Y component (positive when the top edge is higher than the bottom)
     * @param z sensor Z component (positive when the screen faces up)
     * @param displayRotationDeg display rotation in degrees (0, 90, 180, 270) so flat
     *   [Reading.pitchDeg] and [Reading.rollDeg] align with the screen axes.
     */
    fun fromGravity(
        x: Double,
        y: Double,
        z: Double,
        displayRotationDeg: Int = 0,
    ): Reading {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) {
            return Reading(0.0, 0.0, 0.0, 0, false, HeldOrientation.Portrait)
        }
        // Project device-frame world-up (x, y) onto the rotated display's (right, up) axes so
        // positive pitch always means the top of the screen is higher and positive roll always
        // means the right of the screen is higher.
        val (screenRight, screenUp) =
            when (((displayRotationDeg % FULL_CIRCLE_DEG) + FULL_CIRCLE_DEG) % FULL_CIRCLE_DEG) {
                QUARTER_TURN_DEG -> -y to x
                HALF_TURN_DEG -> -x to -y
                THREE_QUARTER_TURN_DEG -> y to -x
                else -> x to y
            }
        val pitch = Math.toDegrees(atan2(screenUp, sqrt(screenRight * screenRight + z * z)))
        val roll = Math.toDegrees(atan2(screenRight, sqrt(screenUp * screenUp + z * z)))

        // In-plane world-up angle in device coordinates: 0 upright portrait (0, +g),
        // 90 landscape left (+g, 0), ±180 upside down (0, -g), -90 landscape right (-g, 0).
        // Uses the gravity vector alone and never the display rotation, which is what
        // makes the reading independent of whether auto-rotate is enabled.
        val inPlane = Math.toDegrees(atan2(x, y))
        val quadrant = (inPlane / QUARTER_TURN_DEG).roundToInt()
        val edge = inPlane - quadrant * QUARTER_TURN_DEG

        val flat = abs(z) > FLAT_GRAVITY_THRESHOLD
        val orientation =
            if (flat) {
                HeldOrientation.Flat
            } else {
                when (((quadrant % QUADRANTS) + QUADRANTS) % QUADRANTS) {
                    1 -> HeldOrientation.LandscapeLeft
                    2 -> HeldOrientation.PortraitUpsideDown
                    3 -> HeldOrientation.LandscapeRight
                    else -> HeldOrientation.Portrait
                }
            }

        return Reading(pitch, roll, edge, quadrant, flat, orientation)
    }

    /**
     * How far to rotate the edge bubble so it reads horizontally in the real world.
     *
     * With auto-rotate on, the activity has already turned with the device and no
     * correction is needed. With it off, the activity stays put while the device turns,
     * and the difference is exactly what has to be undone.
     */
    fun uiRotation(
        quadrant: Int,
        displayRotationDeg: Int,
    ): Float {
        val deviceDeg = ((quadrant % QUADRANTS) + QUADRANTS) % QUADRANTS * QUARTER_TURN_DEG
        return (((deviceDeg - displayRotationDeg) % FULL_CIRCLE_DEG + FULL_CIRCLE_DEG) % FULL_CIRCLE_DEG).toFloat()
    }

    private const val QUARTER_TURN_DEG = 90
    private const val HALF_TURN_DEG = 180
    private const val THREE_QUARTER_TURN_DEG = 270
    private const val FULL_CIRCLE_DEG = 360
    private const val QUADRANTS = 4
}
