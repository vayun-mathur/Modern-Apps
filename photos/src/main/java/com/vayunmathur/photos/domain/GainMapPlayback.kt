package com.vayunmathur.photos.domain

import kotlin.math.pow

/** How the viewer should present one photo. */
enum class GainMapPlaybackMode {
    /** Gain map applied / HDR colour mode requested. */
    HDR,

    /** Base (SDR) rendition, exactly as before Ultra HDR. */
    SDR,
}

/**
 * Viewer-side gain-map decision and reconstruction math.
 *
 * A photo renders HDR only when it actually carries a gain map
 * (JPEG_R attached by the platform decoder, or an AVIF `tmap`
 * detected by [AvifGainMapParser]) and the display can show HDR;
 * everything else is the SDR base image. This mirrors the camera:
 * `hdr = sdr * 2^(min + gain^gamma * (max - min))` in linear light,
 * with the exponent scaled by the display headroom.
 */
object GainMapPlayback {

    const val DEFAULT_HDR_CAPACITY_MAX = 2f

    fun decide(
        mimeType: String?,
        avifDetection: AvifGainMapDetection?,
        platformGainMapAttached: Boolean,
        hdrDisplayCapable: Boolean,
    ): GainMapPlaybackMode {
        val hasGainMap = when {
            mimeType.equals("image/avif", ignoreCase = true) -> avifDetection != null
            mimeType.equals("image/jpeg", ignoreCase = true) -> platformGainMapAttached
            else -> platformGainMapAttached
        }
        return if (hasGainMap && hdrDisplayCapable) GainMapPlaybackMode.HDR else GainMapPlaybackMode.SDR
    }

    /** Linear-light HDR values from SDR linear values + encoded gain bytes. */
    fun applyGainMap(
        sdrLinear: FloatArray,
        gainBytes: ByteArray,
        hdrCapacityMax: Float = DEFAULT_HDR_CAPACITY_MAX,
        headroom: Float = 1f,
    ): FloatArray {
        require(sdrLinear.size == gainBytes.size) { "SDR/gain planes must match" }
        val clampedHeadroom = headroom.coerceIn(0f, 1f)
        return FloatArray(sdrLinear.size) { i ->
            val gain = (gainBytes[i].toInt() and 0xFF) / 255f
            val stops = gain * hdrCapacityMax * clampedHeadroom
            sdrLinear[i] * 2f.pow(stops)
        }
    }
}
