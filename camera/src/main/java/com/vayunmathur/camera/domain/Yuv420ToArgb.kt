package com.vayunmathur.camera.domain

/**
 * Pure YUV_420_888 -> ARGB conversion: the sensor-oriented pixel math a
 * Camera2 analysis frame needs to feed a `Bitmap` consumer
 * (`SelfieSegmenter.segment(Bitmap)`, `PanoramaEngine.offerFrame(Bitmap)`,
 * Motion-Photo frame copies), which CameraX frames get from
 * `ImageProxy.toBitmap()`.
 *
 * Semantics, deliberately identical to that path's contract:
 * - BT.601 limited range (Y 16-235, chroma centred on 128), the same
 *   colour science `YuvImage`/CameraX apply to these planes.
 * - Strides honoured exactly: every sample goes through
 *   `rowStride`/`pixelStride`, so HAL row padding and semi-planar
 *   (pixelStride 2) chroma are never mistaken for pixels.
 * - Sensor orientation preserved: the output is the unrotated sensor
 *   frame, exactly as `toBitmap()` hands it to the consumers above.
 *   Rotation is carried separately by the caller (as the CameraX paths
 *   carry `imageInfo.rotationDegrees`); this conversion neither knows
 *   nor invents it, and it applies no crop.
 *
 * Returns null when the planes cannot describe a full frame (fewer than
 * three planes, non-positive size, or a plane too short for its strides):
 * a partial bitmap would silently corrupt a mask/stitch, so the caller
 * drops the frame instead.
 */
object Yuv420ToArgb {

    /** Converts [planes] (Y, U, V in format order) to row-major ARGB ints. */
    fun convert(planes: List<PlaneView>, width: Int, height: Int): IntArray? {
        if (planes.size < 3 || width <= 0 || height <= 0) return null
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        if (!readable(yPlane, width, height)) return null
        val chromaWidth = (width + 1) / 2
        val chromaHeight = (height + 1) / 2
        if (!readable(uPlane, chromaWidth, chromaHeight)) return null
        if (!readable(vPlane, chromaWidth, chromaHeight)) return null

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride

        val out = IntArray(width * height)
        var offset = 0
        for (row in 0 until height) {
            val yRowOffset = row * yRowStride
            val chromaRow = row / 2
            val uRowOffset = chromaRow * uRowStride
            val vRowOffset = chromaRow * vRowStride
            for (col in 0 until width) {
                val chromaCol = col / 2
                val y = yBuf.get(yRowOffset + col * yPixelStride).toInt() and 0xFF
                val u = uBuf.get(uRowOffset + chromaCol * uPixelStride).toInt() and 0xFF
                val v = vBuf.get(vRowOffset + chromaCol * vPixelStride).toInt() and 0xFF
                out[offset++] = argb(y, u, v)
            }
        }
        return out
    }

    /**
     * Fused nearest-neighbour downscale + YUV_420_888 -> ARGB conversion:
     * only the [dstWidth] × [dstHeight] output pixels are sampled and converted,
     * matching `downscaleArgb(convert(planes, srcWidth, srcHeight), ...)` without
     * allocating or converting the full-resolution frame.
     */
    fun convertDownscaled(
        planes: List<PlaneView>,
        srcWidth: Int,
        srcHeight: Int,
        dstWidth: Int,
        dstHeight: Int,
    ): IntArray? {
        if (planes.size < 3 || srcWidth <= 0 || srcHeight <= 0 || dstWidth <= 0 || dstHeight <= 0) {
            return null
        }
        if (dstWidth == srcWidth && dstHeight == srcHeight) {
            return convert(planes, srcWidth, srcHeight)
        }
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        if (!readable(yPlane, srcWidth, srcHeight)) return null
        val chromaWidth = (srcWidth + 1) / 2
        val chromaHeight = (srcHeight + 1) / 2
        if (!readable(uPlane, chromaWidth, chromaHeight)) return null
        if (!readable(vPlane, chromaWidth, chromaHeight)) return null

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride

        val yColOffsets = IntArray(dstWidth) { dstX ->
            ((dstX.toLong() * srcWidth / dstWidth).toInt()) * yPixelStride
        }
        val uColOffsets = IntArray(dstWidth) { dstX ->
            (((dstX.toLong() * srcWidth / dstWidth).toInt()) ushr 1) * uPixelStride
        }
        val vColOffsets = IntArray(dstWidth) { dstX ->
            (((dstX.toLong() * srcWidth / dstWidth).toInt()) ushr 1) * vPixelStride
        }

        val out = IntArray(dstWidth * dstHeight)
        var offset = 0
        for (dstY in 0 until dstHeight) {
            val srcY = (dstY.toLong() * srcHeight / dstHeight).toInt()
            val yRowOffset = srcY * yRowStride
            val chromaRow = srcY ushr 1
            val uRowOffset = chromaRow * uRowStride
            val vRowOffset = chromaRow * vRowStride
            for (dstX in 0 until dstWidth) {
                val y = yBuf.get(yRowOffset + yColOffsets[dstX]).toInt() and 0xFF
                val u = uBuf.get(uRowOffset + uColOffsets[dstX]).toInt() and 0xFF
                val v = vBuf.get(vRowOffset + vColOffsets[dstX]).toInt() and 0xFF
                out[offset++] = argb(y, u, v)
            }
        }
        return out
    }

    private fun readable(plane: PlaneView, width: Int, height: Int): Boolean {
        if (plane.rowStride <= 0 || plane.pixelStride <= 0) return false
        val last = (height - 1).toLong() * plane.rowStride +
            (width - 1).toLong() * plane.pixelStride
        return last < plane.buffer.limit()
    }

    private fun argb(y: Int, u: Int, v: Int): Int {
        val c = y - 16
        val d = u - 128
        val e = v - 128
        val y298 = 298 * c + 128
        val r = ((y298 + 409 * e) shr 8).coerceIn(0, 255)
        val g = ((y298 - 100 * d - 208 * e) shr 8).coerceIn(0, 255)
        val b = ((y298 + 516 * d) shr 8).coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
