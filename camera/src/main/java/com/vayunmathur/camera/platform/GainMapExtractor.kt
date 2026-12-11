package com.vayunmathur.camera.platform

import android.graphics.Bitmap
import android.os.Build
import com.vayunmathur.camera.domain.GainMapMath
import java.nio.ByteBuffer

/**
 * Extracts the gain map and ISO 21496-1 metadata the HAL embedded in a
 * JPEG_R still.
 *
 * Decoding a JPEG_R on API 34+ yields a [Bitmap] whose `gainmap` carries
 * both `gainmapContents` (commonly [Bitmap.Config.ALPHA_8] for single-channel
 * gain maps, or an RGB bitmap) and the linear ratio/gamma/epsilon/headroom
 * metadata. Reading `ALPHA_8` via `getPixels` yields zero RGB channels, so
 * single-channel gain maps are read straight from the alpha plane buffer.
 * Returns null where the platform exposes no gain map (older API, plain JPEG,
 * host tests) — callers then keep the JPEG_R bytes so HDR is never silently
 * dropped.
 */
internal fun extractGainMapFrame(bitmap: Bitmap): GainMapFrame? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
    return runCatching {
        if (!bitmap.hasGainmap()) return null
        val gainmap = bitmap.gainmap ?: return null
        val contents = gainmap.gainmapContents
        val gray = extractGainMapGrayBytes(contents) ?: return null
        val params = GainMapMath.fromLinearGainMap(
            ratioMin = gainmap.ratioMin,
            ratioMax = gainmap.ratioMax,
            gamma = gainmap.gamma,
            epsilonSdr = gainmap.epsilonSdr,
            epsilonHdr = gainmap.epsilonHdr,
            minDisplayRatioForHdrTransition = gainmap.minDisplayRatioForHdrTransition,
            displayRatioForFullHdr = gainmap.displayRatioForFullHdr,
        )
        GainMapFrame(gray, contents.width, contents.height, params)
    }.getOrNull()
}

/**
 * Extracts tightly-packed 1-byte-per-pixel grayscale gain samples from
 * [contents], handling both [Bitmap.Config.ALPHA_8] (single-channel Android
 * Ultra HDR gain maps) and RGB/ARGB bitmaps.
 */
internal fun extractGainMapGrayBytes(contents: Bitmap): ByteArray? {
    val width = contents.width
    val height = contents.height
    if (width <= 0 || height <= 0) return null
    val readable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        contents.config == Bitmap.Config.HARDWARE
    ) {
        contents.copy(Bitmap.Config.ARGB_8888, false) ?: return null
    } else {
        contents
    }
    try {
        if (readable.config == Bitmap.Config.ALPHA_8) {
            val rowBytes = readable.rowBytes
            if (rowBytes < width || readable.byteCount < rowBytes * height) return null
            val raw = ByteArray(readable.byteCount)
            readable.copyPixelsToBuffer(ByteBuffer.wrap(raw))
            if (rowBytes == width) return raw.copyOf(width * height)
            val gray = ByteArray(width * height)
            for (y in 0 until height) {
                System.arraycopy(raw, y * rowBytes, gray, y * width, width)
            }
            return gray
        }
        val pixels = IntArray(width * height)
        readable.getPixels(pixels, 0, width, 0, 0, width, height)
        val gray = ByteArray(pixels.size)
        for (i in pixels.indices) {
            val px = pixels[i]
            val r = px shr 16 and 0xFF
            val g = px shr 8 and 0xFF
            val b = px and 0xFF
            gray[i] = ((r * LUMA_R + g * LUMA_G + b * LUMA_B) / LUMA_DIV).toByte()
        }
        return gray
    } finally {
        if (readable !== contents) readable.recycle()
    }
}

private const val LUMA_R = 299
private const val LUMA_G = 587
private const val LUMA_B = 114
private const val LUMA_DIV = 1000
