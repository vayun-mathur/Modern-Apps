package com.vayunmathur.camera.domain

import com.google.zxing.common.BitMatrix
import kotlin.math.max
import kotlin.math.min

/**
 * Pure luma preprocessing and local-adaptive binarization helpers for stylized
 * 2D QR codes (circular/dotted modules, rounded finder eyes, low-contrast
 * pastels, color gradients, shadows, and inverted dark-mode codes).
 *
 * Pure JVM/Kotlin with zero Android imports so unit tests exercise the exact
 * production path directly.
 */
object StylizedQrPreprocess {
    /**
     * Bradley-Roth integral-image local adaptive binarizer. Unlike ZXing's
     * HybridBinarizer (which skips 8x8 blocks whose max-min <= 24), this tracks
     * smooth illumination gradients and low-contrast pastel/colored QR codes
     * down to ~15 luma levels.
     */
    fun adaptiveIntegralBinarize(
        luma: ByteArray,
        width: Int,
        height: Int,
        windowDivisor: Int = 8,
        thresholdRatio: Float = 0.06f,
        inverted: Boolean = false,
    ): BitMatrix {
        val bits = BitMatrix(width, height)
        if (width <= 0 || height <= 0 || luma.size < width * height) return bits

        // 1-indexed prefix sum table: (width + 1) * (height + 1)
        val stride = width + 1
        val integral = LongArray(stride * (height + 1))
        for (y in 0 until height) {
            var rowSum = 0L
            val srcRow = y * width
            val dstRow = (y + 1) * stride
            val prevRow = y * stride
            for (x in 0 until width) {
                rowSum += luma[srcRow + x].toInt() and 0xFF
                integral[dstRow + x + 1] = integral[prevRow + x + 1] + rowSum
            }
        }

        val halfWin = max(4, min(width, height) / (windowDivisor * 2))
        val keepFactor = if (inverted) 1f + thresholdRatio else 1f - thresholdRatio
        val minDiff = 4L

        for (y in 0 until height) {
            val y1 = max(0, y - halfWin)
            val y2 = min(height - 1, y + halfWin)
            val r1 = y1 * stride
            val r2 = (y2 + 1) * stride
            val srcRow = y * width
            for (x in 0 until width) {
                val x1 = max(0, x - halfWin)
                val x2 = min(width - 1, x + halfWin)
                val count = ((x2 - x1 + 1) * (y2 - y1 + 1)).toLong()
                val sum =
                    integral[r2 + x2 + 1] - integral[r1 + x2 + 1] -
                        integral[r2 + x1] + integral[r1 + x1]
                val v = (luma[srcRow + x].toInt() and 0xFF).toLong()
                val isDark =
                    if (inverted) {
                        v * count > (sum * keepFactor).toLong() && v * count - sum > minDiff * count
                    } else {
                        v * count < (sum * keepFactor).toLong() && sum - v * count > minDiff * count
                    }
                if (isDark) bits.set(x, y)
            }
        }
        return bits
    }

    /**
     * Percentile-clipped (2%..98%) linear contrast stretch into full 0..255
     * range, rescuing pastel / colored / washed-out QR codes.
     */
    fun contrastStretch(
        luma: ByteArray,
        width: Int,
        height: Int,
    ): ByteArray {
        val n = width * height
        if (n <= 0 || luma.size < n) return luma
        val hist = IntArray(256)
        for (i in 0 until n) hist[luma[i].toInt() and 0xFF]++

        val loTarget = max(1, n / 50)
        val hiTarget = max(1, n - n / 50)
        var acc = 0
        var lo = 0
        var hi = 255
        var foundLo = false
        for (v in 0..255) {
            acc += hist[v]
            if (!foundLo && acc >= loTarget) {
                lo = v
                foundLo = true
            }
            if (acc >= hiTarget) {
                hi = v
                break
            }
        }
        val span = hi - lo
        if (span < 6 || (lo <= 8 && hi >= 247)) return luma

        val lut =
            ByteArray(256) { v ->
                val clamped = ((v - lo) * 255 / span).coerceIn(0, 255)
                clamped.toByte()
            }
        return ByteArray(n) { i -> lut[luma[i].toInt() and 0xFF] }
    }

    /**
     * Morphological dark-erosion (min-filter of radius [erodeRadius]) followed by
     * a 3x3 box blur. Bridges white gaps between circular/dotted/diamond/rounded
     * modules and closes segmented finder rings into solid squares so both
     * ZXing and [StylizedQrDetector] lock on cleanly.
     */
    fun bridgeDotsAndSmooth(
        luma: ByteArray,
        width: Int,
        height: Int,
        erodeRadius: Int = 1,
        inverted: Boolean = false,
    ): ByteArray {
        val n = width * height
        if (width < 5 || height < 5 || luma.size < n) return luma
        val r = erodeRadius.coerceIn(1, 2)

        // Separable horizontal then vertical min-filter (or max-filter if inverted)
        val tmp = ByteArray(n)
        val eroded = ByteArray(n)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                var best = luma[row + x].toInt() and 0xFF
                val x0 = max(0, x - r)
                val x1 = min(width - 1, x + r)
                for (xx in x0..x1) {
                    val v = luma[row + xx].toInt() and 0xFF
                    best = if (inverted) max(best, v) else min(best, v)
                }
                tmp[row + x] = best.toByte()
            }
        }
        for (y in 0 until height) {
            val y0 = max(0, y - r)
            val y1 = min(height - 1, y + r)
            for (x in 0 until width) {
                var best = tmp[y * width + x].toInt() and 0xFF
                for (yy in y0..y1) {
                    val v = tmp[yy * width + x].toInt() and 0xFF
                    best = if (inverted) max(best, v) else min(best, v)
                }
                eroded[y * width + x] = best.toByte()
            }
        }

        // Light 3x3 box blur to soften dot edges into continuous strokes
        val out = ByteArray(n)
        for (y in 0 until height) {
            val ym = max(0, y - 1) * width
            val yc = y * width
            val yp = min(height - 1, y + 1) * width
            for (x in 0 until width) {
                val xm = max(0, x - 1)
                val xp = min(width - 1, x + 1)
                val sum =
                    (eroded[ym + xm].toInt() and 0xFF) +
                        (eroded[ym + x].toInt() and 0xFF) +
                        (eroded[ym + xp].toInt() and 0xFF) +
                        (eroded[yc + xm].toInt() and 0xFF) +
                        (eroded[yc + x].toInt() and 0xFF) +
                        (eroded[yc + xp].toInt() and 0xFF) +
                        (eroded[yp + xm].toInt() and 0xFF) +
                        (eroded[yp + x].toInt() and 0xFF) +
                        (eroded[yp + xp].toInt() and 0xFF)
                out[yc + x] = (sum / 9).toByte()
            }
        }
        return out
    }

    /** 2x2 area-average downscale for oversized/high-res stylized frames. */
    fun downscale2x(
        luma: ByteArray,
        width: Int,
        height: Int,
    ): LumaImage {
        val nw = width / 2
        val nh = height / 2
        val out = ByteArray(nw * nh)
        for (y in 0 until nh) {
            val r0 = (y * 2) * width
            val r1 = (y * 2 + 1) * width
            val dst = y * nw
            for (x in 0 until nw) {
                val sx = x * 2
                val sum =
                    (luma[r0 + sx].toInt() and 0xFF) +
                        (luma[r0 + sx + 1].toInt() and 0xFF) +
                        (luma[r1 + sx].toInt() and 0xFF) +
                        (luma[r1 + sx + 1].toInt() and 0xFF)
                out[dst + x] = (sum ushr 2).toByte()
            }
        }
        return LumaImage(out, nw, nh)
    }

    /** Crops the central [fraction] of the luma frame for distant/small codes. */
    fun cropCenter(
        luma: ByteArray,
        width: Int,
        height: Int,
        fraction: Float = 0.65f,
    ): LumaImage {
        val cw = (width * fraction).toInt().coerceAtLeast(16).coerceAtMost(width)
        val ch = (height * fraction).toInt().coerceAtLeast(16).coerceAtMost(height)
        val ox = (width - cw) / 2
        val oy = (height - ch) / 2
        val out = ByteArray(cw * ch)
        for (y in 0 until ch) {
            System.arraycopy(luma, (oy + y) * width + ox, out, y * cw, cw)
        }
        return LumaImage(out, cw, ch)
    }
}

/** Tightly packed grayscale image (stride == width). */
data class LumaImage(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
) {
    override fun equals(other: Any?): Boolean =
        other is LumaImage && width == other.width && height == other.height && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * (31 * width + height) + bytes.contentHashCode()
}
