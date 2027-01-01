package com.vayunmathur.maps.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.vayunmathur.library.map.MapBody
import com.vayunmathur.library.map.MoonTextures
import java.io.IOException
import java.io.InputStream
import java.util.zip.InflaterInputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One body's bundled raster set: file names under `assets/<dir>/` plus the
 * dimensions and DEM/ring parameters its JSON sidecar documents (sources and
 * licences are pinned in `maps/planet-data/DATASETS.md`).
 */
data class BodyAssetSpec(
    val body: MapBody,
    val dir: String,
    val colorFile: String,
    val colorWidth: Int,
    val colorHeight: Int,
    val demFile: String?,
    val demWidth: Int,
    val demHeight: Int,
    val demOffset: Float,
    val demUnitMetres: Float,
    val relief: Float,
    val ringFile: String?,
    val ringWidth: Int,
    val ringInner: Float,
    val ringOuter: Float,
    val ringOpacity: Float,
    val radiusKm: Double,
) {
    /** Pack metres into the DEM's uint16 code (clamped to the code range). */
    fun demPacked(metres: Float): Int =
        (metres / demUnitMetres + demOffset).roundToInt().coerceIn(0, 65_535)

    /** Decode a packed DEM code back to metres. */
    fun demMetres(packed: Int): Float = (packed - demOffset) * demUnitMetres
}

/**
 * Loads a body's raster set from the bundled assets into [MoonTextures].
 *
 * Every set was converted offline from published mosaics by
 * `planet-data/convert_planets.py` (the Moon pair by the earlier
 * `analysis/convert_moon.py`) and is baked into the APK: the app is
 * offline-first, so nothing is fetched at runtime. Colour mosaics ship as
 * JPEG (`jpegli q=88`, decoded via [BitmapFactory] to RGBA8) and rocky DEMs
 * ship as lossless zlib-compressed MED-predicted streams (`.rgz`, decoded to
 * RG8 packed uint16). Decoded buffers total 8–36 MB, so this runs on IO and
 * only on body select — Earth sessions never pay the read. Nothing is cached
 * here: the caller holds the result only while the body is shown, and a
 * re-select reads the assets again.
 *
 * Null for Earth (no raster set) and when assets are missing or unreadable:
 * the body frame then draws the clear colour rather than crashing (see the
 * native `record_moon`).
 */
object BodyAssetLoader {

    private val SPECS: Map<MapBody, BodyAssetSpec> = listOf(
        BodyAssetSpec(
            MapBody.Moon, "moon", "moon_color_4096.jpg", 4096, 2048,
            "moon_dem_2048.rgz", 2048, 1024, 20_000f, 0.5f, 0.02f,
            null, 0, 0f, 0f, 0f, 1737.4,
        ),
        BodyAssetSpec(
            MapBody.Mercury, "mercury", "mercury_color_4096.jpg", 4096, 2048,
            "mercury_dem_2048.rgz", 2048, 1024, 20_000f, 0.5f, 0.02f,
            null, 0, 0f, 0f, 0f, 2439.7,
        ),
        BodyAssetSpec(
            MapBody.Mars, "mars", "mars_color_4096.jpg", 4096, 2048,
            "mars_dem_2048.rgz", 2048, 1024, 20_000f, 0.5f, 0.01f,
            null, 0, 0f, 0f, 0f, 3389.5,
        ),
        BodyAssetSpec(
            MapBody.Venus, "venus", "venus_color_2048.jpg", 2048, 1024,
            null, 1, 1, 20_000f, 0f, 0f,
            null, 0, 0f, 0f, 0f, 6051.8,
        ),
        BodyAssetSpec(
            MapBody.Jupiter, "jupiter", "jupiter_color_2048.jpg", 2048, 1024,
            null, 1, 1, 20_000f, 0f, 0f,
            null, 0, 0f, 0f, 0f, 69_911.0,
        ),
        BodyAssetSpec(
            MapBody.Saturn, "saturn", "saturn_color_2048.jpg", 2048, 1024,
            null, 1, 1, 20_000f, 0f, 0f,
            "saturn_ring_1024.rgba", 1024, 1.24f, 2.27f, 1.0f, 58_232.0,
        ),
        BodyAssetSpec(
            MapBody.Uranus, "uranus", "uranus_color_2048.jpg", 2048, 1024,
            null, 1, 1, 20_000f, 0f, 0f,
            "uranus_ring_1024.rgba", 1024, 1.55f, 2.02f, 0.55f, 25_362.0,
        ),
        BodyAssetSpec(
            MapBody.Neptune, "neptune", "neptune_color_2048.jpg", 2048, 1024,
            null, 1, 1, 20_000f, 0f, 0f,
            "neptune_ring_1024.rgba", 1024, 1.68f, 2.32f, 0.45f, 24_622.0,
        ),
    ).associateBy { it.body }

    fun specFor(body: MapBody): BodyAssetSpec? = SPECS[body]

    suspend fun load(context: Context, body: MapBody): MoonTextures? {
        val spec = SPECS[body] ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val color = decodeColorRgba(
                    context,
                    "${spec.dir}/${spec.colorFile}",
                    spec.colorWidth,
                    spec.colorHeight,
                ) ?: return@withContext null
                val dem = if (spec.demFile != null) {
                    context.assets.open("${spec.dir}/${spec.demFile}").use {
                        decodeDemRgz(it, spec.demWidth, spec.demHeight)
                    } ?: return@withContext null
                } else {
                    ByteArray(2)
                }
                if (dem.size != spec.demWidth * spec.demHeight * 2) return@withContext null
                val ring = if (spec.ringFile != null) {
                    context.assets.open("${spec.dir}/${spec.ringFile}").use { it.readBytes() }
                } else {
                    null
                }
                if (ring != null && ring.size != spec.ringWidth * 4) return@withContext null
                MoonTextures(
                    colorRgba = color,
                    width = spec.colorWidth,
                    height = spec.colorHeight,
                    demRg = dem,
                    demWidth = spec.demWidth,
                    demHeight = spec.demHeight,
                    demOffset = spec.demOffset,
                    demUnitMetres = if (spec.demFile != null) spec.demUnitMetres else 0f,
                    relief = spec.relief,
                    ringRgba = ring,
                    ringWidth = spec.ringWidth,
                    ringInner = spec.ringInner,
                    ringOuter = spec.ringOuter,
                    ringOpacity = spec.ringOpacity,
                )
            } catch (_: IOException) {
                null
            }
        }
    }

    private fun decodeColorRgba(
        context: Context,
        assetPath: String,
        expectedWidth: Int,
        expectedHeight: Int,
    ): ByteArray? {
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
            inPremultiplied = false
        }
        val bitmap = context.assets.open(assetPath).use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return null
        try {
            if (bitmap.width != expectedWidth || bitmap.height != expectedHeight) return null
            val rgba = if (bitmap.config == Bitmap.Config.ARGB_8888) {
                bitmap
            } else {
                bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            }
            try {
                val pixels = IntArray(expectedWidth * expectedHeight)
                rgba.getPixels(pixels, 0, expectedWidth, 0, 0, expectedWidth, expectedHeight)
                val out = ByteArray(pixels.size * 4)
                var j = 0
                for (px in pixels) {
                    out[j++] = ((px ushr 16) and 0xFF).toByte()
                    out[j++] = ((px ushr 8) and 0xFF).toByte()
                    out[j++] = (px and 0xFF).toByte()
                    out[j++] = ((px ushr 24) and 0xFF).toByte()
                }
                return out
            } finally {
                if (rgba !== bitmap) rgba.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Decode a lossless `.rgz` DEM stream (zlib-compressed plane-split uint16
     * MED-predicted zigzag residuals) back into big-endian RG8 (`R=hi, G=lo`).
     */
    internal fun decodeDemRgz(input: InputStream, width: Int, height: Int): ByteArray? {
        val pixelCount = width * height
        val expectedBytes = pixelCount * 2
        val payload = ByteArray(expectedBytes)
        InflaterInputStream(input).use { zin ->
            var offset = 0
            while (offset < expectedBytes) {
                val read = zin.read(payload, offset, expectedBytes - offset)
                if (read <= 0) return null
                offset += read
            }
            if (zin.read() != -1) return null
        }
        val out = ByteArray(expectedBytes)
        val prevRow = IntArray(width)
        for (y in 0 until height) {
            val row = y * width
            var a = 0
            var c = 0
            for (x in 0 until width) {
                val b = prevRow[x]
                val minAb = if (a < b) a else b
                val maxAb = if (a < b) b else a
                val pred = when {
                    c >= maxAb -> minAb
                    c <= minAb -> maxAb
                    else -> a + b - c
                }
                val i = row + x
                val zz = ((payload[i].toInt() and 0xFF) shl 8) or (payload[pixelCount + i].toInt() and 0xFF)
                val residual = (zz ushr 1) xor -(zz and 1)
                val value = (pred + residual) and 0xFFFF
                out[i * 2] = (value ushr 8).toByte()
                out[i * 2 + 1] = (value and 0xFF).toByte()
                c = b
                a = value
                prevRow[x] = value
            }
        }
        return out
    }
}
