package com.vayunmathur.camera.domain

import kotlin.math.abs

/**
 * Hardware/OS encoder frame-size constraints used to plan an AVIF tile grid.
 * Pure JVM (no Android types) so tile planning is host-testable.
 */
data class AvifCodecLimits(
    val minWidth: Int,
    val maxWidth: Int,
    val minHeight: Int,
    val maxHeight: Int,
    val maxArea: Long,
    val widthAlignment: Int = MIN_EVEN_ALIGNMENT,
    val heightAlignment: Int = MIN_EVEN_ALIGNMENT,
    val canSwapWidthHeight: Boolean = true,
) {
    /** Default alignment constants for [AvifCodecLimits]. */
    companion object {
        internal const val MIN_EVEN_ALIGNMENT = 2
    }
}

/**
 * Uniform tile grid plan for an AVIF still of [outputWidth] x [outputHeight]:
 * [cols] x [rows] tiles, each encoded at [tileWidth] x [tileHeight].
 */
data class AvifTilePlan(
    val cols: Int,
    val rows: Int,
    val tileWidth: Int,
    val tileHeight: Int,
    val outputWidth: Int,
    val outputHeight: Int,
) {
    /** Total number of encoded AV1 tiles (`cols * rows`). */
    val tileCount: Int get() = cols * rows

    /** True when the still requires a multi-tile `grid` item. */
    val isTiled: Boolean get() = tileCount > 1
}

/** Source rectangle inside the image for one tile `(col, row)`. */
data class AvifTileBounds(
    val srcX: Int,
    val srcY: Int,
    val validWidth: Int,
    val validHeight: Int,
)

/**
 * Plans uniform AVIF tile grids for stills that may exceed an OS `video/av01`
 * encoder's single-frame dimension or macroblock-area cap, and extracts/clamps
 * tile pixel buffers when border tiles extend past image bounds.
 */
object AvifTileGrid {

    private const val MIN_EVEN = 2
    private const val MAX_GRID_DIM = 64

    /**
     * Plans a uniform `(cols, rows, tileWidth, tileHeight)` grid for an image
     * of [width] x [height] under [limits].
     *
     * Picks a single `1x1` frame whenever the aligned dimensions fit the codec's
     * single-frame cap; otherwise selects the grid with the fewest tiles
     * (breaking ties by least total padded area, then most square tile aspect).
     * Returns null when inputs or codec limits are degenerate or unsatisfiable.
     */
    fun plan(width: Int, height: Int, limits: AvifCodecLimits): AvifTilePlan? {
        if (width <= 0 || height <= 0 || !limitsValid(limits)) return null

        val alignW = evenAlignment(limits.widthAlignment)
        val alignH = evenAlignment(limits.heightAlignment)
        val minW = alignUp(maxOf(limits.minWidth, MIN_EVEN), alignW)
        val minH = alignUp(maxOf(limits.minHeight, MIN_EVEN), alignH)

        // Fast path: 1x1 frame when the aligned image fits directly.
        val singleW = alignUp(maxOf(width, minW), alignW)
        val singleH = alignUp(maxOf(height, minH), alignH)
        if (fits(singleW, singleH, limits)) {
            return AvifTilePlan(1, 1, singleW, singleH, width, height)
        }
        return searchBestGrid(width, height, limits, alignW, alignH, minW, minH)
    }

    @Suppress("LongParameterList")
    private fun searchBestGrid(
        width: Int,
        height: Int,
        limits: AvifCodecLimits,
        alignW: Int,
        alignH: Int,
        minW: Int,
        minH: Int,
    ): AvifTilePlan? {
        var best: AvifTilePlan? = null
        for (cols in 1..MAX_GRID_DIM) {
            val tileW = alignUp(maxOf(ceilDiv(width, cols), minW), alignW)
            if ((cols - 1).toLong() * tileW >= width) continue
            for (rows in 1..MAX_GRID_DIM) {
                if (best != null && cols * rows > best.tileCount) break
                val tileH = alignUp(maxOf(ceilDiv(height, rows), minH), alignH)
                if ((rows - 1).toLong() * tileH >= height || !fits(tileW, tileH, limits)) continue
                val candidate = AvifTilePlan(cols, rows, tileW, tileH, width, height)
                if (isBetterPlan(candidate, best)) best = candidate
            }
        }
        return best
    }

    private fun isBetterPlan(candidate: AvifTilePlan, current: AvifTilePlan?): Boolean {
        if (current == null) return true
        if (candidate.tileCount != current.tileCount) return candidate.tileCount < current.tileCount
        val candArea = (candidate.cols.toLong() * candidate.tileWidth) *
            (candidate.rows.toLong() * candidate.tileHeight)
        val currArea = (current.cols.toLong() * current.tileWidth) *
            (current.rows.toLong() * current.tileHeight)
        if (candArea != currArea) return candArea < currArea
        return abs(candidate.tileWidth - candidate.tileHeight) < abs(current.tileWidth - current.tileHeight)
    }

    /**
     * Aligns a single auxiliary frame (such as an Ultra HDR grayscale gain map)
     * to even codec-aligned dimensions that fit within [limits]. Scales down
     * proportionally only if the frame exceeds the codec's single-frame cap.
     */
    fun alignSingleFrame(width: Int, height: Int, limits: AvifCodecLimits): Pair<Int, Int>? {
        if (width <= 0 || height <= 0 || !limitsValid(limits)) return null
        val alignW = evenAlignment(limits.widthAlignment)
        val alignH = evenAlignment(limits.heightAlignment)
        val minW = alignUp(maxOf(limits.minWidth, MIN_EVEN), alignW)
        val minH = alignUp(maxOf(limits.minHeight, MIN_EVEN), alignH)

        var w = alignUp(maxOf(width, minW), alignW)
        var h = alignUp(maxOf(height, minH), alignH)
        if (fits(w, h, limits)) return w to h

        // Scale down into the single-frame cap while keeping alignment.
        val capW = if (limits.canSwapWidthHeight && height > width) {
            maxOf(limits.maxWidth, limits.maxHeight)
        } else {
            limits.maxWidth
        }
        val capH = if (limits.canSwapWidthHeight && height > width) {
            minOf(limits.maxWidth, limits.maxHeight)
        } else {
            limits.maxHeight
        }
        val dimScale = minOf(capW.toDouble() / w, capH.toDouble() / h, 1.0)
        val areaScale = kotlin.math.sqrt(limits.maxArea.toDouble() / (w.toDouble() * h.toDouble())).coerceAtMost(1.0)
        val scale = minOf(dimScale, areaScale)
        w = alignDown((w * scale).toInt(), alignW).coerceAtLeast(minW)
        h = alignDown((h * scale).toInt(), alignH).coerceAtLeast(minH)
        return if (fits(w, h, limits)) w to h else null
    }

    /** Computes the valid source region for tile `(col, row)` in [plan]. */
    fun tileBounds(plan: AvifTilePlan, col: Int, row: Int): AvifTileBounds {
        require(col in 0 until plan.cols && row in 0 until plan.rows) {
            "Tile ($col, $row) out of ${plan.cols}x${plan.rows}"
        }
        val srcX = (col * plan.tileWidth).coerceAtMost(plan.outputWidth - 1)
        val srcY = (row * plan.tileHeight).coerceAtMost(plan.outputHeight - 1)
        val validW = minOf(plan.tileWidth, plan.outputWidth - srcX).coerceAtLeast(1)
        val validH = minOf(plan.tileHeight, plan.outputHeight - srcY).coerceAtLeast(1)
        return AvifTileBounds(srcX, srcY, validW, validH)
    }

    /**
     * Repeats the rightmost valid column and bottommost valid row in place so
     * partial border tiles have clamped edge pixels instead of black padding.
     *
     * Expects the top-left [validWidth] x [validHeight] pixels of [tileArgb]
     * (row stride = [tileWidth]) to already be populated.
     */
    fun clampTileEdgesInPlace(
        tileArgb: IntArray,
        tileWidth: Int,
        tileHeight: Int,
        validWidth: Int,
        validHeight: Int,
    ) {
        require(tileWidth > 0 && tileHeight > 0 && validWidth in 1..tileWidth && validHeight in 1..tileHeight) {
            "Invalid tile clamp ${validWidth}x$validHeight into ${tileWidth}x$tileHeight"
        }
        require(tileArgb.size >= tileWidth * tileHeight) {
            "Tile buffer too small: ${tileArgb.size} < ${tileWidth * tileHeight}"
        }
        if (validWidth < tileWidth) {
            for (y in 0 until validHeight) {
                val rowStart = y * tileWidth
                val edgePixel = tileArgb[rowStart + validWidth - 1]
                for (x in validWidth until tileWidth) {
                    tileArgb[rowStart + x] = edgePixel
                }
            }
        }
        if (validHeight < tileHeight) {
            val lastValidRow = (validHeight - 1) * tileWidth
            for (y in validHeight until tileHeight) {
                System.arraycopy(tileArgb, lastValidRow, tileArgb, y * tileWidth, tileWidth)
            }
        }
    }

    /**
     * Extracts tile `(col, row)` from a full-image row-major [srcArgb] array
     * into [dstTileArgb], clamping any border pixels past image bounds.
     */
    fun extractTileArgb(
        srcArgb: IntArray,
        plan: AvifTilePlan,
        col: Int,
        row: Int,
        dstTileArgb: IntArray = IntArray(plan.tileWidth * plan.tileHeight),
    ): IntArray {
        require(srcArgb.size >= plan.outputWidth * plan.outputHeight) {
            "Source buffer too small: ${srcArgb.size} < ${plan.outputWidth * plan.outputHeight}"
        }
        val bounds = tileBounds(plan, col, row)
        for (y in 0 until bounds.validHeight) {
            val srcOffset = (bounds.srcY + y) * plan.outputWidth + bounds.srcX
            System.arraycopy(srcArgb, srcOffset, dstTileArgb, y * plan.tileWidth, bounds.validWidth)
        }
        clampTileEdgesInPlace(dstTileArgb, plan.tileWidth, plan.tileHeight, bounds.validWidth, bounds.validHeight)
        return dstTileArgb
    }

    /**
     * Resamples a grayscale plane [src] ([srcWidth] x [srcHeight]) to
     * [dstWidth] x [dstHeight] via bilinear interpolation (returns [src]
     * unchanged when dimensions already match).
     */
    fun resizeGrayscale(
        src: ByteArray,
        srcWidth: Int,
        srcHeight: Int,
        dstWidth: Int,
        dstHeight: Int,
    ): ByteArray {
        if (srcWidth == dstWidth && srcHeight == dstHeight) return src
        require(srcWidth > 0 && srcHeight > 0 && dstWidth > 0 && dstHeight > 0) {
            "Invalid grayscale resize ${srcWidth}x$srcHeight -> ${dstWidth}x$dstHeight"
        }
        require(src.size >= srcWidth * srcHeight) {
            "Grayscale source too small: ${src.size} < ${srcWidth * srcHeight}"
        }
        val dst = ByteArray(dstWidth * dstHeight)
        val scaleX = srcWidth.toDouble() / dstWidth
        val scaleY = srcHeight.toDouble() / dstHeight
        for (dy in 0 until dstHeight) {
            val sy = ((dy + 0.5) * scaleY - 0.5).coerceIn(0.0, (srcHeight - 1).toDouble())
            val y0 = sy.toInt()
            val y1 = minOf(y0 + 1, srcHeight - 1)
            val fy = sy - y0
            val row0 = y0 * srcWidth
            val row1 = y1 * srcWidth
            val dstRow = dy * dstWidth
            for (dx in 0 until dstWidth) {
                val sx = ((dx + 0.5) * scaleX - 0.5).coerceIn(0.0, (srcWidth - 1).toDouble())
                val x0 = sx.toInt()
                val x1 = minOf(x0 + 1, srcWidth - 1)
                val fx = sx - x0
                val p00 = src[row0 + x0].toInt() and BYTE_MASK
                val p10 = src[row0 + x1].toInt() and BYTE_MASK
                val p01 = src[row1 + x0].toInt() and BYTE_MASK
                val p11 = src[row1 + x1].toInt() and BYTE_MASK
                val top = p00 + (p10 - p00) * fx
                val bot = p01 + (p11 - p01) * fx
                val value = (top + (bot - top) * fy + 0.5).toInt().coerceIn(0, BYTE_MASK)
                dst[dstRow + dx] = value.toByte()
            }
        }
        return dst
    }

    private const val BYTE_MASK = 0xFF

    private fun limitsValid(limits: AvifCodecLimits): Boolean =
        limits.minWidth > 0 && limits.minHeight > 0 &&
            limits.maxWidth >= limits.minWidth && limits.maxHeight >= limits.minHeight &&
            limits.maxArea > 0L

    private fun evenAlignment(alignment: Int): Int = when {
        alignment <= MIN_EVEN -> MIN_EVEN
        alignment % MIN_EVEN == 0 -> alignment
        else -> alignment * MIN_EVEN
    }

    private fun alignUp(value: Int, alignment: Int): Int =
        ((value + alignment - 1) / alignment) * alignment

    private fun alignDown(value: Int, alignment: Int): Int =
        (value / alignment) * alignment

    private fun ceilDiv(a: Int, b: Int): Int = (a + b - 1) / b

    private fun fits(w: Int, h: Int, limits: AvifCodecLimits): Boolean {
        if (w.toLong() * h.toLong() > limits.maxArea) return false
        val normal = w in limits.minWidth..limits.maxWidth && h in limits.minHeight..limits.maxHeight
        if (normal) return true
        return limits.canSwapWidthHeight &&
            w in limits.minHeight..limits.maxHeight &&
            h in limits.minWidth..limits.maxWidth
    }
}
