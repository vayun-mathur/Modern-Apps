package com.vayunmathur.camera.platform

import com.vayunmathur.camera.domain.CaptureRotation
import com.vayunmathur.camera.domain.DisplayRotation
import com.vayunmathur.camera.domain.LensFacing

// Capture-orientation plumbing: the ViewModel's single physical DisplayRotation,
// pushed to every live capture session so stills, analysis frames and recordings
// taken at the same moment orient identically. See CaptureRotation.

/**
 * The physical display rotation at this instant, read synchronously on
 * the caller's thread. Every still-capture entry snapshots this once at
 * shutter time and threads it explicitly into the session capture.
 */
internal fun CameraViewModel.captureDisplayRotationSnapshot(): Int = captureDisplayRotationDegrees

/**
 * Records the physical display rotation (degrees, normalized to a quadrant)
 * and forwards it to the live still/extension sessions. No-op when the
 * quadrant has not changed.
 */
internal fun CameraViewModel.setCaptureDisplayRotationDegrees(degrees: Int) {
    val normalized = DisplayRotation.fromDegrees(degrees).degrees
    if (captureDisplayRotationDegrees == normalized) return
    captureDisplayRotationDegrees = normalized
    activeCamera2Session?.setCaptureDisplayRotationDegrees(normalized)
    activeCamera2ExtensionSession?.setCaptureDisplayRotationDegrees(normalized)
}

/**
 * The capture rotation for a lens with [sensorOrientationDegrees] and
 * [facing] at the current physical display rotation — used by video/slo-mo
 * muxer orientation hints and RAW night merges.
 */
internal fun CameraViewModel.captureRotationDegrees(
    sensorOrientationDegrees: Int,
    facing: LensFacing?,
): Int =
    CaptureRotation.rotationDegrees(
        sensorOrientationDegrees,
        captureDisplayRotationDegrees,
        facing,
    )
