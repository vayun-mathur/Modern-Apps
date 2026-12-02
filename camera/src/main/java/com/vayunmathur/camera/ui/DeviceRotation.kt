package com.vayunmathur.camera.ui

/**
 * Pure rotation-in-place helpers for the portrait-locked camera.
 *
 * The activity never rotates (see AndroidManifest `screenOrientation="portrait"`),
 * so the window, and therefore every control's placement, is identical in
 * portrait and landscape. What changes with the physical device is only the
 * glyph orientation: [deviceRotationForOrientation] maps the sensor angle from
 * `OrientationEventListener` onto the quadrant the on-screen icons must rotate
 * to (via `Modifier.rotate`). Capture output rotation derives from the same
 * physical quadrant via `domain.CaptureRotation` (the locked window's
 * display rotation is always 0 and cannot describe the holding).
 */

/**
 * Maps an `OrientationEventListener` angle (0..359, or
 * `ORIENTATION_UNKNOWN` = -1) to the icon rotation in degrees clockwise.
 * Returns null for an unknown angle so the caller keeps the last rotation
 * instead of snapping back to upright.
 */
internal fun deviceRotationForOrientation(orientation: Int): Int? = when {
    orientation < 0 -> null
    orientation in 45..134 -> 270
    orientation in 135..224 -> 180
    orientation in 225..314 -> 90
    else -> 0
}

/**
 * Clockwise degrees the live preview *display* rotates for an
 * `OrientationEventListener` angle, or null when unknown (keep the last
 * rotation). This is the same physical-orientation source and quadrant
 * as the icon rotation ([deviceRotationForOrientation]) and as capture
 * rotation (`CaptureRotation.displayRotationForOrientationAngle` — the
 * two are exact inverses via `CaptureRotation.displayRotationDegrees`),
 * NOT the window display rotation, which is always 0 in this
 * portrait-locked activity. Display-only: rotating the preview view
 * never touches the session, so captures keep their single
 * `CaptureRotation` decision (EXIF/muxer) with no double application.
 */
internal fun previewRotationForOrientation(orientation: Int): Int? =
    deviceRotationForOrientation(orientation)

/**
 * Uniform scale that keeps a [width]x[height] preview covering its box
 * while the display rotates it by [rotationDegrees] (clockwise) in
 * place: the rotated content's bounding box must still cover the
 * unrotated box on both axes. 1 at 0/180 for a square box; for a
 * 90/270 turn it is `max(w/h, h/w)`. Pure so the mapping is testable.
 */
internal fun previewCoverScale(rotationDegrees: Float, width: Float, height: Float): Float {
    if (width <= 0f || height <= 0f || !rotationDegrees.isFinite()) return 1f
    val rad = Math.toRadians(rotationDegrees.toDouble())
    val cos = kotlin.math.abs(kotlin.math.cos(rad)).toFloat()
    val sin = kotlin.math.abs(kotlin.math.sin(rad)).toFloat()
    val boundW = width * cos + height * sin
    val boundH = width * sin + height * cos
    return maxOf(boundW / width, boundH / height).coerceAtLeast(1f)
}

/**
 * Whether the capture controls (shutter row + mode/bottom rows) rearrange
 * side-by-side for [deviceRotation]. Always false: rotating the phone must
 * never move a control — the shutter stays centred at the bottom, the mode
 * row stays under it, and the bottom bar keeps its slots; only the icons
 * inside those slots rotate. A layout switch keyed on rotation (or on the
 * window widening that a rotating activity would cause) is the regression
 * this guards.
 */
internal fun captureControlsSideBySide(deviceRotation: Int): Boolean {
    require(deviceRotation == 0 || deviceRotation == 90 || deviceRotation == 180 || deviceRotation == 270) {
        "deviceRotation must be a quadrant, was $deviceRotation"
    }
    return false
}
