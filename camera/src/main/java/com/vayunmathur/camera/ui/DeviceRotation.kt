package com.vayunmathur.camera.ui

import com.vayunmathur.camera.domain.CaptureRotation

// Pure rotation-in-place helpers for the portrait-locked camera: control
// placement stays identical in portrait and landscape; only glyphs rotate via
// Modifier.rotate, matching the physical DisplayRotation with zero inversion.

/**
 * Maps an `OrientationEventListener` clockwise angle (`0..359`, or `< 0` for
 * `ORIENTATION_UNKNOWN`) to the icon / physical display rotation in degrees.
 * Returns null for an unknown angle so the caller keeps the last rotation.
 */
internal fun deviceRotationForOrientation(orientation: Int): Int? =
    CaptureRotation.displayRotationForOrientationAngle(orientation)

/**
 * Hysteresis-stabilised icon / physical display rotation after an
 * `OrientationEventListener` angle, delegated directly to [CaptureRotation].
 */
internal fun stableDeviceRotationForOrientation(
    orientation: Int,
    currentIconRotation: Int,
): Int? =
    CaptureRotation.stableDisplayRotationForOrientationAngle(
        orientation = orientation,
        currentDisplayRotationDegrees = currentIconRotation,
    )

/**
 * Whether the capture controls rearrange side-by-side for [deviceRotation].
 * Always false: rotating the phone never moves controls; only icons rotate.
 */
internal fun captureControlsSideBySide(deviceRotation: Int): Boolean {
    require(deviceRotation == 0 || deviceRotation == 90 || deviceRotation == 180 || deviceRotation == 270) {
        "deviceRotation must be a quadrant, was $deviceRotation"
    }
    return false
}
