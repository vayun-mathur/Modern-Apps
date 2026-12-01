package com.vayunmathur.camera.platform.camera2

/**
 * Zoom resolution for the Camera2 recording engine's `TEMPLATE_RECORD`
 * request.
 *
 * The preview session resolves zoom through [Camera2Controls] (the
 * `CONTROL_ZOOM_RATIO` key when the HAL honours it, a centred
 * `SCALER_CROP_REGION` otherwise, clamped to the lens range). The recording
 * engine owns a *different* CameraDevice/session once recording starts —
 * the preview session is torn down at the record press — so it must resolve
 * the same user ratio through the same rules or the recorded framing
 * silently snaps back to 1x while the viewfinder (and the zoom bar) still
 * show the zoomed framing. This is the recording half of that contract:
 * pure, so the clamp/fallback rules are unit-tested without a HAL.
 */
object RecordingZoomPolicy {

    /**
     * Resolves [requestedRatio] against [snapshot] exactly as the preview
     * does, returning only the zoom fields of the resolved params. A null
     * snapshot (characteristics unreadable) keeps the request on the
     * zoom-ratio key at the unclamped-but-sane ratio: still better than
     * dropping the user's framing to 1x, and the HAL clamps what it cannot
     * honour.
     */
    fun resolve(requestedRatio: Float, snapshot: LensCharacteristicsSnapshot?): ResolvedRequestParams {
        val sane = if (requestedRatio.isFinite() && requestedRatio > 0f) requestedRatio else 1f
        if (snapshot == null) {
            return ResolvedRequestParams(
                zoomRatio = sane,
                cropRegion = null,
                flashMode = android.hardware.camera2.CameraMetadata.FLASH_MODE_OFF,
                aeExposureCompensationSteps = 0,
                afRegions = emptyList(),
                aeRegions = emptyList(),
                meteringActive = false,
            )
        }
        return Camera2Controls.resolve(Camera2ControlState(zoomRatio = sane), snapshot)
    }

    /** The clamped ratio a recording at [requestedRatio] will actually use. */
    fun clampedRatio(requestedRatio: Float, snapshot: LensCharacteristicsSnapshot?): Float {
        val sane = if (requestedRatio.isFinite() && requestedRatio > 0f) requestedRatio else 1f
        if (snapshot == null) return sane
        return sane.coerceIn(snapshot.minZoomRatio, snapshot.maxZoomRatio)
    }
}
