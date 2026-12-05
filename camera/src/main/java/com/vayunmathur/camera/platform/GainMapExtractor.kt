package com.vayunmathur.camera.platform

import android.graphics.Bitmap
import android.os.Build

/**
 * Extracts the gain map the HAL embedded in a JPEG_R still.
 *
 * Decoding a JPEG_R on API 34+ yields a [Bitmap] whose
 * `gainmap.gainmapContents` is the gain-map image the platform
 * parsed from the ISO 21496-1 container. Its pixels are the encoded
 * gain (luma), which the Rust AVIF mux re-encodes as the `tmap`
 * gain-map item. Returns null where the platform exposes no gain
 * map (older API, plain JPEG, host tests) — callers then keep the
 * JPEG_R bytes so HDR is never silently dropped.
 */
internal fun extractGainMapFrame(bitmap: Bitmap): GainMapFrame? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
    return runCatching {
        if (!bitmap.hasGainmap()) return null
        val contents = bitmap.gainmap?.gainmapContents ?: return null
        val width = contents.width
        val height = contents.height
        if (width <= 0 || height <= 0) return null
        val pixels = IntArray(width * height)
        contents.getPixels(pixels, 0, width, 0, 0, width, height)
        val gray = ByteArray(pixels.size)
        for (i in pixels.indices) {
            val px = pixels[i]
            val r = px shr 16 and 0xFF
            val g = px shr 8 and 0xFF
            val b = px and 0xFF
            gray[i] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
        }
        GainMapFrame(gray, width, height)
    }.getOrNull()
}
