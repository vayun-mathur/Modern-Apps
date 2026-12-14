package com.vayunmathur.camera.platform

/**
 * True for the modes that may only ever use the back camera:
 * PANORAMA / PHOTOSPHERE (stitched from back-lens frames; a front-lens
 * sweep has no usable stitch geometry) and SLOW_MO (true HFR is
 * back-camera only). Entering one forces the back lens, flipping is a
 * no-op inside one, and the UI offers no flip button there.
 */
internal fun CameraMode.isBackCameraOnly(): Boolean =
    this == CameraMode.PANORAMA || this == CameraMode.PHOTOSPHERE || this == CameraMode.SLOW_MO
