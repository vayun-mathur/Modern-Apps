package com.vayunmathur.camera.domain

/**
 * The single rotation decision for every capture artefact.
 *
 * The activity is portrait-locked, so the window display rotation
 * (`Surface.ROTATION_*`) is always 0 and cannot describe how the user is
 * holding the phone. Capture rotation must instead be derived from the
 * physical device orientation (the quadrant the
 * `OrientationEventListener` reports, the same source CameraX
 * auto-rotation used) combined with the lens's `SENSOR_ORIENTATION`
 * from its characteristics:
 *
 * - BACK: `(sensor - display + 360) % 360`
 * - FRONT: `(sensor + display) % 360` (mirroring is a separate flag)
 *
 * This is exactly [AnalysisRotation]'s formula; stills, analysis,
 * Motion Photo and video all consume this one decision so they can
 * never disagree. Preview/metering are a different space (the locked
 * window) and keep using the window rotation — see `PreviewTransform`.
 *
 * Metadata convention (one per format, never double-applied):
 * - JPEG / JPEG_R: pixels stay sensor-oriented, EXIF Orientation
 *   carries the rotation (plus the flip for a mirrored front still).
 * - AVIF: pixels are baked upright (rotated, and mirrored when the
 *   source pixels were not yet), EXIF Orientation reads Normal and
 *   no `irot` box is written.
 * - MP4 (video / slo-mo / Motion Photo clip): pixels stay
 *   sensor-oriented, the muxer orientation hint carries the rotation.
 * - Processed RGB outputs (night merge, panorama): pixels are baked
 *   upright before encoding, so they carry no rotation tag.
 */
object CaptureRotation {

    /** Normalises any degree value into `0..359`. */
    fun normalize(degrees: Int): Int = ((degrees % 360) + 360) % 360

    /**
     * Clockwise degrees a sensor-oriented frame must be rotated to sit
     * upright for [displayRotationDegrees] (the physical display
     * rotation, `Surface.ROTATION_* * 90` in an unlocked window).
     */
    fun rotationDegrees(
        sensorOrientationDegrees: Int,
        displayRotationDegrees: Int,
        facing: LensFacing?,
    ): Int = AnalysisRotation.rotationDegrees(
        sensorOrientationDegrees, displayRotationDegrees, facing,
    )

    /**
     * Physical display rotation for the icon rotation the portrait-
     * locked UI maintains: icons rotate by `Modifier.rotate(icon)`
     * (clockwise) to stay upright for the user, which is the inverse
     * of the display rotation an unlocked window would report. E.g.
     * holding the phone 90° clockwise gives icon rotation 270 and
     * display rotation 90.
     */
    fun displayRotationDegrees(iconRotationDegrees: Int): Int =
        (360 - normalize(iconRotationDegrees)) % 360

    /**
     * Physical display rotation quadrant for an
     * `OrientationEventListener` angle (0..359, -1 = unknown), or null
     * when unknown so the caller keeps the last rotation. The angle
     * grows clockwise from the natural orientation, which is exactly
     * the display-rotation convention above.
     */
    fun displayRotationForOrientationAngle(orientation: Int): Int? = when {
        orientation < 0 -> null
        orientation in 45..134 -> 90
        orientation in 135..224 -> 180
        orientation in 225..314 -> 270
        else -> 0
    }

    // EXIF Orientation values (mirroring androidx.exifinterface constants,
    // kept as plain ints so this file stays Android-free).
    const val EXIF_NORMAL = 1
    const val EXIF_FLIP_HORIZONTAL = 2
    const val EXIF_ROTATE_180 = 3
    const val EXIF_FLIP_VERTICAL = 4
    const val EXIF_TRANSPOSE = 5
    const val EXIF_ROTATE_90 = 6
    const val EXIF_TRANSVERSE = 7
    const val EXIF_ROTATE_270 = 8

    /**
     * EXIF Orientation for a still whose display rotation is
     * [rotationDegrees]. When [pixelsAlreadyMirrored] is true the
     * bitmap was already flipped in sensor space, and flip ∘ rotate
     * does not commute: the tag must carry rotate(-θ) alone. When the
     * pixels are still raw sensor pixels and [mirrored] is set, the
     * tag itself must carry the rotate-then-flip combination.
     */
    fun exifOrientation(
        rotationDegrees: Int,
        mirrored: Boolean,
        pixelsAlreadyMirrored: Boolean,
    ): Int {
        val rotation = normalize(rotationDegrees)
        if (pixelsAlreadyMirrored) {
            return pureRotationExif((360 - rotation) % 360)
        }
        if (!mirrored) return pureRotationExif(rotation)
        return when (rotation) {
            90 -> EXIF_TRANSPOSE
            180 -> EXIF_FLIP_VERTICAL
            270 -> EXIF_TRANSVERSE
            else -> EXIF_FLIP_HORIZONTAL
        }
    }

    private fun pureRotationExif(rotation: Int): Int = when (rotation) {
        90 -> EXIF_ROTATE_90
        180 -> EXIF_ROTATE_180
        270 -> EXIF_ROTATE_270
        else -> EXIF_NORMAL
    }
}
