package com.vayunmathur.camera.domain

import kotlin.math.abs

/**
 * Clockwise physical device orientation angle reported by Android's
 * `OrientationEventListener` (`0..359`, or `< 0` for `ORIENTATION_UNKNOWN`):
 * - `0°`: natural portrait (top edge up)
 * - `90°`: rotated 90° clockwise (right edge down)
 * - `180°`: upside down (bottom edge up)
 * - `270°`: rotated 90° counter-clockwise (left edge down)
 *
 * Distinct from [DisplayRotation], which measures counter-clockwise rotation
 * (`Surface.ROTATION_* * 90`, equal to `(360 - degrees) % 360`).
 */
@JvmInline
value class DeviceOrientationAngle(
    val degrees: Int,
) {
    /** True when the sensor reported `ORIENTATION_UNKNOWN` (`< 0`). */
    val isUnknown: Boolean get() = degrees < 0

    /** Hard physical [DisplayRotation] quadrant, or null when [isUnknown]. */
    fun toDisplayRotation(): DisplayRotation? {
        if (isUnknown) return null
        val norm = CaptureRotation.normalize(degrees)
        return when (norm) {
            in 45..134 -> DisplayRotation.ROTATION_270
            in 135..224 -> DisplayRotation.ROTATION_180
            in 225..314 -> DisplayRotation.ROTATION_90
            else -> DisplayRotation.ROTATION_0
        }
    }

    /**
     * Hysteresis-stabilised physical [DisplayRotation] quadrant.
     *
     * Unknown angles keep [current]. A first known angle commits immediately.
     * A new quadrant commits only once the clockwise angle is at least
     * [CaptureRotation.QUADRANT_HYSTERESIS_DEGREES] past its boundary
     * (within `45 - hysteresis` of the candidate quadrant's clockwise centre).
     */
    fun toStableDisplayRotation(current: DisplayRotation?): DisplayRotation? {
        if (isUnknown) return current
        val norm = CaptureRotation.normalize(degrees)
        val candidate = DeviceOrientationAngle(norm).toDisplayRotation() ?: return null
        if (current == null || candidate == current) return candidate
        val candidateCentre = candidate.deviceOrientationCentreDegrees
        val centreOffset = ((CaptureRotation.normalize(norm - candidateCentre) + 540) % 360) - 180
        return if (abs(centreOffset) <= 45 - CaptureRotation.QUADRANT_HYSTERESIS_DEGREES) {
            candidate
        } else {
            current
        }
    }
}

/**
 * Physical counter-clockwise display rotation quadrant (`Surface.ROTATION_* * 90`).
 *
 * In our portrait-locked camera UI, Compose `Modifier.rotate(iconRotation)`
 * counter-rotates icons clockwise by the exact same angle to keep glyphs upright:
 * - Left edge down (90° CCW, `OrientationEventListener = 270°`):
 *   `ROTATION_90`, icon rotates `90°` CW (`iconRotation == displayRotation == 90`).
 * - Right edge down (90° CW, `OrientationEventListener = 90°`):
 *   `ROTATION_270`, icon rotates `270°` CW (`iconRotation == displayRotation == 270`).
 *
 * Making this an explicit enum prevents ever inverting [DisplayRotation] and
 * [DeviceOrientationAngle].
 */
enum class DisplayRotation(
    val degrees: Int,
) {
    ROTATION_0(0),
    ROTATION_90(90),
    ROTATION_180(180),
    ROTATION_270(270),
    ;

    /** Clockwise Compose glyph rotation keeping portrait-locked UI icons upright. */
    val iconRotationDegrees: Int get() = degrees

    /** Clockwise `OrientationEventListener` angle at the centre of this quadrant. */
    val deviceOrientationCentreDegrees: Int get() = (360 - degrees) % 360

    /** Sensor-to-upright clockwise rotation for a lens at this holding. */
    fun sensorToUpright(
        sensorOrientationDegrees: Int,
        facing: LensFacing?,
    ): SensorToUprightRotation =
        SensorToUprightRotation(
            AnalysisRotation.rotationDegrees(sensorOrientationDegrees, degrees, facing),
        )

    companion object {
        /** Maps any degree value (normalized to nearest quadrant) onto [DisplayRotation]. */
        fun fromDegrees(degrees: Int): DisplayRotation =
            when (CaptureRotation.normalize(degrees)) {
                in 45..134 -> ROTATION_90
                in 135..224 -> ROTATION_180
                in 225..314 -> ROTATION_270
                else -> ROTATION_0
            }
    }
}

/**
 * Clockwise degrees (`0`, `90`, `180`, `270`) that sensor-oriented pixels must
 * be rotated to sit upright for the user's holding.
 */
@JvmInline
value class SensorToUprightRotation(
    val degrees: Int,
) {
    /** Normalized degrees in `0..359`. */
    val normalized: Int get() = CaptureRotation.normalize(degrees)

    /** EXIF Orientation tag (`1..8`) describing sensor pixels with this upright rotation. */
    fun exifOrientation(
        mirrored: Boolean,
        pixelsAlreadyMirrored: Boolean = false,
    ): Int = CaptureRotation.exifOrientation(degrees, mirrored, pixelsAlreadyMirrored)
}

/**
 * The single rotation decision for every capture artefact.
 *
 * The activity is portrait-locked, so the window display rotation
 * (`Surface.ROTATION_*`) is always 0 and cannot describe how the user is
 * holding the phone. Capture rotation is derived from the physical
 * [DisplayRotation] stabilised from [DeviceOrientationAngle]
 * (`OrientationEventListener`) combined with the lens's `SENSOR_ORIENTATION`:
 *
 * - BACK: `(sensor - display + 360) % 360` == `(sensor + deviceOrientation) % 360`
 * - FRONT: `(sensor + display) % 360` == `(sensor - deviceOrientation + 360) % 360`
 *   (mirroring is a separate flag)
 *
 * Stills, analysis frames, Motion Photo clips, video and slo-mo muxer hints all
 * consume this one decision so they can never disagree. Preview/metering stay
 * in the locked window coordinate space (`PreviewTransform`).
 *
 * Metadata convention (one per format, never double-applied):
 * - JPEG / JPEG_R: pixels stay sensor-oriented, EXIF Orientation carries the
 *   rotation (plus the flip for a mirrored raw front still).
 * - AVIF: pixels are baked upright (rotated, and mirrored when requested),
 *   EXIF Orientation reads Normal and no `irot` box is written.
 * - MP4 (video / slo-mo / Motion Photo clip): pixels stay sensor-oriented,
 *   the muxer orientation hint carries the rotation.
 * - Processed RGB outputs (night merge, panorama, sphere): pixels are baked
 *   upright before encoding, so they carry EXIF Normal.
 */
object CaptureRotation {
    /** Normalises any degree value into `0..359`. */
    fun normalize(degrees: Int): Int = ((degrees % 360) + 360) % 360

    /**
     * Clockwise degrees a sensor-oriented frame must be rotated to sit upright
     * for [displayRotationDegrees] (counter-clockwise physical display rotation,
     * `Surface.ROTATION_* * 90`).
     */
    fun rotationDegrees(
        sensorOrientationDegrees: Int,
        displayRotationDegrees: Int,
        facing: LensFacing?,
    ): Int =
        AnalysisRotation.rotationDegrees(
            sensorOrientationDegrees,
            displayRotationDegrees,
            facing,
        )

    /**
     * Clockwise degrees a sensor-oriented frame must be rotated to sit upright
     * directly from a [DeviceOrientationAngle] (`OrientationEventListener`), or
     * null when the angle is unknown.
     */
    fun rotationForDeviceOrientation(
        orientation: DeviceOrientationAngle,
        sensorOrientationDegrees: Int,
        facing: LensFacing?,
    ): SensorToUprightRotation? = orientation.toDisplayRotation()?.sensorToUpright(sensorOrientationDegrees, facing)

    /**
     * Physical display rotation for the portrait-locked UI's icon rotation:
     * Compose `Modifier.rotate(icon)` rotates clockwise by the exact same
     * counter-clockwise angle the display moved (`iconRotation == displayRotation`),
     * so this is a normalising identity.
     */
    fun displayRotationDegrees(iconRotationDegrees: Int): Int = normalize(iconRotationDegrees)

    /**
     * Physical [DisplayRotation] degrees (`0`, `90`, `180`, `270`) for an
     * `OrientationEventListener` clockwise angle (`0..359`, `< 0` = unknown),
     * or null when unknown so the caller keeps the last rotation.
     */
    fun displayRotationForOrientationAngle(orientation: Int): Int? =
        DeviceOrientationAngle(orientation).toDisplayRotation()?.degrees

    /**
     * How far past a quadrant boundary (degrees) the device must rotate
     * before the committed display quadrant follows it. Quadrant boundaries
     * sit at 45/135/225/315; with this hysteresis the effective switch points
     * are 55/125, 145/215, 235/305 and 325/35.
     */
    const val QUADRANT_HYSTERESIS_DEGREES = 10

    /**
     * Committed physical display rotation degrees after an
     * `OrientationEventListener` angle, with [QUADRANT_HYSTERESIS_DEGREES]
     * hysteresis. Unknown angles keep [currentDisplayRotationDegrees].
     */
    fun stableDisplayRotationForOrientationAngle(
        orientation: Int,
        currentDisplayRotationDegrees: Int?,
    ): Int? {
        val current = currentDisplayRotationDegrees?.let { DisplayRotation.fromDegrees(it) }
        return DeviceOrientationAngle(orientation).toStableDisplayRotation(current)?.degrees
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
     * EXIF Orientation for a still whose upright rotation is [rotationDegrees].
     * When [pixelsAlreadyMirrored] is true the bitmap was already flipped in
     * sensor space, and flip ∘ rotate does not commute: the tag carries
     * rotate(-θ) alone. When the pixels are still raw sensor pixels and
     * [mirrored] is set, the tag carries the rotate-then-flip combination.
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

    private fun pureRotationExif(rotation: Int): Int =
        when (rotation) {
            90 -> EXIF_ROTATE_90
            180 -> EXIF_ROTATE_180
            270 -> EXIF_ROTATE_270
            else -> EXIF_NORMAL
        }
}
