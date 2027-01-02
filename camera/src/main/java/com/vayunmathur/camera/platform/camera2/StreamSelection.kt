package com.vayunmathur.camera.platform.camera2

import android.graphics.ImageFormat
import android.util.Size
import com.vayunmathur.camera.domain.PhotoResolutionTier
import com.vayunmathur.camera.domain.ResolutionPolicy
import com.vayunmathur.camera.domain.ResolutionSize
import com.vayunmathur.camera.domain.still.CameraAspectRatio
import kotlin.math.abs

/*
 * Camera2 migration Phase 2: deterministic preview stream selection from the
 * [CharacteristicsFacade] snapshot. The requested preview size is validated
 * against the `StreamConfigurationMap` summary *before* any device is opened —
 * an unsupported size fails fast with a typed reason instead of surfacing as
 * a HAL configure failure after a trial bind.
 *
 * Selection is a pure function of the supported list: same input, same output
 * on every device and in every test. No HAL iteration order leaks in — ties
 * break on width, then height.
 */

/** Plain width/height pair so selection math needs no Android types. */
data class FrameSize(
    val width: Int,
    val height: Int,
) {
    val area: Int get() = width * height

    /** width / height as a float; 0 for a degenerate height. */
    val aspect: Float get() = if (height == 0) 0f else width.toFloat() / height

    fun toSize(): Size = Size(width, height)

    companion object {
        fun from(size: Size): FrameSize = FrameSize(size.width, size.height)
    }
}

/** Desired still-image resolution tier and optional aspect ratio for stream planning. */
data class StillResolutionTarget(
    val tier: PhotoResolutionTier = PhotoResolutionTier.FULL,
    val aspectRatio: CameraAspectRatio? = null,
)

/** Why a preview-size request cannot be honoured. */
sealed interface PreviewSizeRejection {
    /** The HAL reported no preview-capable sizes at all. */
    data object NoSupportedSizes : PreviewSizeRejection

    /** [requested] is not in the supported list and no close substitute exists. */
    data class Unsupported(
        val requested: FrameSize,
    ) : PreviewSizeRejection
}

object StreamSelection {
    /** Aspect ratios within this absolute tolerance count as the same shape. */
    const val ASPECT_TOLERANCE = 0.02f

    /** Fallback native still aspect ratio (4:3) when active array is unavailable. */
    const val NATIVE_STILL_ASPECT = 4f / 3f

    /** Aspect-ratio tolerance for matching a still size to the sensor's native shape. */
    const val STILL_ASPECT_TOLERANCE = 0.03f

    /** Pixel cap for the RAW ring stream (see [selectRawRingSize]). */
    const val MAX_RAW_RING_PIXELS: Long = 12_000_000L

    /**
     * Pixel cap for the YUV ring stream (see [selectRingSize]). A
     * full-sensor YUV stream beside the full-sensor JPEG (and any
     * JPEG_R/RAW outputs) exceeds what many HALs will configure — the
     * device can die at configure time — while the ring only needs
     * enough resolution for a ZSL reprocess/direct-encode still.
     */
    const val MAX_RING_PIXELS: Long = 4_000_000L

    /**
     * Supported preview sizes for a TextureView surface, in facade order:
     * the explicit `SurfaceTexture` list when the HAL reported one, else the
     * PRIVATE list (what a preview surface consumes), else YUV.
     */
    fun supportedPreviewSizes(snapshot: LensCharacteristicsSnapshot): List<FrameSize> {
        val config = snapshot.streamConfig
        val sizes =
            when {
                config.surfaceTextureSizes.isNotEmpty() -> config.surfaceTextureSizes
                config.sizesFor(ImageFormat.PRIVATE).isNotEmpty() -> config.sizesFor(ImageFormat.PRIVATE)
                else -> config.sizesFor(ImageFormat.YUV_420_888)
            }
        return sizes.map { FrameSize.from(it) }.distinct()
    }

    /** True only when [requested] is exactly one of the supported sizes. */
    fun isSupported(
        requested: FrameSize,
        supported: List<FrameSize>,
    ): Boolean = requested in supported

    /**
     * Picks the preview size for [requested]:
     * 1. An exact match wins.
     * 2. Else, among sizes sharing the requested aspect (within
     *    [ASPECT_TOLERANCE]), the smallest that still covers the request,
     *    or the largest available when none covers it.
     * 3. Else (no same-aspect size), the closest aspect, then closest area.
     *
     * Returns null only when [supported] is empty — the caller must not open
     * the device in that case.
     */
    fun selectPreviewSize(
        requested: FrameSize,
        supported: List<FrameSize>,
    ): FrameSize? {
        if (supported.isEmpty()) return null
        if (requested in supported) return requested
        val sameAspect = supported.filter { abs(it.aspect - requested.aspect) <= ASPECT_TOLERANCE }
        if (sameAspect.isNotEmpty()) {
            val covering = sameAspect.filter { it.area >= requested.area }
            return (
                if (covering.isNotEmpty()) {
                    covering.minWithOrNull(compareBy({ it.area }, { it.width }, { it.height }))
                } else {
                    sameAspect.maxWithOrNull(compareBy({ it.area }, { it.width }, { it.height }))
                }
            )
        }
        return supported.minWithOrNull(
            compareBy(
                { abs(it.aspect - requested.aspect) },
                { abs(it.area - requested.area) },
                { it.width },
                { it.height },
            ),
        )
    }

    /**
     * Validates [requested] up front: [Result.success] carries the size to
     * configure (the request itself or its deterministic substitute); failure
     * carries the typed rejection so the session can refuse before opening.
     */
    fun validatePreviewSize(
        requested: FrameSize,
        supported: List<FrameSize>,
    ): Result<FrameSize> {
        if (supported.isEmpty()) {
            return Result.failure(IllegalStateException("no supported preview sizes"))
        }
        val selected =
            selectPreviewSize(requested, supported)
                ?: return Result.failure(IllegalStateException("no supported preview sizes"))
        return Result.success(selected)
    }

    /**
     * Supported JPEG still sizes in facade order (empty = no still output).
     * When [includeHighResolution] is true (default), appends slower (<20 fps)
     * high-resolution still sizes from `getHighResolutionOutputSizes(JPEG)`
     * where `BURST_CAPTURE` HALs place full-sensor still sizes.
     */
    fun supportedJpegSizes(
        snapshot: LensCharacteristicsSnapshot,
        includeHighResolution: Boolean = true,
    ): List<FrameSize> {
        val standard = snapshot.streamConfig.sizesFor(ImageFormat.JPEG)
        val highRes =
            if (includeHighResolution) {
                snapshot.streamConfig.highResolutionSizesFor(ImageFormat.JPEG)
            } else {
                emptyList()
            }
        return (standard + highRes).map { FrameSize.from(it) }.distinct()
    }

    /**
     * Picks the best still size from [sizes] for [snapshot], honoring
     * [photoResolutionTier] and optional [aspectRatio].
     *
     * When [aspectRatio] is supplied, delegates directly to
     * [ResolutionPolicy.selectPhotoOutputSize]. When [aspectRatio] is null and
     * [photoResolutionTier] is [PhotoResolutionTier.FULL], preserves the native
     * active-array (default 4:3) selection with the 2x usable-area safeguard for
     * height-capped stream lists.
     */
    fun selectBestStillSize(
        sizes: List<FrameSize>,
        snapshot: LensCharacteristicsSnapshot,
        photoResolutionTier: PhotoResolutionTier = PhotoResolutionTier.FULL,
        aspectRatio: CameraAspectRatio? = null,
    ): FrameSize? {
        if (sizes.isEmpty()) return null
        if (aspectRatio != null) {
            val domainSizes = sizes.map { ResolutionSize(it.width, it.height) }
            return ResolutionPolicy
                .selectPhotoOutputSize(domainSizes, aspectRatio, photoResolutionTier)
                ?.let { FrameSize(it.width, it.height) }
        }
        val nativeAspect =
            if (snapshot.activeArrayWidth > 0 && snapshot.activeArrayHeight > 0) {
                snapshot.activeArrayWidth.toFloat() / snapshot.activeArrayHeight.toFloat()
            } else {
                NATIVE_STILL_ASPECT
            }
        if (photoResolutionTier != PhotoResolutionTier.FULL) {
            val domainSizes = sizes.map { ResolutionSize(it.width, it.height) }
            return ResolutionPolicy
                .selectPhotoOutputSizeForAspect(domainSizes, nativeAspect, photoResolutionTier)
                ?.let { FrameSize(it.width, it.height) }
        }
        val bestNative =
            sizes
                .filter { abs(it.aspect - nativeAspect) <= STILL_ASPECT_TOLERANCE }
                .maxWithOrNull(
                    compareBy({ it.width.toLong() * it.height.toLong() }, { it.width }, { it.height }),
                )
        val bestCropped =
            sizes.maxWithOrNull(
                compareBy(
                    { usableStillArea(it, nativeAspect) },
                    { -abs(it.aspect - nativeAspect) },
                    { it.width.toLong() * it.height.toLong() },
                    { it.width },
                    { it.height },
                ),
            )
        if (bestNative == null) return bestCropped
        if (bestCropped == null) return bestNative
        val nativePixels = bestNative.width.toLong() * bestNative.height.toLong()
        return if (usableStillArea(bestCropped, nativeAspect) > nativePixels * 2L) {
            bestCropped
        } else {
            bestNative
        }
    }

    private fun usableStillArea(
        size: FrameSize,
        targetAspect: Float,
    ): Long {
        if (size.width <= 0 || size.height <= 0 || targetAspect <= 0f) return 0L
        val w = size.width.toDouble()
        val h = size.height.toDouble()
        val target = targetAspect.toDouble()
        return if (w / h > target) {
            (h * target).toLong() * size.height.toLong()
        } else {
            size.width.toLong() * (w / target).toLong()
        }
    }

    /**
     * The JPEG still size to configure, honoring [stillResolution] and
     * optional `getHighResolutionOutputSizes(JPEG)`. Null when the lens
     * reports no JPEG sizes — preview still works, still capture is unavailable
     * ([StillEnginePolicy] excludes it).
     */
    fun selectJpegSize(
        snapshot: LensCharacteristicsSnapshot,
        includeHighResolution: Boolean = true,
        stillResolution: StillResolutionTarget = StillResolutionTarget(),
    ): FrameSize? =
        selectBestStillSize(
            supportedJpegSizes(snapshot, includeHighResolution),
            snapshot,
            photoResolutionTier = stillResolution.tier,
            aspectRatio = stillResolution.aspectRatio,
        )

    /** Supported JPEG_R (Ultra HDR) still sizes in facade order. */
    fun supportedJpegRSizes(
        snapshot: LensCharacteristicsSnapshot,
        includeHighResolution: Boolean = true,
    ): List<FrameSize> {
        val standard = snapshot.streamConfig.sizesFor(ImageFormat.JPEG_R)
        val highRes =
            if (includeHighResolution) {
                snapshot.streamConfig.highResolutionSizesFor(ImageFormat.JPEG_R)
            } else {
                emptyList()
            }
        return (standard + highRes).map { FrameSize.from(it) }.distinct()
    }

    /**
     * The JPEG_R still size to configure, matching [selectJpegSize]. Null
     * when the lens reports no JPEG_R sizes (pre-API 34 or no Ultra HDR
     * output) — the session then has no Ultra HDR output and still capture
     * falls back to plain JPEG.
     */
    fun selectJpegRSize(
        snapshot: LensCharacteristicsSnapshot,
        includeHighResolution: Boolean = true,
        stillResolution: StillResolutionTarget = StillResolutionTarget(),
    ): FrameSize? =
        selectBestStillSize(
            supportedJpegRSizes(snapshot, includeHighResolution),
            snapshot,
            photoResolutionTier = stillResolution.tier,
            aspectRatio = stillResolution.aspectRatio,
        )

    /** Supported YUV_420_888 sizes in facade order (empty = no ring). */
    fun supportedYuvSizes(snapshot: LensCharacteristicsSnapshot): List<FrameSize> =
        snapshot.streamConfig
            .sizesFor(ImageFormat.YUV_420_888)
            .map { FrameSize.from(it) }
            .distinct()

    /**
     * The ring size: the largest advertised reprocess-input size that is
     * also a YUV output and fits within [MAX_RING_PIXELS] (so HAL buffer
     * pools are never starved by a full-sensor streaming ring). Null when
     * the lens reports no YUV sizes or no eligible size fits the cap.
     */
    fun selectRingSize(snapshot: LensCharacteristicsSnapshot): FrameSize? {
        val yuv = supportedYuvSizes(snapshot)
        if (yuv.isEmpty()) return null
        val inputSizes = snapshot.reprocessInputSizes.map { FrameSize.from(it) }
        val pool =
            if (inputSizes.isNotEmpty()) {
                yuv.filter { it in inputSizes }
            } else {
                yuv
            }
        return pool
            .filter { it.area.toLong() <= MAX_RING_PIXELS }
            .maxWithOrNull(compareBy({ it.area }, { it.width }, { it.height }))
    }

    /** Pixel cap for the analysis stream: the CameraX analysis cap (~1.2 MP, 1280x960). */
    const val MAX_ANALYSIS_PIXELS: Long = 1280L * 960L

    /**
     * The analysis size: the largest YUV size at or under
     * [MAX_ANALYSIS_PIXELS] (luma/motion consumers gain nothing from sensor
     * resolution), else the smallest YUV size over the cap. Null when the
     * lens reports no YUV sizes — no analysis output is configured then.
     */
    fun selectAnalysisSize(snapshot: LensCharacteristicsSnapshot): FrameSize? {
        val yuv = supportedYuvSizes(snapshot)
        if (yuv.isEmpty()) return null
        val underCap = yuv.filter { it.area.toLong() <= MAX_ANALYSIS_PIXELS }
        return if (underCap.isNotEmpty()) {
            underCap.maxWithOrNull(compareBy({ it.area }, { it.width }, { it.height }))
        } else {
            yuv.minWithOrNull(compareBy({ it.area }, { it.width }, { it.height }))
        }
    }

    /** Supported RAW sizes for the facade's RAW ring format (empty = no RAW ring). */
    fun supportedRawSizes(snapshot: LensCharacteristicsSnapshot): List<FrameSize> {
        val format = snapshot.rawRingFormat?.toImageFormat() ?: return emptyList()
        return snapshot.streamConfig
            .sizesFor(format)
            .map { FrameSize.from(it) }
            .distinct()
    }

    /**
     * The RAW ring size: the largest advertised RAW size, capped at
     * [MAX_RAW_RING_PIXELS] — a full-sensor RAW ring at 8+ frames is a
     * memory and HAL-bandwidth liability the night burst does not need,
     * so the largest size at or under the cap wins, else the smallest
     * over it. Null when the lens reports no RAW sizes.
     */
    fun selectRawRingSize(snapshot: LensCharacteristicsSnapshot): FrameSize? {
        val raw = supportedRawSizes(snapshot)
        if (raw.isEmpty()) return null
        val underCap = raw.filter { it.area.toLong() <= MAX_RAW_RING_PIXELS }
        return if (underCap.isNotEmpty()) {
            underCap.maxWithOrNull(compareBy({ it.area }, { it.width }, { it.height }))
        } else {
            raw.minWithOrNull(compareBy({ it.area }, { it.width }, { it.height }))
        }
    }

    /** 1080p pixel budget: the LIMITED guaranteed-combination cap for PRIV/YUV targets. */
    const val LIMITED_STREAM_MAX_PIXELS: Long = 1920L * 1080L

    /** Maximum concurrent outputs (including mandatory preview) guaranteed on Android LEVEL_3. */
    const val MAX_LEVEL3_OUTPUTS: Int = 4

    /**
     * True when this lens must be planned against the conservative
     * guaranteed stream-combination table. Note the Android constants are
     * NOT ordered: LIMITED=0, FULL=1, LEGACY=2, LEVEL_3=3, EXTERNAL=4.
     * Only LEVEL_3 guarantees RAW/second-JPEG-class combinations, so every
     * other level (and an unreadable level) gets the guaranteed combo.
     */
    fun isLimitedOrLower(snapshot: LensCharacteristicsSnapshot): Boolean =
        snapshot.hardwareLevel !=
            android.hardware.camera2.CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3

    /** Largest YUV size at or under [capPixels], else the smallest YUV size; null when no YUV. */
    fun selectYuvSizeAtMost(
        snapshot: LensCharacteristicsSnapshot,
        capPixels: Long,
    ): FrameSize? {
        val yuv = supportedYuvSizes(snapshot)
        if (yuv.isEmpty()) return null
        val under = yuv.filter { it.area.toLong() <= capPixels }
        return if (under.isNotEmpty()) {
            under.maxWithOrNull(compareBy({ it.area }, { it.width }, { it.height }))
        } else {
            yuv.minWithOrNull(compareBy({ it.area }, { it.width }, { it.height }))
        }
    }

    /** Sizes chosen for one capture session, legal by construction for the lens level. */
    data class SessionStreamPlan(
        val jpeg: FrameSize?,
        val jpegR: FrameSize?,
        val ring: FrameSize?,
        val raw: FrameSize?,
        val analysis: FrameSize?,
        /** Preview pixel cap implied by the combination, or null for no cap. */
        val previewMaxPixels: Long?,
    ) {
        /** Total concurrent outputs including the mandatory preview surface. */
        val totalOutputCount: Int
            get() = 1 + listOfNotNull(jpeg, jpegR, ring, raw, analysis).size
    }

    /**
     * Plans one session's outputs from the guaranteed stream-combination
     * table for the lens's hardware level — never by trial configure.
     *
     * LIMITED/LEGACY (and unknown levels) guarantee, alongside a preview,
     * at most: one JPEG at MAX size, one YUV target at ≤1080p, and a
     * preview (PRIVATE) target at ≤1080p. There is no guaranteed second
     * JPEG-class stream (JPEG_R), no RAW stream, and no second YUV stream,
     * so the richest legal LIMITED combination is preview(≤1080p) +
     * JPEG(MAX) + one YUV(≤1080p). That single YUV serves analysis when a
     * consumer exists (QR/luma/motion keep working) and the ZSL ring
     * otherwise; stills fall back to a regular capture when the ring is
     * not configured. FULL/LEVEL_3 lenses keep the richer selection.
     */
    fun planSessionStreams(
        snapshot: LensCharacteristicsSnapshot,
        ringEnabled: Boolean,
        rawEnabled: Boolean,
        ultraHdrEnabled: Boolean,
        hasAnalysisConsumer: Boolean,
        allowHighResolutionStill: Boolean = true,
        stillResolution: StillResolutionTarget = StillResolutionTarget(),
    ): SessionStreamPlan {
        val jpeg =
            selectJpegSize(
                snapshot,
                includeHighResolution = allowHighResolutionStill,
                stillResolution = stillResolution,
            )
        if (isLimitedOrLower(snapshot)) {
            return SessionStreamPlan(
                jpeg = jpeg,
                jpegR = null,
                // The single YUV serves the ring only when no analysis consumer
                // exists and the lens supports hardware YUV reprocessing (never
                // allocate a YUV ring solely for software YuvImage fallback).
                ring =
                    if (!hasAnalysisConsumer && ringEnabled && snapshot.supportsYuvRingReprocess) {
                        selectYuvSizeAtMost(snapshot, LIMITED_STREAM_MAX_PIXELS)
                    } else {
                        null
                    },
                raw = null,
                // Analysis is per-frame processed (plane stats), so it gets
                // the preview-class cap (<=1280x960), not a 1080p frame:
                // full-rate preview must not pay for sensor-class YUV.
                analysis = if (hasAnalysisConsumer) selectAnalysisSize(snapshot) else null,
                previewMaxPixels = LIMITED_STREAM_MAX_PIXELS,
            )
        }
        // LEVEL_3 guarantees at most 4 concurrent outputs including the mandatory
        // preview surface (e.g. PRIV + YUV + JPEG + RAW, or PRIV + YUV + JPEG +
        // JPEG_R/ring). Never stack 5+ outputs together.
        var remainingSlots = MAX_LEVEL3_OUTPUTS - 1
        if (jpeg != null) remainingSlots--
        val analysis =
            if (hasAnalysisConsumer && remainingSlots > 0) {
                selectAnalysisSize(snapshot)?.also { remainingSlots-- }
            } else {
                null
            }
        val raw =
            if (rawEnabled && remainingSlots > 0) {
                selectRawRingSize(snapshot)?.also { remainingSlots-- }
            } else {
                null
            }
        val jpegR =
            if (ultraHdrEnabled && snapshot.supportsJpegR && remainingSlots > 0) {
                selectJpegRSize(
                    snapshot,
                    includeHighResolution = allowHighResolutionStill,
                    stillResolution = stillResolution,
                )?.also { remainingSlots-- }
            } else {
                null
            }
        val ring =
            if (ringEnabled && snapshot.supportsYuvRingReprocess && remainingSlots > 0) {
                selectRingSize(snapshot)?.also { remainingSlots-- }
            } else {
                null
            }
        return SessionStreamPlan(
            jpeg = jpeg,
            jpegR = jpegR,
            ring = ring,
            raw = raw,
            analysis = analysis,
            previewMaxPixels = null,
        )
    }

    /**
     * [selectPreviewSize] for a request expressed in *view* (display)
     * coordinates against [supported] sizes in *sensor* coordinates.
     *
     * Supported sizes are always sensor-oriented (a phone sensor lists
     * 1440x1080, never 1080x1440), while the TextureView request is
     * display-oriented (a 3:4 portrait box is 1080x1440). Comparing those
     * aspects directly makes a square size (aspect 1.0, distance 0.25
     * from 0.75) beat the sensor's native 4:3 (1.333, distance 0.583):
     * on Pixel 9 Pro the preview then streamed 1080x1080 into a 1344x1792
     * box — the HAL square-crops the 4:3 frame and the fill transform
     * crops it again, showing ~56% of the captured frame area (a 1.33x
     * tighter framing than the still). When the relative rotation swaps
     * the axes (90/270), the request is swapped into sensor coordinates
     * first, so aspect matching happens in one coordinate space.
     */
    fun selectPreviewSizeForView(
        requested: FrameSize,
        supported: List<FrameSize>,
        sensorOrientationDegrees: Int,
        displayRotationDegrees: Int,
        facing: com.vayunmathur.camera.domain.LensFacing?,
    ): FrameSize? {
        val rotation =
            com.vayunmathur.camera.domain.AnalysisRotation.rotationDegrees(
                sensorOrientationDegrees,
                displayRotationDegrees,
                facing,
            )
        val oriented =
            if (rotation == 90 || rotation == 270) {
                FrameSize(requested.height, requested.width)
            } else {
                requested
            }
        return selectPreviewSize(oriented, supported)
    }

    /**
     * The preview size one session will actually configure for
     * [requested]: [supportedPreviewSizes] with the LIMITED 1080p cap
     * applied (the guaranteed-combination ceiling from
     * [planSessionStreams]), then [selectPreviewSizeForView] (the request
     * is a view size; supported sizes are sensor-oriented). This is the
     * single selection both the session (validation) and the preview
     * surface (buffer pinning in `PreviewSurfaceBridge`) must agree on —
     * if the surface pins a different size than the session selected, the
     * HAL stream and the TextureView buffer disagree and the view
     * stretches. Null only when the lens reports no preview sizes at all.
     */
    fun selectSessionPreviewSize(
        requested: FrameSize,
        snapshot: LensCharacteristicsSnapshot,
        displayRotationDegrees: Int = 0,
    ): FrameSize? {
        val allSupported = supportedPreviewSizes(snapshot)
        val supported =
            if (isLimitedOrLower(snapshot)) {
                allSupported
                    .filter {
                        it.area.toLong() <= LIMITED_STREAM_MAX_PIXELS
                    }.ifEmpty { allSupported }
            } else {
                allSupported
            }
        return selectPreviewSizeForView(
            requested,
            supported,
            snapshot.sensorOrientationDegrees,
            displayRotationDegrees,
            snapshot.lensFacing,
        )
    }

    /** The rejection for [requested], or null when a size can be selected. */
    fun rejectionFor(
        requested: FrameSize,
        supported: List<FrameSize>,
    ): PreviewSizeRejection? =
        when {
            supported.isEmpty() -> PreviewSizeRejection.NoSupportedSizes
            selectPreviewSize(requested, supported) == null ->
                PreviewSizeRejection.Unsupported(requested)
            else -> null
        }
}
