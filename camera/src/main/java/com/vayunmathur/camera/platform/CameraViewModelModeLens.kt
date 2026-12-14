package com.vayunmathur.camera.platform


/**
 * Mode and lens actions for [CameraViewModel]: mode switches, lens flip
 * and physical-lens selection. All three rebind the session, so all three
 * are gated while a recording is in flight (the UI explains why). Moved
 * verbatim from the ViewModel as extensions; signatures and behaviour
 * are unchanged.
 */

fun CameraViewModel.switchCameraMode(newMode: CameraMode) {
    // Mid-recording mode switches rebind the session, whose teardown stops the
    // active recording. Unlike the persisted bind-time settings they cannot be
    // deferred (a mode jump on stop would surprise), so the switch is gated
    // while recording; the UI explains why. Same-mode taps stay harmless.
    if ((isRecordingMutable.value || camera2RecordingMutable.value) && newMode != cameraModeMutable.value) return
    val previousMode = cameraModeMutable.value
    // A pending shutter timer belongs to the old mode: firing capturePhoto() into the
    // new session would capture unprompted (and with the wrong use cases bound).
    if (newMode != cameraModeMutable.value) {
        cancelTimerCountdown()
        // A panorama/photosphere sweep belongs to its mode: switching
        // away mid-sweep cancels and clears it instead of leaking its
        // guide dots and frames into the new mode.
        cancelPanoramaSweep()
        resetNightModeDetection()
    }
    // Back-camera-only modes (PANORAMA/PHOTOSPHERE/SLOW_MO); enforce the
    // back lens when entering one. The selected lens must move too, not
    // just the facing flag: Camera2 preview holders key on the selected
    // lens's facing, and a stale front lens there builds a front session
    // that can never configure (the CameraX setup masked this by
    // re-seeking the back lens at bind time).
    if (newMode.isBackCameraOnly()) {
        forceBackLens()
    }
    cameraModeMutable.value = newMode
    // Zoom lock (PANORAMA/PHOTOSPHERE): apply 1x to the still-live
    // session immediately, so no frame is ever previewed/stitched at
    // the stored ratio in between the mode tap and the rebind (whose
    // restoreZoom re-asserts the same). Leaving a locked mode
    // re-applies the stored ratio — it was never overwritten while
    // locked, so the user's Photo/other-mode zoom comes back as-is.
    // With no live session both are no-ops and the next bind applies
    // the same rule via restoreZoom/registerCamera2Session.
    when {
        newMode.isZoomLockedTo1x() ->
            activeCamera2Session?.setZoomRatio(ZOOM_LOCK_RATIO)
        previousMode.isZoomLockedTo1x() && newMode != previousMode -> {
            val session = activeCamera2Session
            if (session != null) {
                restoreZoom(
                    session.characteristics.minZoomRatio,
                    session.characteristics.maxZoomRatio,
                )
            }
        }
    }
}

/**
 * Forces the back lens (facing flag + selected lens + startup persist +
 * night-detection reset) when the current lens is front-facing; no-op on
 * the back lens. Used when entering a back-camera-only mode.
 */
internal fun CameraViewModel.forceBackLens() {
    if (lensFacingMutable.value == android.hardware.camera2.CameraMetadata.LENS_FACING_BACK) return
    lensFacingMutable.value = android.hardware.camera2.CameraMetadata.LENS_FACING_BACK
    selectedLensMutable.value =
        com.vayunmathur.camera.domain.LensSelectionLogic.filterByFacing(
            availableLensesMutable.value,
            com.vayunmathur.camera.domain.LensFacing.BACK,
        ).minByOrNull { it.fallbackPriority }
    selectedLensMutable.value?.let { persistStartupLens(it) }
    resetNightModeDetection()
}

fun CameraViewModel.flipCamera() {
    // Disallow flipping in back-camera-only modes (PANORAMA/PHOTOSPHERE/SLOW_MO).
    if (cameraModeMutable.value.isBackCameraOnly()) return
    // A flip rebinds the session and teardown would stop an active recording
    // (the shutter row already hides flip while recording; this is the backstop).
    if (isRecordingMutable.value || camera2RecordingMutable.value) return
    lensFacingMutable.value = if (lensFacingMutable.value == android.hardware.camera2.CameraMetadata.LENS_FACING_BACK)
        android.hardware.camera2.CameraMetadata.LENS_FACING_FRONT else android.hardware.camera2.CameraMetadata.LENS_FACING_BACK
    // Preserve the lens family across the flip: e.g. UW back -> front lens,
    // tele back -> front lens (front has a single family, anchored at its default).
    val facing = if (lensFacingMutable.value == android.hardware.camera2.CameraMetadata.LENS_FACING_BACK)
        com.vayunmathur.camera.domain.LensFacing.BACK
    else com.vayunmathur.camera.domain.LensFacing.FRONT
    selectedLensMutable.value =
        com.vayunmathur.camera.domain.LensSelectionLogic.filterByFacing(
            availableLensesMutable.value, facing
        ).minByOrNull { it.fallbackPriority }
    selectedLensMutable.value?.let { persistStartupLens(it) }
    resetNightModeDetection()
}

/**
 * Selects a physical lens within the current facing family. The session
 * rebind effect is keyed on [selectedLens], so this triggers a rebind with
 * the filtered selector plus a capability refresh. Unknown lenses are
 * ignored so a stale UI entry can never crash a bind.
 *
 * The Camera2 preview opens the facing's logical camera, so the lens
 * takes effect through zoom: selecting a lens applies its nominal ratio
 * (ultra-wide < 1x, tele > 1x, wide/front back to 1x) to the live
 * session. That is also the only reachability path for a
 * zoom-range-synthesized lens, whose camera id is the logical camera
 * itself. [setZoomRatio] clamps to the bound camera's advertised range
 * and honours the panorama/photosphere 1x lock, so a lens tap can never
 * request a ratio the HAL did not expose.
 */
/** Float tolerance for a committed zoom ratio landing on a lens stop. */
private const val LENS_STOP_MATCH_TOLERANCE = 0.01f

/**
 * Syncs [selectedLens] to the lens whose nominal ratio a committed zoom
 * change landed on (ZoomBar chip/scrub, pinch — all through
 * `setZoomRatio`). Zoom is the only lens-stop UI now, so crossing onto a
 * stop must commit the same lens identity the removed lens pills did:
 * the selection itself, its startup persistence, and the night-detection
 * reset. A ratio between stops leaves the selection alone (it stays the
 * nearest committed stop / facing default).
 *
 * This deliberately does NOT call [selectLens] (which itself calls
 * `setZoomRatio` — that would recurse) and does not re-apply zoom: the
 * caller has already applied [ratio] to the session. No-op when the stop
 * is already selected, while recording (the [selectLens] gate), or in a
 * zoom-locked mode.
 */
internal fun CameraViewModel.syncSelectedLensToZoomStop(ratio: Float) {
    if (cameraModeMutable.value.isZoomLockedTo1x()) return
    if (isRecordingMutable.value || camera2RecordingMutable.value) return
    val facing = if (lensFacingMutable.value == android.hardware.camera2.CameraMetadata.LENS_FACING_BACK)
        com.vayunmathur.camera.domain.LensFacing.BACK
    else com.vayunmathur.camera.domain.LensFacing.FRONT
    val match = availableLensesMutable.value
        .filter { it.facing == facing }
        .filter { kotlin.math.abs(it.nominalZoomRatio - ratio) <= LENS_STOP_MATCH_TOLERANCE }
        .minWithOrNull(
            compareBy(
                { kotlin.math.abs(it.nominalZoomRatio - ratio) },
                { it.fallbackPriority },
            )
        )
        ?: return
    if (match == selectedLensMutable.value) return
    selectedLensMutable.value = match
    persistStartupLens(match)
    resetNightModeDetection()
}

fun CameraViewModel.selectLens(lens: com.vayunmathur.camera.domain.PhysicalLens) {
    // A lens switch rebinds the session and teardown would stop an active
    // recording; gated while recording.
    if (isRecordingMutable.value || camera2RecordingMutable.value) return
    if (lens.facing != (
        if (lensFacingMutable.value == android.hardware.camera2.CameraMetadata.LENS_FACING_BACK)
            com.vayunmathur.camera.domain.LensFacing.BACK
        else com.vayunmathur.camera.domain.LensFacing.FRONT
        )
    ) {
        return
    }
    if (lens !in availableLensesMutable.value) return
    selectedLensMutable.value = lens
    persistStartupLens(lens)
    setZoomRatio(lens.nominalZoomRatio)
    resetNightModeDetection()
}
