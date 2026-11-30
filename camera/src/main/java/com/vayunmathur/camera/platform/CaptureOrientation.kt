package com.vayunmathur.camera.platform

import com.vayunmathur.camera.domain.CaptureRotation
import com.vayunmathur.camera.domain.LensFacing

/**
 * Capture-orientation plumbing: the ViewModel's single physical
 * display rotation, pushed to every live capture session so stills,
 * analysis frames and recordings taken at the same moment orient
 * identically. See [CaptureRotation] for the decision itself.
 */

/**
 * Records the physical display rotation (degrees, any value — it is
 * normalised here) and forwards it to the live still/extension
 * sessions. No-op when the quadrant has not changed, so the
 * orientation listener may call this on every sensor event.
 */
internal fun CameraViewModel.setCaptureDisplayRotationDegrees(degrees: Int) {
    val normalized = CaptureRotation.normalize(degrees)
    if (captureDisplayRotationDegrees == normalized) return
    captureDisplayRotationDegrees = normalized
    activeCamera2Session?.setCaptureDisplayRotationDegrees(normalized)
    activeCamera2ExtensionSession?.setCaptureDisplayRotationDegrees(normalized)
}

/**
 * The capture rotation for a lens with [sensorOrientationDegrees] and
 * [facing] at the current physical display rotation — the value a
 * muxer orientation hint (video/slo-mo) must carry, since recordings
 * compute it at record start rather than through a session still.
 */
internal fun CameraViewModel.captureRotationDegrees(
    sensorOrientationDegrees: Int,
    facing: LensFacing?,
): Int = CaptureRotation.rotationDegrees(
    sensorOrientationDegrees, captureDisplayRotationDegrees, facing,
)
