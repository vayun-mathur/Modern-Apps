package com.vayunmathur.camera.domain

import com.vayunmathur.camera.domain.still.CameraAspectRatio
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure pixel dimensions used by [ResolutionPolicy] without depending on `android.util.Size`.
 */
data class ResolutionSize(
    val width: Int,
    val height: Int,
) {
    /** Total pixel count as a 64-bit area so 50 MP+ sensors never overflow 32-bit Int. */
    val pixels: Long get() = width.toLong() * height.toLong()

    /** True when both dimensions are strictly positive. */
    val isValid: Boolean get() = width > 0 && height > 0

    /** Sensor-normalized landscape aspect ratio (`longSide / shortSide`), or `0f` if invalid. */
    val landscapeAspect: Float
        get() =
            if (!isValid) {
                0f
            } else {
                maxOf(width, height).toFloat() / minOf(width, height).toFloat()
            }
}

/**
 * User-selectable still-photo resolution tiers persisted in camera settings.
 *
 * @property maxPixels Maximum pixel-area budget for the tier, or `null` for unrestrained full sensor output.
 */
enum class PhotoResolutionTier(
    val maxPixels: Long?,
) {
    /** Largest HAL-supported JPEG size for the active lens and aspect ratio (100%, default). */
    FULL(null),

    /** Medium tier (~8 MP cap, e.g. 3264×2448). */
    MEDIUM(ResolutionPolicy.MEDIUM_MAX_PIXELS),

    /** Small tier (~3 MP cap, e.g. 2048×1536). */
    SMALL(ResolutionPolicy.SMALL_MAX_PIXELS),
}

/**
 * User-selectable video recording resolution tiers persisted in camera settings.
 *
 * @property qualityTier Corresponding bitrate-ladder rung in [VideoQualityTier].
 * @property width Encoded frame width in sensor-landscape coordinates.
 * @property height Encoded frame height in sensor-landscape coordinates.
 */
enum class VideoResolutionTier(
    val qualityTier: VideoQualityTier,
    val width: Int,
    val height: Int,
) {
    /** 4K Ultra HD (3840×2160). */
    UHD_4K(VideoQualityTier.UHD, 3840, 2160),

    /** 1080p Full HD (1920×1080, default). */
    FHD_1080P(VideoQualityTier.FHD, 1920, 1080),

    /** 720p HD (1280×720). */
    HD_720P(VideoQualityTier.HD, 1280, 720),
    ;

    /** Frame pixel area used for deterministic resolution ordering. */
    val pixels: Long get() = width.toLong() * height.toLong()
}

/**
 * One deduplicated photo-resolution choice displayed in Settings, optionally paired with the
 * concrete HAL size and megapixel string resolved for the device's back main lens.
 */
data class PhotoResolutionOption(
    val tier: PhotoResolutionTier,
    val resolvedSize: ResolutionSize?,
    val megapixelsLabel: String?,
)

/**
 * Pure, deterministic photo and video resolution selection policy.
 *
 * Selection depends solely on the supplied size lists and tier constants — HAL iteration order
 * never leaks into the result because ties break deterministically on pixel area, width, then height.
 */
object ResolutionPolicy {
    /** Pixel-area cap for [PhotoResolutionTier.MEDIUM] (~8 MP, e.g. 3264×2448). */
    const val MEDIUM_MAX_PIXELS: Long = 8_500_000L

    /** Pixel-area cap for [PhotoResolutionTier.SMALL] (~3 MP, e.g. 2048×1536). */
    const val SMALL_MAX_PIXELS: Long = 3_500_000L

    /** Aspect-ratio tolerance accommodating 16 px macroblock rounding (e.g. 4080×3072 vs 4:3). */
    const val ASPECT_TOLERANCE: Float = 0.03f

    private const val NATIVE_ASPECT: Float = 4f / 3f
    private const val PIXELS_PER_MEGAPIXEL: Double = 1_000_000.0
    private const val INTEGER_MP_THRESHOLD: Double = 10.0
    private const val TENTHS_PER_UNIT: Int = 10

    private val sizeComparator: Comparator<ResolutionSize> =
        compareBy({ it.pixels }, { it.width }, { it.height })

    /**
     * Selects the HAL JPEG still size from [supportedSizes] matching [aspectRatio] and [tier].
     *
     * Prefers sizes matching [aspectRatio] within [ASPECT_TOLERANCE], falling back to native 4:3
     * sizes when the HAL does not advertise [aspectRatio] (the still pipeline then centre-crops),
     * and finally to all valid sizes. Within the chosen pool, [PhotoResolutionTier.FULL] picks the
     * largest size; capped tiers pick the largest size with `pixels <= cap`, falling back to the
     * smallest available size above the cap if none fit. Returns `null` only when no valid sizes exist.
     */
    fun selectPhotoOutputSize(
        supportedSizes: List<ResolutionSize>,
        aspectRatio: CameraAspectRatio,
        tier: PhotoResolutionTier,
    ): ResolutionSize? {
        val targetAspect =
            maxOf(aspectRatio.widthRatio, aspectRatio.heightRatio).toFloat() /
                minOf(aspectRatio.widthRatio, aspectRatio.heightRatio).toFloat()
        return selectPhotoOutputSizeForAspect(supportedSizes, targetAspect, tier)
    }

    /**
     * Same selection contract as [selectPhotoOutputSize] for a caller-supplied landscape
     * [targetAspect] (e.g. a sensor's active-array aspect ratio).
     */
    fun selectPhotoOutputSizeForAspect(
        supportedSizes: List<ResolutionSize>,
        targetAspect: Float,
        tier: PhotoResolutionTier,
    ): ResolutionSize? {
        val valid = supportedSizes.filter { it.isValid }.distinct()
        if (valid.isEmpty()) return null
        val pool = selectAspectPool(valid, targetAspect)
        val cap = tier.maxPixels ?: return pool.maxWithOrNull(sizeComparator)
        val underCap = pool.filter { it.pixels <= cap }
        return if (underCap.isNotEmpty()) {
            underCap.maxWithOrNull(sizeComparator)
        } else {
            pool.minWithOrNull(sizeComparator)
        }
    }

    /**
     * Picks the highest supported [VideoResolutionTier] in [supportedTiers] whose resolution is at
     * most [requested]. When every supported tier exceeds [requested], falls back to the highest
     * available tier in [supportedTiers]. When [supportedTiers] is empty, returns [requested].
     */
    fun selectVideoQuality(
        supportedTiers: Set<VideoResolutionTier>,
        requested: VideoResolutionTier,
    ): VideoResolutionTier {
        if (supportedTiers.isEmpty()) return requested
        val atOrBelow = supportedTiers.filter { it.pixels <= requested.pixels }
        return if (atOrBelow.isNotEmpty()) {
            atOrBelow.maxBy { it.pixels }
        } else {
            supportedTiers.maxBy { it.pixels }
        }
    }

    /** Returns every [VideoResolutionTier] whose exact dimensions appear in [supportedSizes]. */
    fun supportedVideoTiers(supportedSizes: List<ResolutionSize>): Set<VideoResolutionTier> =
        VideoResolutionTier.entries.filterTo(linkedSetOf()) { tier ->
            supportedSizes.any { it.width == tier.width && it.height == tier.height }
        }

    /**
     * Formats [size] as a concise megapixel label such as `"12 MP"`, `"8 MP"`, or `"3.1 MP"`.
     *
     * Values at or above 10 MP round to the nearest integer; smaller values round to one decimal
     * place with trailing `.0` omitted so `3264×2448` displays `"8 MP"` and `2048×1536` displays
     * `"3.1 MP"`. Formatting uses integer arithmetic so the output is locale-independent.
     */
    fun formatMegapixels(size: ResolutionSize): String {
        val megapixels = size.pixels.toDouble() / PIXELS_PER_MEGAPIXEL
        if (megapixels >= INTEGER_MP_THRESHOLD) {
            return "${megapixels.roundToInt()} MP"
        }
        val tenths = (megapixels * TENTHS_PER_UNIT).roundToInt().coerceAtLeast(1)
        val whole = tenths / TENTHS_PER_UNIT
        val frac = tenths % TENTHS_PER_UNIT
        return if (frac == 0) "$whole MP" else "$whole.$frac MP"
    }

    /**
     * Builds the Settings picker options for [supportedSizes] at [aspectRatio], displaying the
     * resolved MP label for each tier and omitting lower tiers that resolve to the exact same
     * pixel dimensions as an earlier tier on low-MP sensors.
     *
     * When [supportedSizes] has no valid entries, returns all three tiers with null MP labels so
     * Settings remains usable without HAL data.
     */
    fun availablePhotoOptions(
        supportedSizes: List<ResolutionSize>,
        aspectRatio: CameraAspectRatio = CameraAspectRatio.RATIO_4_3,
    ): List<PhotoResolutionOption> {
        val valid = supportedSizes.filter { it.isValid }.distinct()
        if (valid.isEmpty()) {
            return PhotoResolutionTier.entries.map { tier ->
                PhotoResolutionOption(tier = tier, resolvedSize = null, megapixelsLabel = null)
            }
        }
        val seenSizes = linkedSetOf<ResolutionSize>()
        return buildList {
            for (tier in PhotoResolutionTier.entries) {
                val resolved = selectPhotoOutputSize(valid, aspectRatio, tier) ?: continue
                if (seenSizes.add(resolved)) {
                    add(
                        PhotoResolutionOption(
                            tier = tier,
                            resolvedSize = resolved,
                            megapixelsLabel = formatMegapixels(resolved),
                        ),
                    )
                }
            }
        }
    }

    /**
     * Maps the user's persisted [requested] tier onto the deduplicated tier represented in
     * [options] without mutating the saved preference (e.g. if `MEDIUM` resolves to the same size
     * as `FULL` on a 5 MP sensor, `FULL` is highlighted).
     */
    fun effectivePhotoTier(
        options: List<PhotoResolutionOption>,
        requested: PhotoResolutionTier,
        supportedSizes: List<ResolutionSize>,
        aspectRatio: CameraAspectRatio = CameraAspectRatio.RATIO_4_3,
    ): PhotoResolutionTier {
        if (options.any { it.tier == requested }) return requested
        val resolved = selectPhotoOutputSize(supportedSizes, aspectRatio, requested)
        return options.firstOrNull { it.resolvedSize == resolved }?.tier
            ?: options.firstOrNull()?.tier
            ?: PhotoResolutionTier.FULL
    }

    /** Returns the video-resolution tiers offered in Settings (`4K` shown only when supported). */
    fun availableVideoTiers(supportsUhd4k: Boolean): List<VideoResolutionTier> =
        if (supportsUhd4k) {
            listOf(VideoResolutionTier.UHD_4K, VideoResolutionTier.FHD_1080P, VideoResolutionTier.HD_720P)
        } else {
            listOf(VideoResolutionTier.FHD_1080P, VideoResolutionTier.HD_720P)
        }

    private fun selectAspectPool(
        valid: List<ResolutionSize>,
        targetAspect: Float,
    ): List<ResolutionSize> {
        val sameAspect = valid.filter { abs(it.landscapeAspect - targetAspect) <= ASPECT_TOLERANCE }
        if (sameAspect.isNotEmpty()) return sameAspect
        val nativePool = valid.filter { abs(it.landscapeAspect - NATIVE_ASPECT) <= ASPECT_TOLERANCE }
        return nativePool.ifEmpty { valid }
    }
}
