package com.vayunmathur.camera.platform

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import com.vayunmathur.camera.domain.AvifCodecLimits
import com.vayunmathur.library.log.Log

/** MIME type of an OS still-image AVIF encoder. */
internal const val AVIF_IMAGE_MIME = "image/avif"

/** MIME type of an OS AV1 video encoder (muxed into AVIF via [StitchNative.muxAvifStill]). */
internal const val AV1_VIDEO_MIME = "video/av01"

/** Capability snapshot for one OS-provided AVIF or AV1 encoder. */
internal data class AvifEncoderCapabilities(
    val codecName: String,
    val mimeType: String,
    val isHardware: Boolean,
    val minWidth: Int,
    val maxWidth: Int,
    val minHeight: Int,
    val maxHeight: Int,
    val maxArea: Long,
    val widthAlignment: Int,
    val heightAlignment: Int,
    val maxBitrate: Int,
    val supportsCq: Boolean,
    val canSwapWidthHeight: Boolean,
) {
    /** Converts encoder frame limits into the pure-JVM tiling constraint model. */
    fun toLimits(): AvifCodecLimits = AvifCodecLimits(
        minWidth = minWidth,
        maxWidth = maxWidth,
        minHeight = minHeight,
        maxHeight = maxHeight,
        maxArea = maxArea,
        widthAlignment = widthAlignment,
        heightAlignment = heightAlignment,
        canSwapWidthHeight = canSwapWidthHeight,
    )
}

/**
 * Pure ranking of OS AVIF/AV1 encoders. Kept Android-free so priority order is
 * host-testable; [AvifCodecProbe] supplies the live `MediaCodecList` entries.
 *
 * Priority order:
 * 1. Hardware `image/avif` (`!isSoftwareOnly`)
 * 2. Hardware `video/av01` (`!isSoftwareOnly` — e.g. Pixel 9 Pro XL's `c2.google.av1.encoder`)
 * 3. OS software `image/avif`
 * 4. OS software `video/av01` (e.g. `c2.android.av1.encoder` when enabled)
 */
internal object AvifCodecRouting {

    private const val RANK_HW_IMAGE_AVIF = 0
    private const val RANK_HW_VIDEO_AV01 = 1
    private const val RANK_SW_IMAGE_AVIF = 2
    private const val RANK_SW_VIDEO_AV01 = 3
    private const val RANK_UNSUPPORTED = Int.MAX_VALUE

    /** Priority rank (lower is better), or [Int.MAX_VALUE] for unsupported MIME types. */
    fun priorityRank(entry: AvifEncoderCapabilities): Int = when {
        entry.mimeType.equals(AVIF_IMAGE_MIME, ignoreCase = true) && entry.isHardware -> RANK_HW_IMAGE_AVIF
        entry.mimeType.equals(AV1_VIDEO_MIME, ignoreCase = true) && entry.isHardware -> RANK_HW_VIDEO_AV01
        entry.mimeType.equals(AVIF_IMAGE_MIME, ignoreCase = true) -> RANK_SW_IMAGE_AVIF
        entry.mimeType.equals(AV1_VIDEO_MIME, ignoreCase = true) -> RANK_SW_VIDEO_AV01
        else -> RANK_UNSUPPORTED
    }

    /** Supported AVIF/AV1 encoders ordered from best to fallback. */
    fun ranked(entries: List<AvifEncoderCapabilities>): List<AvifEncoderCapabilities> =
        entries
            .filter { priorityRank(it) != RANK_UNSUPPORTED }
            .sortedWith(
                compareBy<AvifEncoderCapabilities> { priorityRank(it) }
                    .thenByDescending { it.maxArea },
            )

    /** Best available OS encoder for AVIF stills, or null when the device has none. */
    fun selectBest(entries: List<AvifEncoderCapabilities>): AvifEncoderCapabilities? =
        ranked(entries).firstOrNull()

    /** Best available OS `video/av01` encoder (used for tiled / gain-map stills), or null. */
    fun selectVideoAv1(entries: List<AvifEncoderCapabilities>): AvifEncoderCapabilities? =
        ranked(entries).firstOrNull { it.mimeType.equals(AV1_VIDEO_MIME, ignoreCase = true) }

    /** True when the best available encoder is hardware-accelerated. */
    fun hasHardwareEncoder(entries: List<AvifEncoderCapabilities>): Boolean =
        selectBest(entries)?.isHardware == true
}

/**
 * Cached [MediaCodecList] probe for OS-provided AVIF (`image/avif`) and AV1
 * (`video/av01`) encoders.
 *
 * Enumeration is warmed once at startup on a background dispatcher so capture
 * and settings code only read the cached verdict. When no OS AVIF/AV1 encoder
 * exists (or the native container muxer is unavailable), [isAvifEncodingAvailable]
 * returns false so AVIF falls back cleanly to OS JPEG and is hidden/disabled
 * in settings.
 */
internal object AvifCodecProbe {

    private const val DEFAULT_MIN_DIM = 64
    private const val DEFAULT_IMAGE_MAX_DIM = 8192
    private const val DEFAULT_VIDEO_MAX_DIM = 1920
    private const val DEFAULT_VIDEO_MAX_HEIGHT = 1080
    private const val DEFAULT_ALIGNMENT = 2
    private const val DEFAULT_MAX_BITRATE = 60_000_000

    @Volatile
    private var cached: List<AvifEncoderCapabilities>? = null

    /** Test seam: replaces live [MediaCodecList] entries when non-null. */
    @Volatile
    internal var entriesOverrideForTest: List<AvifEncoderCapabilities>? = null

    /** Test seam: overrides [isAvifEncodingAvailable] when non-null. */
    @Volatile
    internal var availabilityOverrideForTest: Boolean? = null

    /** All ranked OS AVIF/AV1 encoder entries, enumerated at most once. */
    fun entries(): List<AvifEncoderCapabilities> {
        entriesOverrideForTest?.let { return AvifCodecRouting.ranked(it) }
        return cached ?: synchronized(this) {
            cached ?: AvifCodecRouting.ranked(enumerate()).also { cached = it }
        }
    }

    /** Warms the cache and logs the selected encoder. Call off the main thread. */
    fun warmUp() {
        val ranked = entries()
        val best = ranked.firstOrNull()
        Log.debug(
            "AvifCodec",
            "best=${best?.codecName ?: "none"} mime=${best?.mimeType ?: "none"} " +
                "hw=${best?.isHardware ?: false} " +
                "all=${ranked.joinToString(",") {
                    "${it.codecName}[${it.mimeType},hw=${it.isHardware}," +
                        "${it.maxWidth}x${it.maxHeight},area=${it.maxArea}]"
                }.ifEmpty { "none" }}",
        )
    }

    /** Highest-ranked OS encoder (`image/avif` or `video/av01`), or null if none exist. */
    fun bestEncoder(): AvifEncoderCapabilities? = AvifCodecRouting.selectBest(entries())

    /** Highest-ranked OS `video/av01` encoder, or null if none exist. */
    fun videoAv1Encoder(): AvifEncoderCapabilities? = AvifCodecRouting.selectVideoAv1(entries())

    /** True when the device has an OS AVIF/AV1 encoder and the container muxer is loaded. */
    fun isAvifEncodingAvailable(): Boolean {
        availabilityOverrideForTest?.let { return it }
        return StitchNative.isAvailable && bestEncoder() != null
    }

    private fun enumerate(): List<AvifEncoderCapabilities> = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { info ->
                info.isEncoder && (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !isAliasSafe(info))
            }
            .flatMap { info ->
                info.supportedTypes
                    .filter {
                        it.equals(AVIF_IMAGE_MIME, ignoreCase = true) ||
                            it.equals(AV1_VIDEO_MIME, ignoreCase = true)
                    }
                    .map { mime -> buildCapabilities(info, mime) }
            }
    } catch (e: IllegalStateException) {
        Log.status("AvifCodec", "MediaCodecList enumeration failed; AVIF unavailable", e)
        emptyList()
    } catch (e: IllegalArgumentException) {
        Log.status("AvifCodec", "MediaCodecList enumeration failed; AVIF unavailable", e)
        emptyList()
    }

    private fun isAliasSafe(info: MediaCodecInfo): Boolean = try {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info.isAlias
    } catch (_: Exception) {
        false
    }

    private fun isHardwareSafe(info: MediaCodecInfo): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            !info.isSoftwareOnly
        } else {
            false
        }
    } catch (_: Exception) {
        false
    }

    private fun buildCapabilities(info: MediaCodecInfo, mime: String): AvifEncoderCapabilities {
        val caps = try {
            info.getCapabilitiesForType(mime)
        } catch (_: IllegalArgumentException) {
            null
        }
        val video = caps?.videoCapabilities
        val encoderCaps = caps?.encoderCapabilities
        val isImage = mime.equals(AVIF_IMAGE_MIME, ignoreCase = true)

        val defaultMaxW = if (isImage) DEFAULT_IMAGE_MAX_DIM else DEFAULT_VIDEO_MAX_DIM
        val defaultMaxH = if (isImage) DEFAULT_IMAGE_MAX_DIM else DEFAULT_VIDEO_MAX_HEIGHT
        val minWidth = (video?.supportedWidths?.lower ?: DEFAULT_MIN_DIM).coerceAtLeast(DEFAULT_ALIGNMENT)
        val maxWidth = (video?.supportedWidths?.upper ?: defaultMaxW).coerceAtLeast(minWidth)
        val minHeight = (video?.supportedHeights?.lower ?: DEFAULT_MIN_DIM).coerceAtLeast(DEFAULT_ALIGNMENT)
        val maxHeight = (video?.supportedHeights?.upper ?: defaultMaxH).coerceAtLeast(minHeight)
        val widthAlignment = (video?.widthAlignment ?: DEFAULT_ALIGNMENT).coerceAtLeast(DEFAULT_ALIGNMENT)
        val heightAlignment = (video?.heightAlignment ?: DEFAULT_ALIGNMENT).coerceAtLeast(DEFAULT_ALIGNMENT)
        val maxArea = queryMaxArea(video, maxWidth, maxHeight)
        val canSwap = queryCanSwap(video, maxWidth, maxHeight)
        val maxBitrate = (video?.bitrateRange?.upper ?: DEFAULT_MAX_BITRATE).coerceAtLeast(1)
        val supportsCq = try {
            encoderCaps?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ) == true
        } catch (_: Exception) {
            false
        }

        return AvifEncoderCapabilities(
            codecName = info.name,
            mimeType = mime,
            isHardware = isHardwareSafe(info),
            minWidth = minWidth,
            maxWidth = maxWidth,
            minHeight = minHeight,
            maxHeight = maxHeight,
            maxArea = maxArea,
            widthAlignment = widthAlignment,
            heightAlignment = heightAlignment,
            maxBitrate = maxBitrate,
            supportsCq = supportsCq,
            canSwapWidthHeight = canSwap,
        )
    }

    private fun queryMaxArea(
        video: MediaCodecInfo.VideoCapabilities?,
        maxWidth: Int,
        maxHeight: Int,
    ): Long {
        val fallback = maxWidth.toLong() * maxHeight.toLong()
        if (video == null) return fallback
        val areaAtMaxW = try {
            maxWidth.toLong() * video.getSupportedHeightsFor(maxWidth).upper.toLong()
        } catch (_: IllegalArgumentException) {
            null
        }
        val areaAtMaxH = try {
            video.getSupportedWidthsFor(maxHeight).upper.toLong() * maxHeight.toLong()
        } catch (_: IllegalArgumentException) {
            null
        }
        return listOfNotNull(areaAtMaxW, areaAtMaxH).minOrNull()?.coerceAtLeast(1L) ?: fallback
    }

    private fun queryCanSwap(
        video: MediaCodecInfo.VideoCapabilities?,
        maxWidth: Int,
        maxHeight: Int,
    ): Boolean {
        if (video == null) return false
        return try {
            val hAtMaxW = try {
                video.getSupportedHeightsFor(maxWidth).upper
            } catch (_: IllegalArgumentException) {
                maxHeight
            }
            if (maxWidth != hAtMaxW) {
                video.isSizeSupported(hAtMaxW, maxWidth)
            } else {
                true
            }
        } catch (_: Exception) {
            false
        }
    }
}
