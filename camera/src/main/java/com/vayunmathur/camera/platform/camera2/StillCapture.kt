package com.vayunmathur.camera.platform.camera2

import android.hardware.camera2.CameraMetadata
import com.vayunmathur.camera.domain.FlashModePolicy
import com.vayunmathur.camera.domain.FlashResolution
import com.vayunmathur.camera.domain.FlashSetting
import com.vayunmathur.camera.domain.LensFacing

/**
 * Camera2 migration Phase 4a: plain single stills on the Camera2 session.
 *
 * A still is a `TEMPLATE_STILL_CAPTURE` request targeted at a JPEG
 * `ImageReader` surface (the session's second output, alongside preview).
 * This file is the pure half: it resolves the session's current control
 * state (zoom / torch / EV / metering, plus the user's flash setting) into
 * exact request fields, and maps the resulting `CaptureResult` values into
 * the shape the existing save pipeline already consumes for in-memory
 * CameraX captures (`jpegBytes` + `rotationDegrees` + `mirrored`, see
 * `stampStillBytes` / `saveStillBytes`). No reprocess/ZSL ring, RAW,
 * Motion Photo or portrait work lives here — [StillEnginePolicy] keeps
 * those on CameraX.
 */

/** Raw `CaptureResult` values for one still, as read by the driver. */
data class RawStillMetadata(
    val sensorTimestampNs: Long? = null,
    val exposureTimeNs: Long? = null,
    val iso: Int? = null,
    val focalLengthMm: Float? = null,
    val frameNumber: Long? = null,
    val aeState: Int? = null,
    val afState: Int? = null,
    val flashState: Int? = null,
    /** `COLOR_CORRECTION_GAINS` (R, G-even, G-odd, B) for RAW linearisation. */
    val colorCorrectionGains: List<Float>? = null,
)

/**
 * Metadata for one captured still, in the shape the existing save pipeline
 * consumes: the CameraX in-memory paths hand `stampStillBytes` /
 * `writeCaptureExif` a JPEG plus a rotation and a mirror flag; the exposure
 * fields ride along for EXIF/logging parity with what CameraX surfaces via
 * `CaptureResult` interop snapshots (`lastAeIso` / `lastAeExposureNanos`).
 */
data class StillCaptureMetadata(
    /** Clockwise degrees to rotate the sensor JPEG upright (EXIF sense). */
    val rotationDegrees: Int,
    /** True when the saved image must be flipped (front lens, mirrored). */
    val mirrored: Boolean,
    val sensorTimestampNs: Long? = null,
    val exposureTimeNs: Long? = null,
    val iso: Int? = null,
    val focalLengthMm: Float? = null,
    val frameNumber: Long? = null,
)

/** Which still output a [CapturedStill] came from. */
enum class StillOutputTag {
    JPEG,

    /** JPEG_R surface: [CapturedStill.jpegBytes] are an Ultra HDR JPEG (gain map embedded). */
    ULTRA_HDR_JPEG_R,
}

/**
 * Pure still-output routing: JPEG_R only when the caller asked for Ultra
 * HDR *and* a JPEG_R output exists on the session; plain JPEG in every
 * other case. Requesting Ultra HDR can therefore never fail a capture —
 * unsupported devices, a failed JPEG_R reader, and plain requests all land
 * on the JPEG output that Phase 4a already requires.
 */
object StillOutputRouter {
    fun select(
        ultraHdrRequested: Boolean,
        hasUltraHdrOutput: Boolean,
    ): StillOutputTag =
        if (ultraHdrRequested && hasUltraHdrOutput) {
            StillOutputTag.ULTRA_HDR_JPEG_R
        } else {
            StillOutputTag.JPEG
        }
}

/** One finished still: HAL JPEG bytes plus their mapped metadata. */
data class CapturedStill(
    val jpegBytes: ByteArray,
    val jpegWidth: Int,
    val jpegHeight: Int,
    val metadata: StillCaptureMetadata,
    /** Output the bytes came from; JPEG_R bytes carry EXIF + gain map untouched. */
    val tag: StillOutputTag = StillOutputTag.JPEG,
) {
    override fun equals(other: Any?): Boolean =
        other is CapturedStill &&
            jpegWidth == other.jpegWidth &&
            jpegHeight == other.jpegHeight &&
            metadata == other.metadata &&
            tag == other.tag &&
            jpegBytes.contentEquals(other.jpegBytes)

    override fun hashCode(): Int {
        var result = jpegBytes.contentHashCode()
        result = 31 * result + jpegWidth
        result = 31 * result + jpegHeight
        result = 31 * result + metadata.hashCode()
        result = 31 * result + tag.hashCode()
        return result
    }
}

/**
 * Resolved `CaptureRequest` fields for one `TEMPLATE_STILL_CAPTURE`.
 * Carries everything the preview resolution produced (zoom/torch/EV/
 * metering) plus the still-only AE/flash fields.
 */
data class ResolvedStillParams(
    val zoomRatio: Float?,
    val cropRegion: SensorRect?,
    /** `FLASH_MODE` (`CameraMetadata.FLASH_MODE_*`). */
    val flashMode: Int,
    /** `CONTROL_AE_MODE` (`CameraMetadata.CONTROL_AE_MODE_*`). */
    val aeMode: Int,
    val aeExposureCompensationSteps: Int,
    val afRegions: List<MeteringRegion>,
    val aeRegions: List<MeteringRegion>,
    val meteringActive: Boolean,
    /** How illumination resolved for this lens + setting. */
    val flashResolution: FlashResolution,
    /**
     * True when illumination is the display (front lens, no flash unit):
     * no HAL request key can fire it, so the UI/glue must light the screen
     * around the capture. The request itself carries flash OFF.
     */
    val requiresScreenFlash: Boolean,
    /** `JPEG_ORIENTATION`: clockwise degrees, matching [StillCaptureMetadata]. */
    val jpegOrientationDegrees: Int,
    val mirrored: Boolean,
    /** Manual exposure pair (AE off); both null keeps the AE/flash mode above. */
    val manualExposureTimeNs: Long? = null,
    val manualSensitivityIso: Int? = null,
    /** Post-processing modes copied from the preview resolution. */
    val noiseReductionMode: Int = android.hardware.camera2.CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY,
    val edgeMode: Int = android.hardware.camera2.CameraMetadata.EDGE_MODE_HIGH_QUALITY,
    val tonemapMode: Int? = null,
    /** `JPEG_QUALITY` (1..100): 95 for JPEG saves, 100 when transcoding to AVIF. */
    val jpegQuality: Int = com.vayunmathur.camera.domain.StillFormatRouting.JPEG_QUALITY,
    /**
     * True when the HAL requires a `CONTROL_AE_PRECAPTURE_TRIGGER_START`
     * metering sequence before `TEMPLATE_STILL_CAPTURE` so the hardware LED
     * flash pre-flashes, meters, and fires in sync with exposure.
     */
    val requiresAePrecapture: Boolean = false,
)

/**
 * Pure state machine driving Camera2's pre-capture AE flash metering sequence.
 *
 * After issuing `CONTROL_AE_PRECAPTURE_TRIGGER_START`, each incoming preview
 * `CONTROL_AE_STATE` is fed to [onAeState]. Returns true once AE has completed
 * precapture (or immediately settled without needing a pre-flash in bright
 * AUTO-flash scenes) so the driver can fire `TEMPLATE_STILL_CAPTURE`.
 */
internal class AePrecaptureStateMachine(
    private val alwaysFlash: Boolean,
) {
    private var sawPrecapture = false
    private var framesObserved = 0

    fun onAeState(aeState: Int?): Boolean {
        framesObserved += 1
        if (aeState == CameraMetadata.CONTROL_AE_STATE_PRECAPTURE) {
            sawPrecapture = true
            return false
        }
        val settled =
            aeState == CameraMetadata.CONTROL_AE_STATE_CONVERGED ||
                aeState == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED ||
                aeState == CameraMetadata.CONTROL_AE_STATE_LOCKED
        if (sawPrecapture) {
            return settled || aeState == null
        }
        // In bright AUTO-flash scenes the HAL never enters PRECAPTURE and stays
        // CONVERGED; allow 2 frames for the trigger to take effect, then shoot.
        if (!alwaysFlash &&
            framesObserved >= AUTO_CONVERGED_MIN_FRAMES &&
            aeState == CameraMetadata.CONTROL_AE_STATE_CONVERGED
        ) {
            return true
        }
        // If a HAL settles directly into FLASH_REQUIRED/CONVERGED/LOCKED without
        // reporting PRECAPTURE after several frames, don't wait for the timeout.
        return framesObserved >= DIRECT_SETTLE_MIN_FRAMES && (settled || aeState == null)
    }

    private companion object {
        const val AUTO_CONVERGED_MIN_FRAMES = 2
        const val DIRECT_SETTLE_MIN_FRAMES = 6
    }
}

object StillCapturePlanner {
    /**
     * Rotation (clockwise, EXIF sense) for a JPEG from a back lens at
     * [displayRotationDegrees]; kept for the back-lens callers/tests.
     * The facing-aware overload is the capture decision (see
     * [com.vayunmathur.camera.domain.CaptureRotation]).
     */
    fun jpegRotationDegrees(
        sensorOrientationDegrees: Int,
        displayRotationDegrees: Int,
    ): Int =
        jpegRotationDegrees(
            sensorOrientationDegrees,
            displayRotationDegrees,
            LensFacing.BACK,
        )

    /**
     * The one still rotation decision: [CaptureRotation] over the
     * lens's sensor orientation, physical display rotation and facing.
     * The old back-only formula (`sensor - display`) was wrong for the
     * front lens at display 90/270 by 180° — landscape selfies saved
     * upside down (issue #932's front-camera half).
     */
    fun jpegRotationDegrees(
        sensorOrientationDegrees: Int,
        displayRotationDegrees: Int,
        facing: LensFacing?,
    ): Int =
        com.vayunmathur.camera.domain.CaptureRotation.rotationDegrees(
            sensorOrientationDegrees,
            displayRotationDegrees,
            facing,
        )

    /**
     * Resolves the still request for the session's current [state].
     *
     * Flash mapping (Camera2 request keys, where one exists):
     * - OFF / no unit -> `CONTROL_AE_MODE_ON` + `FLASH_MODE_OFF`
     * - hardware AUTO -> `CONTROL_AE_MODE_ON_AUTO_FLASH`
     * - hardware ON -> `CONTROL_AE_MODE_ON_ALWAYS_FLASH`
     * - screen (front, no unit; [FlashModePolicy]) -> `CONTROL_AE_MODE_ON`
     *   + `FLASH_MODE_OFF` and [ResolvedStillParams.requiresScreenFlash]:
     *   Camera2 has no screen-flash key, the display lighting is UI work.
     * - torch already on wins over a one-shot flash: `FLASH_MODE_TORCH`
     *   with plain AE, as the LED is already lit for preview.
     */
    fun resolve(
        state: Camera2ControlState,
        snapshot: LensCharacteristicsSnapshot,
        displayRotationDegrees: Int = 0,
        mirrored: Boolean = false,
        jpegQuality: Int = com.vayunmathur.camera.domain.StillFormatRouting.JPEG_QUALITY,
    ): ResolvedStillParams {
        val preview = Camera2Controls.resolve(state, snapshot)
        val facing = snapshot.lensFacing ?: LensFacing.BACK
        val resolution = FlashModePolicy.resolve(facing, snapshot.hasFlashUnit, state.flashSetting)
        val torchLit = preview.flashMode == CameraMetadata.FLASH_MODE_TORCH
        val manual = preview.manualExposureTimeNs != null || preview.manualSensitivityIso != null
        val (aeMode, flashMode) =
            when {
                manual ->
                    CameraMetadata.CONTROL_AE_MODE_OFF to
                        if (torchLit) CameraMetadata.FLASH_MODE_TORCH else CameraMetadata.FLASH_MODE_OFF
                torchLit -> CameraMetadata.CONTROL_AE_MODE_ON to CameraMetadata.FLASH_MODE_TORCH
                resolution == FlashResolution.HARDWARE && state.flashSetting == FlashSetting.AUTO ->
                    CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH to CameraMetadata.FLASH_MODE_OFF
                resolution == FlashResolution.HARDWARE && state.flashSetting == FlashSetting.ON ->
                    CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH to CameraMetadata.FLASH_MODE_OFF
                else -> CameraMetadata.CONTROL_AE_MODE_ON to CameraMetadata.FLASH_MODE_OFF
            }
        val requiresAePrecapture =
            !manual &&
                !torchLit &&
                snapshot.hasFlashUnit &&
                (
                    aeMode == CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH ||
                        aeMode == CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH
                )
        val rotationDegrees =
            jpegRotationDegrees(
                snapshot.sensorOrientationDegrees,
                displayRotationDegrees,
                facing,
            )
        // One line per shot: the orientation inputs this capture was
        // planned with (no image data, no paths), so a mis-rotated
        // still can be matched to the exact quadrant that produced it.
        com.vayunmathur.library.log.Log.debug(
            "StillCapturePlanner",
            "still sensor=${snapshot.sensorOrientationDegrees} " +
                "display=${com.vayunmathur.camera.domain.CaptureRotation.normalize(displayRotationDegrees)} " +
                "facing=$facing mirrored=$mirrored rotation=$rotationDegrees " +
                "exif=${com.vayunmathur.camera.domain.CaptureRotation.exifOrientation(
                    rotationDegrees,
                    mirrored,
                    pixelsAlreadyMirrored = false,
                )}",
        )
        return ResolvedStillParams(
            zoomRatio = preview.zoomRatio,
            cropRegion = preview.cropRegion,
            flashMode = flashMode,
            aeMode = aeMode,
            aeExposureCompensationSteps = preview.aeExposureCompensationSteps,
            afRegions = preview.afRegions,
            aeRegions = preview.aeRegions,
            meteringActive = preview.meteringActive,
            flashResolution = resolution,
            requiresScreenFlash = resolution == FlashResolution.SCREEN,
            jpegOrientationDegrees = rotationDegrees,
            mirrored = mirrored,
            manualExposureTimeNs = preview.manualExposureTimeNs,
            manualSensitivityIso = preview.manualSensitivityIso,
            noiseReductionMode = preview.noiseReductionMode,
            edgeMode = preview.edgeMode,
            tonemapMode = preview.tonemapMode,
            jpegQuality = jpegQuality.coerceIn(1, 100),
            requiresAePrecapture = requiresAePrecapture,
        )
    }
}

/** Maps driver-raw result values into the save-pipeline metadata shape. */
object StillMetadataMapper {
    fun map(
        raw: RawStillMetadata,
        rotationDegrees: Int,
        mirrored: Boolean,
    ): StillCaptureMetadata =
        StillCaptureMetadata(
            rotationDegrees = ((rotationDegrees % 360) + 360) % 360,
            mirrored = mirrored,
            sensorTimestampNs = raw.sensorTimestampNs,
            exposureTimeNs = raw.exposureTimeNs,
            iso = raw.iso,
            focalLengthMm = raw.focalLengthMm,
            frameNumber = raw.frameNumber,
        )
}
