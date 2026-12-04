package com.vayunmathur.maps.platform

import android.content.Context
import com.vayunmathur.library.map.MapBody
import com.vayunmathur.library.map.MoonTextures
import java.io.IOException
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
 * offline-first, so nothing is fetched at runtime. Sets total 8–36MB, so
 * this runs on IO and only on body select — Earth sessions never pay the
 * read. Nothing is cached here: the caller holds the result only while the
 * body is shown, and a re-select reads the assets again.
 *
 * Null for Earth (no raster set) and when assets are missing or unreadable:
 * the body frame then draws the clear colour rather than crashing (see the
 * native `record_moon`).
 */
object BodyAssetLoader {

    private val SPECS: Map<MapBody, BodyAssetSpec> = listOf(
        BodyAssetSpec(
            MapBody.Moon, "moon", "moon_color_4096.rgba", 4096, 2048,
            "moon_dem_2048.rg", 2048, 1024, 20_000f, 0.5f, 0.02f,
            null, 0, 0f, 0f, 0f, 1737.4,
        ),
        BodyAssetSpec(
            MapBody.Mercury, "mercury", "mercury_color_4096.rgba", 4096, 2048,
            "mercury_dem_2048.rg", 2048, 1024, 20_000f, 0.5f, 0.02f,
            null, 0, 0f, 0f, 0f, 2439.7,
        ),
        BodyAssetSpec(
            MapBody.Mars, "mars", "mars_color_4096.rgba", 4096, 2048,
            "mars_dem_2048.rg", 2048, 1024, 20_000f, 0.5f, 0.01f,
            null, 0, 0f, 0f, 0f, 3389.5,
        ),
        BodyAssetSpec(
            MapBody.Venus, "venus", "venus_color_2048.rgba", 2048, 1024,
            null, 1, 1, 20_000f, 0f, 0f,
            null, 0, 0f, 0f, 0f, 6051.8,
        ),
        BodyAssetSpec(
            MapBody.Jupiter, "jupiter", "jupiter_color_2048.rgba", 2048, 1024,
            null, 1, 1, 20_000f, 0f, 0f,
            null, 0, 0f, 0f, 0f, 69_911.0,
        ),
        BodyAssetSpec(
            MapBody.Saturn, "saturn", "saturn_color_2048.rgba", 2048, 1024,
            null, 1, 1, 20_000f, 0f, 0f,
            "saturn_ring_1024.rgba", 1024, 1.24f, 2.27f, 1.0f, 58_232.0,
        ),
        BodyAssetSpec(
            MapBody.Uranus, "uranus", "uranus_color_2048.rgba", 2048, 1024,
            null, 1, 1, 20_000f, 0f, 0f,
            "uranus_ring_1024.rgba", 1024, 1.55f, 2.02f, 0.55f, 25_362.0,
        ),
        BodyAssetSpec(
            MapBody.Neptune, "neptune", "neptune_color_2048.rgba", 2048, 1024,
            null, 1, 1, 20_000f, 0f, 0f,
            "neptune_ring_1024.rgba", 1024, 1.68f, 2.32f, 0.45f, 24_622.0,
        ),
    ).associateBy { it.body }

    fun specFor(body: MapBody): BodyAssetSpec? = SPECS[body]

    suspend fun load(context: Context, body: MapBody): MoonTextures? {
        val spec = SPECS[body] ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val color = context.assets.open("${spec.dir}/${spec.colorFile}").use { it.readBytes() }
                if (color.size != spec.colorWidth * spec.colorHeight * 4) return@withContext null
                val dem = if (spec.demFile != null) {
                    context.assets.open("${spec.dir}/${spec.demFile}").use { it.readBytes() }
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
}
