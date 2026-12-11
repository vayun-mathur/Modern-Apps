package com.vayunmathur.weather.domain.map

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import com.vayunmathur.weather.domain.ColorStop

/**
 * Colorize a row-major [values] grid (`w × h`, sampled from the R2 run
 * tiles by `WxStatic.regionValues`) into an opaque [ImageBitmap] using [ramp].
 * `NaN` values become fully transparent so gaps in coverage show the basemap.
 * The overall overlay translucency is applied by the `RasterLayer`, so pixels
 * here are fully opaque.
 */
fun colorizePixels(
    values: FloatArray,
    w: Int,
    h: Int,
    ramp: List<ColorStop>,
): IntArray {
    require(w > 0 && h > 0) { "invalid bitmap dimensions ${w}x$h" }
    val pixels = IntArray(w * h)
    val count = minOf(values.size, pixels.size)
    for (i in 0 until count) {
        pixels[i] = rampColor(values[i], ramp)
    }
    return pixels
}

fun pixelsToImageBitmap(
    pixels: IntArray,
    w: Int,
    h: Int,
): ImageBitmap {
    val bitmap = createBitmap(w, h)
    bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    return bitmap.asImageBitmap()
}

fun colorizeToBitmap(
    values: FloatArray,
    w: Int,
    h: Int,
    ramp: List<ColorStop>,
): ImageBitmap = pixelsToImageBitmap(colorizePixels(values, w, h, ramp), w, h)

/** ARGB color for a raw metric [value] on [ramp]; transparent when non-finite. */
private fun rampColor(
    value: Float,
    ramp: List<ColorStop>,
): Int {
    if (!value.isFinite() || ramp.isEmpty()) return 0
    val v = value.toDouble()
    if (v <= ramp.first().value) return ramp.first().color.toArgb()
    if (v >= ramp.last().value) return ramp.last().color.toArgb()
    for (i in 1 until ramp.size) {
        val hi = ramp[i]
        if (v <= hi.value) {
            val lo = ramp[i - 1]
            val span = hi.value - lo.value
            val t = if (span == 0.0) 0f else ((v - lo.value) / span).toFloat()
            return lerpArgb(lo.color.toArgb(), hi.color.toArgb(), t)
        }
    }
    return ramp.last().color.toArgb()
}

/** Linear blend of two opaque ARGB colors; result is opaque. */
private fun lerpArgb(
    a: Int,
    b: Int,
    t: Float,
): Int {
    val ar = (a ushr 16) and 0xFF
    val ag = (a ushr 8) and 0xFF
    val ab = a and 0xFF
    val br = (b ushr 16) and 0xFF
    val bg = (b ushr 8) and 0xFF
    val bb = b and 0xFF
    val r = (ar + (br - ar) * t).toInt().coerceIn(0, 255)
    val g = (ag + (bg - ag) * t).toInt().coerceIn(0, 255)
    val bl = (ab + (bb - ab) * t).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
}
