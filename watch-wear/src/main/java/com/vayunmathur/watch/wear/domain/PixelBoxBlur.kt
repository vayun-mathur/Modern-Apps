package com.vayunmathur.watch.wear.domain

/**
 * Computes a proportional blur radius for a downscaled album-art thumbnail
 * so the blurred backdrop has consistent softness across 64–128 px sources.
 */
fun computeBackdropBlurRadius(
    width: Int,
    height: Int,
): Int = (maxOf(width, height) / 14).coerceIn(2, 12)

/**
 * Pure multi-pass separable box blur over packed `ARGB_8888` [pixels]
 * (`width * height`).
 *
 * Three separable passes closely approximate a smooth Gaussian blur in
 * `O(width * height)` time independent of [radius], clamping border pixels
 * so edges stay rich with zero dark vignette bleed. On a 96–128 px album-art
 * thumbnail this completes in well under 1 ms and renders identically across
 * Wear OS hardware, Robolectric, and Layoutlib previews.
 */
fun boxBlurArgb(
    pixels: IntArray,
    width: Int,
    height: Int,
    radius: Int,
    passes: Int = 3,
): IntArray {
    if (width <= 0 || height <= 0 || pixels.size < width * height) return pixels.copyOf()
    val clampedRadius = radius.coerceAtMost(maxOf(width, height) - 1)
    if (clampedRadius <= 0 || passes <= 0) return pixels.copyOf()

    val count = width * height
    var src = pixels.copyOf(count)
    var dst = IntArray(count)
    repeat(passes) {
        blurHorizontal(src, dst, width, height, clampedRadius)
        blurVertical(dst, src, width, height, clampedRadius)
    }
    return src
}

private fun blurHorizontal(
    src: IntArray,
    dst: IntArray,
    width: Int,
    height: Int,
    radius: Int,
) {
    val window = radius * 2 + 1
    val lastX = width - 1
    for (y in 0 until height) {
        val row = y * width
        val firstPx = src[row]
        var aSum = ((firstPx ushr 24) and 0xFF) * (radius + 1)
        var rSum = ((firstPx ushr 16) and 0xFF) * (radius + 1)
        var gSum = ((firstPx ushr 8) and 0xFF) * (radius + 1)
        var bSum = (firstPx and 0xFF) * (radius + 1)
        for (i in 1..radius) {
            val px = src[row + i.coerceAtMost(lastX)]
            aSum += (px ushr 24) and 0xFF
            rSum += (px ushr 16) and 0xFF
            gSum += (px ushr 8) and 0xFF
            bSum += px and 0xFF
        }
        for (x in 0 until width) {
            dst[row + x] =
                ((aSum / window) shl 24) or
                ((rSum / window) shl 16) or
                ((gSum / window) shl 8) or
                (bSum / window)
            val addPx = src[row + (x + radius + 1).coerceAtMost(lastX)]
            val subPx = src[row + (x - radius).coerceAtLeast(0)]
            aSum += ((addPx ushr 24) and 0xFF) - ((subPx ushr 24) and 0xFF)
            rSum += ((addPx ushr 16) and 0xFF) - ((subPx ushr 16) and 0xFF)
            gSum += ((addPx ushr 8) and 0xFF) - ((subPx ushr 8) and 0xFF)
            bSum += (addPx and 0xFF) - (subPx and 0xFF)
        }
    }
}

private fun blurVertical(
    src: IntArray,
    dst: IntArray,
    width: Int,
    height: Int,
    radius: Int,
) {
    val window = radius * 2 + 1
    val lastY = height - 1
    for (x in 0 until width) {
        val firstPx = src[x]
        var aSum = ((firstPx ushr 24) and 0xFF) * (radius + 1)
        var rSum = ((firstPx ushr 16) and 0xFF) * (radius + 1)
        var gSum = ((firstPx ushr 8) and 0xFF) * (radius + 1)
        var bSum = (firstPx and 0xFF) * (radius + 1)
        for (i in 1..radius) {
            val px = src[i.coerceAtMost(lastY) * width + x]
            aSum += (px ushr 24) and 0xFF
            rSum += (px ushr 16) and 0xFF
            gSum += (px ushr 8) and 0xFF
            bSum += px and 0xFF
        }
        for (y in 0 until height) {
            dst[y * width + x] =
                ((aSum / window) shl 24) or
                ((rSum / window) shl 16) or
                ((gSum / window) shl 8) or
                (bSum / window)
            val addPx = src[(y + radius + 1).coerceAtMost(lastY) * width + x]
            val subPx = src[(y - radius).coerceAtLeast(0) * width + x]
            aSum += ((addPx ushr 24) and 0xFF) - ((subPx ushr 24) and 0xFF)
            rSum += ((addPx ushr 16) and 0xFF) - ((subPx ushr 16) and 0xFF)
            gSum += ((addPx ushr 8) and 0xFF) - ((subPx ushr 8) and 0xFF)
            bSum += (addPx and 0xFF) - (subPx and 0xFF)
        }
    }
}
