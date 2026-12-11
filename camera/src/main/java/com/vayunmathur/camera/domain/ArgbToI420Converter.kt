package com.vayunmathur.camera.domain

import java.nio.ByteBuffer

/**
 * One destination plane of a YUV 4:2:0 image: the backing [buffer] plus its strides, i.e. the
 * fields of `android.media.Image.Plane` without the Android type, so the conversion stays pure
 * JVM and unit-testable. Row `r`, sample `i` lives at `r * rowStride + i * pixelStride`.
 */
class YuvPlane(val buffer: ByteBuffer, val rowStride: Int, val pixelStride: Int)

/**
 * Converts ARGB_8888 pixels (as returned by `Bitmap.getPixels`) to YUV 4:2:0, writing into
 * caller-provided planes of any layout the encoder hands out: fully planar I420 (pixelStride 1)
 * or semi-planar NV12/NV21, whose U and V planes alias one buffer with pixelStride 2.
 *
 * Two modes are supported:
 * - [fullRangeBt709] = `false` (default): BT.601 limited-range with top-left chroma sampling,
 *   preserving bit-identical output for `MotionPhotoEncoder`.
 * - [fullRangeBt709] = `true`: full-range BT.709 (0..255 luma and chroma) with 2x2 box-averaged
 *   chroma for crisp photographic AVIF stills.
 *
 * Each source row is converted into a scratch row first and written with one bulk
 * `ByteBuffer.put` per plane row. For pixelStride > 1 the destination row span is bulk-read,
 * patched and bulk-written back, so the interleaved bytes belonging to the other chroma plane
 * survive and the U/V write order does not matter.
 * Instances hold per-size scratch buffers: reuse one per encode, not across threads.
 */
class ArgbToI420Converter(
    private val width: Int,
    private val height: Int,
    private val fullRangeBt709: Boolean = false,
) {

    init {
        require(width > 0 && height > 0) { "Invalid frame size ${width}x$height" }
    }

    private val chromaWidth = (width + 1) / 2
    private val yRow = ByteArray(width)
    private val uRow = ByteArray(chromaWidth)
    private val vRow = ByteArray(chromaWidth)
    private var strided = ByteArray(0)

    /** Converts [argb] (row-major, stride == width) into the [y], [u] and [v] planes. */
    fun convert(argb: IntArray, y: YuvPlane, u: YuvPlane, v: YuvPlane) {
        require(argb.size >= width * height) { "Need ${width * height} pixels, got ${argb.size}" }
        if (fullRangeBt709) {
            convertFullRangeBt709(argb, y, u, v)
            return
        }
        for (row in 0 until height) {
            val withChroma = row and 1 == 0
            convertRowBt601(argb, row * width, withChroma)
            writeRow(y, row, yRow, width)
            if (withChroma) {
                writeRow(u, row shr 1, uRow, chromaWidth)
                writeRow(v, row shr 1, vRow, chromaWidth)
            }
        }
    }

    /**
     * Writes a grayscale plane [gray] (row-major, one byte per pixel) directly into [y] and fills
     * [u] and [v] with neutral chroma (`128`), respecting both planar and semi-planar strides.
     */
    fun convertGrayscale(gray: ByteArray, y: YuvPlane, u: YuvPlane, v: YuvPlane) {
        require(gray.size >= width * height) { "Need ${width * height} gray bytes, got ${gray.size}" }
        uRow.fill(CHROMA_OFFSET.toByte())
        vRow.fill(CHROMA_OFFSET.toByte())
        for (row in 0 until height) {
            System.arraycopy(gray, row * width, yRow, 0, width)
            writeRow(y, row, yRow, width)
            if (row and 1 == 0) {
                writeRow(u, row shr 1, uRow, chromaWidth)
                writeRow(v, row shr 1, vRow, chromaWidth)
            }
        }
    }

    /** Full-range BT.709 (0..255) conversion with 2x2 box-averaged chroma. */
    private fun convertFullRangeBt709(argb: IntArray, y: YuvPlane, u: YuvPlane, v: YuvPlane) {
        for (row in 0 until height) {
            val base0 = row * width
            val withChroma = row and 1 == 0
            val base1 = if (row + 1 < height) base0 + width else base0
            for (x in 0 until width) {
                val c00 = argb[base0 + x]
                val r00 = (c00 shr RED_SHIFT) and CHANNEL_MASK
                val g00 = (c00 shr GREEN_SHIFT) and CHANNEL_MASK
                val b00 = c00 and CHANNEL_MASK
                yRow[x] = clamp(
                    (BT709_Y_R * r00 + BT709_Y_G * g00 + BT709_Y_B * b00 + BT709_ROUND) shr BT709_SHIFT,
                )
                if (withChroma && x and 1 == 0) {
                    val x1 = if (x + 1 < width) x + 1 else x
                    val c01 = argb[base0 + x1]
                    val c10 = argb[base1 + x]
                    val c11 = argb[base1 + x1]
                    val rSum = r00 +
                        ((c01 shr RED_SHIFT) and CHANNEL_MASK) +
                        ((c10 shr RED_SHIFT) and CHANNEL_MASK) +
                        ((c11 shr RED_SHIFT) and CHANNEL_MASK)
                    val gSum = g00 +
                        ((c01 shr GREEN_SHIFT) and CHANNEL_MASK) +
                        ((c10 shr GREEN_SHIFT) and CHANNEL_MASK) +
                        ((c11 shr GREEN_SHIFT) and CHANNEL_MASK)
                    val bSum = b00 +
                        (c01 and CHANNEL_MASK) +
                        (c10 and CHANNEL_MASK) +
                        (c11 and CHANNEL_MASK)
                    val cx = x shr 1
                    uRow[cx] = clamp(
                        ((BT709_U_R * rSum + BT709_U_G * gSum + BT709_U_B * bSum + BT709_CHROMA_ROUND)
                            shr BT709_CHROMA_SHIFT) + CHROMA_OFFSET,
                    )
                    vRow[cx] = clamp(
                        ((BT709_V_R * rSum + BT709_V_G * gSum + BT709_V_B * bSum + BT709_CHROMA_ROUND)
                            shr BT709_CHROMA_SHIFT) + CHROMA_OFFSET,
                    )
                }
            }
            writeRow(y, row, yRow, width)
            if (withChroma) {
                writeRow(u, row shr 1, uRow, chromaWidth)
                writeRow(v, row shr 1, vRow, chromaWidth)
            }
        }
    }

    /** Fills [yRow] (and, on even rows, [uRow]/[vRow]) from one source row starting at [base]. */
    private fun convertRowBt601(argb: IntArray, base: Int, withChroma: Boolean) {
        for (x in 0 until width) {
            val c = argb[base + x]
            val r = (c shr RED_SHIFT) and CHANNEL_MASK
            val g = (c shr GREEN_SHIFT) and CHANNEL_MASK
            val b = c and CHANNEL_MASK
            yRow[x] = clamp(((LUMA_R * r + LUMA_G * g + LUMA_B * b + ROUND) shr SHIFT) + LUMA_OFFSET)
            if (withChroma && x and 1 == 0) {
                val cx = x shr 1
                uRow[cx] = clamp(((U_R * r + U_G * g + U_B * b + ROUND) shr SHIFT) + CHROMA_OFFSET)
                vRow[cx] = clamp(((V_R * r + V_G * g + V_B * b + ROUND) shr SHIFT) + CHROMA_OFFSET)
            }
        }
    }

    /** Writes [count] samples of [src] into plane row [rowIndex], honouring both strides. */
    private fun writeRow(plane: YuvPlane, rowIndex: Int, src: ByteArray, count: Int) {
        // duplicate(): position changes stay local; the plane's own position/limit are untouched.
        val buf = plane.buffer.duplicate()
        val start = rowIndex * plane.rowStride
        if (plane.pixelStride == 1) {
            buf.position(start)
            buf.put(src, 0, count)
            return
        }
        // Span ends on the last sample, not on a full stride: the final row of an Image plane
        // is not padded, so reading (count * pixelStride) bytes would overrun the buffer.
        val span = (count - 1) * plane.pixelStride + 1
        if (strided.size < span) strided = ByteArray(span)
        buf.position(start)
        buf.get(strided, 0, span)
        for (i in 0 until count) strided[i * plane.pixelStride] = src[i]
        buf.position(start)
        buf.put(strided, 0, span)
    }

    private companion object {
        const val CHANNEL_MASK = 0xFF
        const val RED_SHIFT = 16
        const val GREEN_SHIFT = 8

        // BT.601 limited-range fixed-point (x256) weights, rounding bias and offsets.
        const val LUMA_R = 66
        const val LUMA_G = 129
        const val LUMA_B = 25
        const val U_R = -38
        const val U_G = -74
        const val U_B = 112
        const val V_R = 112
        const val V_G = -94
        const val V_B = -18
        const val ROUND = 128
        const val SHIFT = 8
        const val LUMA_OFFSET = 16
        const val CHROMA_OFFSET = 128
        const val SAMPLE_MAX = 255

        // BT.709 full-range fixed-point (x32768) weights: Kr=0.2126, Kg=0.7152, Kb=0.0722.
        // Y weights sum to 32768; U and V weights each sum to 0 so neutral grays map to 128.
        const val BT709_Y_R = 6966
        const val BT709_Y_G = 23436
        const val BT709_Y_B = 2366
        const val BT709_U_R = -3754
        const val BT709_U_G = -12630
        const val BT709_U_B = 16384
        const val BT709_V_R = 16384
        const val BT709_V_G = -14882
        const val BT709_V_B = -1502
        const val BT709_SHIFT = 15
        const val BT709_ROUND = 16384
        // 2x2 sum carries an extra factor of 4 -> shift by 15 + 2 = 17, round = 65536.
        const val BT709_CHROMA_SHIFT = 17
        const val BT709_CHROMA_ROUND = 65536

        fun clamp(value: Int): Byte = value.coerceIn(0, SAMPLE_MAX).toByte()
    }
}
