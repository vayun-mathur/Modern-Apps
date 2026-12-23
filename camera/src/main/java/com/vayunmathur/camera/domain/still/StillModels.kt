package com.vayunmathur.camera.domain.still

import com.vayunmathur.camera.domain.AspectCrop
import com.vayunmathur.camera.domain.CaptureRotation
import com.vayunmathur.camera.domain.StillDimensions
import com.vayunmathur.camera.domain.StillFormat

/**
 * Pixel orientation of an in-memory still buffer or bitmap.
 *
 * Making orientation an explicit type guarantees that pixels are transformed
 * from [Sensor] to [Upright] at most once, preventing double-rotation and
 * lost front-camera mirroring across capture paths.
 */
sealed interface PixelOrientation {
    /** Normalized clockwise rotation in degrees (`0`, `90`, `180`, or `270`). */
    val normalizedRotationDegrees: Int

    /** Whether horizontal mirroring still needs to be applied to match preview. */
    val isMirrored: Boolean

    /** True when pixels require a rotation and/or mirror transform to become upright. */
    val requiresPixelTransform: Boolean

    /** EXIF Orientation tag (`1..8`) describing these pixels. */
    val exifTag: Int

    /** True when transforming to upright swaps width and height (`90` or `270`). */
    val isQuarterTurn: Boolean

    /** Pixels are already oriented upright and mirrored as intended. */
    data object Upright : PixelOrientation {
        override val normalizedRotationDegrees: Int = 0
        override val isMirrored: Boolean = false
        override val requiresPixelTransform: Boolean = false
        override val exifTag: Int = CaptureRotation.EXIF_NORMAL
        override val isQuarterTurn: Boolean = false
    }

    /** Raw sensor-oriented pixels requiring [rotationDegrees] clockwise and optional [mirrored] flip. */
    data class Sensor(
        val rotationDegrees: Int,
        val mirrored: Boolean,
    ) : PixelOrientation {
        override val normalizedRotationDegrees: Int
            get() = CaptureRotation.normalize(rotationDegrees)

        override val isMirrored: Boolean
            get() = mirrored

        override val requiresPixelTransform: Boolean
            get() = normalizedRotationDegrees != 0 || mirrored

        override val exifTag: Int
            get() =
                CaptureRotation.exifOrientation(
                    rotationDegrees = rotationDegrees,
                    mirrored = mirrored,
                    pixelsAlreadyMirrored = false,
                )

        override val isQuarterTurn: Boolean
            get() {
                val deg = normalizedRotationDegrees
                return deg == QUARTER_TURN_CW || deg == QUARTER_TURN_CCW
            }
    }

    /** Quarter-turn degree constants. */
    companion object {
        private const val QUARTER_TURN_CW = 90
        private const val QUARTER_TURN_CCW = 270
    }
}

/**
 * Pure still aspect-ratio targets expressed as portrait-UI `widthRatio:heightRatio`
 * so the saved still matches the viewfinder framing box.
 */
enum class CameraAspectRatio(
    val widthRatio: Int,
    val heightRatio: Int,
) {
    RATIO_1_1(1, 1),
    RATIO_4_3(3, 4),
    RATIO_3_2(2, 3),
    RATIO_16_9(9, 16),
    ;

    /**
     * True when centre-cropping a frame of [frameDimensions] at [orientation]
     * materially trims pixels relative to the full frame. Minor macroblock-
     * alignment rounding on native sensor outputs (e.g. 4080x3072 vs exact 4:3,
     * <1% aspect delta) is treated as already matching so HAL pass-through and
     * Ultra HDR gain maps are preserved.
     */
    fun requiresCrop(
        frameDimensions: StillDimensions,
        orientation: PixelOrientation,
    ): Boolean {
        val rect =
            AspectCrop.centerCropRect(
                frameWidth = frameDimensions.width,
                frameHeight = frameDimensions.height,
                rotationDegrees = orientation.normalizedRotationDegrees,
                displayRatioWidth = widthRatio,
                displayRatioHeight = heightRatio,
            ) ?: return false
        if (rect.isFullFrame(frameDimensions.width, frameDimensions.height)) return false
        val displayW = if (orientation.isQuarterTurn) frameDimensions.height else frameDimensions.width
        val displayH = if (orientation.isQuarterTurn) frameDimensions.width else frameDimensions.height
        val actualAspect = displayW.toFloat() / displayH.toFloat()
        val shortSide = minOf(widthRatio, heightRatio).toFloat()
        val longSide = maxOf(widthRatio, heightRatio).toFloat()
        val targetAspect =
            if (displayW >= displayH) {
                longSide / shortSide
            } else {
                shortSide / longSide
            }
        return kotlin.math.abs(actualAspect - targetAspect) > ASPECT_MATCH_TOLERANCE
    }

    /** Tolerance separating macroblock-rounded native outputs from distinct ratios. */
    companion object {
        private const val ASPECT_MATCH_TOLERANCE = 0.01f
    }
}

/** Warmth and shadow-lift adjustments baked into processed stills. */
data class ColorAdjustments(
    val warmth: Float = 0f,
    val shadows: Float = 0f,
) {
    /** True when both sliders are at neutral zero. */
    val isIdentity: Boolean get() = warmth == 0f && shadows == 0f

    /** Default neutral colour-adjustment instance. */
    companion object {
        val NONE = ColorAdjustments()
    }
}

/** Pure geographic coordinates captured for EXIF geotagging (no Android Location dependency). */
data class CaptureCoordinates(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double? = null,
    val accuracy: Float? = null,
)

/** Container source tag produced by the capture hardware. */
enum class StillSourceTag {
    JPEG,
    ULTRA_HDR_JPEG_R,
}

/**
 * Pure metadata recorded at shutter time for a captured still.
 * Drives EXIF timestamps, GPS tagging, filename stamping, and MediaStore `DATE_TAKEN`.
 */
data class CapturedStillMeta(
    val timestampMs: Long,
    val location: CaptureCoordinates? = null,
    val tag: StillSourceTag = StillSourceTag.JPEG,
)

/**
 * Declarative specification of how one captured still should be processed and encoded.
 */
data class StillProcessingSpec(
    val format: StillFormat,
    val cropAspect: CameraAspectRatio? = null,
    val colorAdjustments: ColorAdjustments = ColorAdjustments.NONE,
    val portraitBokeh: Boolean = false,
    val isUltraHdrSource: Boolean = false,
    val motionPhotoEnabled: Boolean = false,
    val portraitBlurStrength: Float = DEFAULT_BLUR_STRENGTH,
) {
    /** True when portrait bokeh or colour adjustments must be rendered onto decoded pixels. */
    val requiresPixelEdit: Boolean
        get() = portraitBokeh || !colorAdjustments.isIdentity

    /** Default portrait bokeh blur strength. */
    companion object {
        const val DEFAULT_BLUR_STRENGTH = 0.5f
    }
}

/** Execution route chosen deterministically by [planStillPipeline]. */
enum class StillSaveStage {
    /** Byte-preserving JPEG / JPEG_R landing: stamp EXIF (+ optional motion trailer) without decoding. */
    PASS_THROUGH_JPEG,

    /** Decode pixels, orient upright once, apply crop/bokeh/colour, and encode via StillEncoder. */
    DECODED_PIPELINE,

    /** Decode JPEG_R + extract gain map, then encode Ultra HDR `tmap` AVIF (JPEG_R fallback on failure). */
    ULTRA_HDR_AVIF,
}

/**
 * Deterministically chooses the single execution stage for a captured still.
 *
 * Rules:
 * 1. Any pixel edit (portrait bokeh, warmth/shadows) or non-full-frame aspect crop
 *    forces [StillSaveStage.DECODED_PIPELINE] (trading any Ultra HDR gain map for the edit).
 * 2. When [StillProcessingSpec.format] is [StillFormat.AVIF] and [avifAvailable] is true:
 *    - An Ultra HDR source with a usable gain map ([hasGainMap] = true) takes [StillSaveStage.ULTRA_HDR_AVIF].
 *    - An Ultra HDR source without a usable gain map ([hasGainMap] = false) stays on
 *      [StillSaveStage.PASS_THROUGH_JPEG] so HDR is never silently downgraded to SDR AVIF.
 *    - A non-HDR source takes [StillSaveStage.DECODED_PIPELINE] (or [StillSaveStage.ULTRA_HDR_AVIF]
 *      if [hasGainMap] is true).
 * 3. Plain JPEG (or AVIF when [avifAvailable] is false) with no edits/crop takes
 *    [StillSaveStage.PASS_THROUGH_JPEG] so HAL JPEG / JPEG_R bytes and gain maps stay intact.
 */
fun planStillPipeline(
    spec: StillProcessingSpec,
    orientation: PixelOrientation,
    hasGainMap: Boolean,
    frameDimensions: StillDimensions? = null,
    avifAvailable: Boolean = true,
): StillSaveStage {
    val needsCrop =
        spec.cropAspect?.let { aspect ->
            if (frameDimensions?.isValid == true) {
                aspect.requiresCrop(frameDimensions, orientation)
            } else {
                true
            }
        } ?: false

    if (spec.requiresPixelEdit || needsCrop) {
        return StillSaveStage.DECODED_PIPELINE
    }

    if (spec.format == StillFormat.AVIF && avifAvailable) {
        return when {
            hasGainMap -> StillSaveStage.ULTRA_HDR_AVIF
            spec.isUltraHdrSource -> StillSaveStage.PASS_THROUGH_JPEG
            else -> StillSaveStage.DECODED_PIPELINE
        }
    }

    return StillSaveStage.PASS_THROUGH_JPEG
}
