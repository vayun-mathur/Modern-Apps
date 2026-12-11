package com.vayunmathur.camera.domain

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * ISO 21496-1 gain-map parameters for one (single-channel) gain map.
 *
 * The gain map stores, per pixel, the log-ratio between the HDR and
 * SDR renditions: `gain = ((log2(hdr / sdr) - min) / (max - min)) ^
 * (1 / gamma)`, quantised to one byte. Reconstruction inverts it:
 * `hdr = sdr * 2 ^ (min + gain ^ gamma * (max - min))`, with the
 * exponent scaled by the display's available headroom relative to
 * [hdrCapacityMax]. The defaults give a 4x (2-stop) boost ceiling,
 * which matches the `tmap` metadata the Rust mux writes.
 */
data class GainMapParams(
    val min: Float = 0f,
    val max: Float = 2f,
    val gamma: Float = 1f,
    val offsetSdr: Float = 0f,
    val offsetHdr: Float = 0f,
    val hdrCapacityMin: Float = 0f,
    val hdrCapacityMax: Float = 2f,
) {
    companion object {
        val DEFAULT = GainMapParams()
    }
}

/** Pure gain-map encode/decode math (host-testable, no Android types). */
object GainMapMath {

    /** Encoded gain byte for one pixel from its HDR and SDR luminance. */
    fun encodeGainByte(hdr: Float, sdr: Float, params: GainMapParams = GainMapParams.DEFAULT): Int {
        val range = params.max - params.min
        if (range <= 0f) return 0
        val ratio = (hdr + params.offsetHdr) / (sdr + params.offsetSdr).coerceAtLeast(1e-6f)
        val logRatio = (kotlin.math.ln(ratio.coerceAtLeast(1e-6f)) / kotlin.math.ln(2f)).toFloat()
        val normalised = ((logRatio - params.min) / range).coerceIn(0f, 1f)
        val gammaEncoded = if (params.gamma == 1f) {
            normalised
        } else {
            normalised.pow(1f / params.gamma)
        }
        return (gammaEncoded * 255f).roundToInt().coerceIn(0, 255)
    }

    /** Linear multiplier the gain byte applies to the SDR pixel. */
    fun decodeRatio(gainByte: Int, params: GainMapParams = GainMapParams.DEFAULT, headroom: Float = 1f): Float {
        val normalised = gainByte.coerceIn(0, 255) / 255f
        val linear = if (params.gamma == 1f) normalised else normalised.pow(params.gamma)
        val stops = (params.min + linear * (params.max - params.min)) * headroom.coerceIn(0f, 1f)
        return 2f.pow(stops)
    }

    /** Grayscale gain bytes for paired HDR/SDR luminance planes. */
    fun encodeGainMap(hdrLuma: FloatArray, sdrLuma: FloatArray, params: GainMapParams = GainMapParams.DEFAULT): ByteArray {
        require(hdrLuma.size == sdrLuma.size) { "HDR/SDR planes must match" }
        return ByteArray(hdrLuma.size) { i -> encodeGainByte(hdrLuma[i], sdrLuma[i], params).toByte() }
    }

    /**
     * Converts Android `Gainmap`'s linear ratio/headroom metadata into ISO 21496-1
     * single-channel log2 [GainMapParams] for the AVIF `tmap` box. Falls back
     * field-by-field to [GainMapParams.DEFAULT] when any HAL value is non-finite
     * or degenerate so malformed metadata never produces NaN/inverted stops.
     */
    @Suppress("LongParameterList")
    fun fromLinearGainMap(
        ratioMin: FloatArray,
        ratioMax: FloatArray,
        gamma: FloatArray,
        epsilonSdr: FloatArray,
        epsilonHdr: FloatArray,
        minDisplayRatioForHdrTransition: Float,
        displayRatioForFullHdr: Float,
    ): GainMapParams {
        val default = GainMapParams.DEFAULT
        val minLinear = positiveMean(ratioMin)
        val maxLinear = positiveMean(ratioMax)
        val minStops = minLinear?.let { log2(it) } ?: default.min
        val rawMaxStops = maxLinear?.let { log2(it) } ?: default.max
        val maxStops = if (rawMaxStops > minStops) rawMaxStops else minStops + default.max
        val gammaVal = positiveMean(gamma) ?: default.gamma
        val offsetSdr = finiteMean(epsilonSdr) ?: default.offsetSdr
        val offsetHdr = finiteMean(epsilonHdr) ?: default.offsetHdr
        val capMin = positiveLog2OrNull(minDisplayRatioForHdrTransition)?.coerceAtLeast(0f)
            ?: default.hdrCapacityMin
        val rawCapMax = positiveLog2OrNull(displayRatioForFullHdr) ?: default.hdrCapacityMax
        val capMax = rawCapMax.coerceAtLeast(capMin)
        return GainMapParams(
            min = minStops,
            max = maxStops,
            gamma = gammaVal,
            offsetSdr = offsetSdr,
            offsetHdr = offsetHdr,
            hdrCapacityMin = capMin,
            hdrCapacityMax = capMax,
        )
    }

    private fun log2(value: Float): Float = (kotlin.math.ln(value.toDouble()) / kotlin.math.ln(2.0)).toFloat()

    private fun positiveLog2OrNull(value: Float): Float? =
        if (value.isFinite() && value > 0f) log2(value) else null

    private fun positiveMean(values: FloatArray): Float? {
        var sum = 0.0
        var count = 0
        for (v in values) {
            if (v.isFinite() && v > 0f) {
                sum += v
                count++
            }
        }
        return if (count > 0) (sum / count).toFloat() else null
    }

    private fun finiteMean(values: FloatArray): Float? {
        var sum = 0.0
        var count = 0
        for (v in values) {
            if (v.isFinite()) {
                sum += v
                count++
            }
        }
        return if (count > 0) (sum / count).toFloat() else null
    }
}
