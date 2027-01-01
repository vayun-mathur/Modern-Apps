package com.vayunmathur.astronomy.platform

import android.content.Context
import com.vayunmathur.astronomy.domain.projection.ViewState
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.vayunmathur.library.log.Log as MaLog

/** Snapshot of every persisted astronomy preference, sanitized against corrupt or out-of-range values. */
internal data class AstronomyPrefsSnapshot(
    val constellationMode: ConstellationMode,
    val showGrid: Boolean,
    val showDeepSky: Boolean,
    val showPlanets: Boolean,
    val showSatellites: Boolean = AstronomyPrefs.DEFAULT_SHOW_SATELLITES,
    val magLimit: Float,
    val nightMode: Boolean,
    val showBelowHorizon: Boolean,
    val fovDeg: Float,
    val latDeg: Double?,
    val lonDeg: Double?,
)

/**
 * Sole owner of persisted astronomy preferences over [DataStoreUtils].
 * Recovers from corrupt, non-finite, or out-of-range values with documented defaults,
 * and supports both immediate snapshot reads and cold-start awaiting hydration.
 */
internal class AstronomyPrefs(
    private val ds: DataStoreUtils,
    private val scope: CoroutineScope,
) {
    /** Reads the current in-memory mirror snapshot immediately without blocking. */
    fun load(): AstronomyPrefsSnapshot =
        sanitizeSnapshot(
            constModeRaw = ds.getString(KEY_CONST_MODE),
            showGrid = ds.getBoolean(KEY_SHOW_GRID, DEFAULT_SHOW_GRID),
            showDeepSky = ds.getBoolean(KEY_SHOW_DEEP, DEFAULT_SHOW_DEEP),
            showPlanets = ds.getBoolean(KEY_SHOW_PLANETS, DEFAULT_SHOW_PLANETS),
            showSatellites = ds.getBoolean(KEY_SHOW_SATELLITES, DEFAULT_SHOW_SATELLITES),
            magLimitRaw = ds.getDouble(KEY_MAG_LIMIT),
            nightMode = ds.getBoolean(KEY_NIGHT_MODE, DEFAULT_NIGHT_MODE),
            showBelowHorizon = ds.getBoolean(KEY_SHOW_BELOW, DEFAULT_SHOW_BELOW),
            fovRaw = ds.getDouble(KEY_FOV),
            latRaw = ds.getDouble(KEY_LAT),
            lonRaw = ds.getDouble(KEY_LON),
        )

    /** Suspends until DataStore has hydrated from disk, then returns a sanitized snapshot. */
    suspend fun loadAwait(): AstronomyPrefsSnapshot {
        val constModeRaw = ds.getStringAwait(KEY_CONST_MODE)
        val showGrid = ds.getBooleanAwait(KEY_SHOW_GRID, DEFAULT_SHOW_GRID)
        val showDeepSky = ds.getBooleanAwait(KEY_SHOW_DEEP, DEFAULT_SHOW_DEEP)
        val showPlanets = ds.getBooleanAwait(KEY_SHOW_PLANETS, DEFAULT_SHOW_PLANETS)
        val showSatellites = ds.getBooleanAwait(KEY_SHOW_SATELLITES, DEFAULT_SHOW_SATELLITES)
        val nightMode = ds.getBooleanAwait(KEY_NIGHT_MODE, DEFAULT_NIGHT_MODE)
        val showBelowHorizon = ds.getBooleanAwait(KEY_SHOW_BELOW, DEFAULT_SHOW_BELOW)
        val (magLimitRaw, fovRaw, latRaw, lonRaw) =
            coroutineScope {
                val mag = async { readDoubleAwait(ds, KEY_MAG_LIMIT) }
                val fov = async { readDoubleAwait(ds, KEY_FOV) }
                val lat = async { readDoubleAwait(ds, KEY_LAT) }
                val lon = async { readDoubleAwait(ds, KEY_LON) }
                DoubleQuad(mag.await(), fov.await(), lat.await(), lon.await())
            }
        return sanitizeSnapshot(
            constModeRaw = constModeRaw,
            showGrid = showGrid,
            showDeepSky = showDeepSky,
            showPlanets = showPlanets,
            showSatellites = showSatellites,
            magLimitRaw = magLimitRaw,
            nightMode = nightMode,
            showBelowHorizon = showBelowHorizon,
            fovRaw = fovRaw,
            latRaw = latRaw,
            lonRaw = lonRaw,
        )
    }

    fun saveBool(
        key: String,
        v: Boolean,
    ) {
        scope.launch {
            try {
                ds.setBoolean(key, v)
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                MaLog.error(TAG, "Failed to persist boolean preference '$key'", expected)
            }
        }
    }

    fun saveDouble(
        key: String,
        v: Double,
    ) {
        if (!v.isFinite()) return
        scope.launch {
            try {
                ds.setDouble(key, v)
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                MaLog.error(TAG, "Failed to persist double preference '$key'", expected)
            }
        }
    }

    fun saveString(
        key: String,
        v: String,
    ) {
        scope.launch {
            try {
                ds.setString(key, v)
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                MaLog.error(TAG, "Failed to persist string preference '$key'", expected)
            }
        }
    }

    private data class DoubleQuad(
        val mag: Double?,
        val fov: Double?,
        val lat: Double?,
        val lon: Double?,
    )

    companion object {
        private const val TAG = "AstronomyPrefs"
        const val KEY_CONST_MODE = "astro_const_mode"
        const val KEY_SHOW_GRID = "astro_show_grid"
        const val KEY_SHOW_DEEP = "astro_show_deep"
        const val KEY_SHOW_PLANETS = "astro_show_planets"
        const val KEY_SHOW_SATELLITES = "astro_show_satellites"
        const val KEY_MAG_LIMIT = "astro_mag_limit"
        const val KEY_NIGHT_MODE = "astro_night_mode"
        const val KEY_SHOW_BELOW = "astro_show_below"
        const val KEY_FOV = "astro_fov"
        const val KEY_LAT = "astro_lat"
        const val KEY_LON = "astro_lon"
        const val KEY_DEVICE_POINTING = "astro_device_pointing"

        const val DEFAULT_SHOW_GRID = true
        const val DEFAULT_SHOW_DEEP = true
        const val DEFAULT_SHOW_PLANETS = true
        const val DEFAULT_SHOW_SATELLITES = true
        const val DEFAULT_NIGHT_MODE = false
        const val DEFAULT_SHOW_BELOW = true
        const val MIN_MAG_LIMIT = 1.0f
        const val MAX_MAG_LIMIT = 7.0f
        const val DEFAULT_MAG_LIMIT = 6.0f
        const val MIN_LAT_DEG = -90.0
        const val MAX_LAT_DEG = 90.0
        const val MIN_LON_DEG = -180.0
        const val MAX_LON_DEG = 180.0

        private const val DOUBLE_AWAIT_TIMEOUT_MS = 50L

        /**
         * Reads the saved observer coordinates for headless entry points (e.g. [TonightIntent]),
         * awaiting DataStore hydration on cold start and validating range/finiteness.
         */
        suspend fun readSavedLocation(context: Context): Pair<Double?, Double?> {
            val ds = DataStoreUtils.getInstance(context)
            // Force DataStore disk read to complete before inspecting the mirror/double flows.
            ds.getBooleanAwait(KEY_SHOW_GRID, DEFAULT_SHOW_GRID)
            val (lat, lon) =
                coroutineScope {
                    val latDef = async { readDoubleAwait(ds, KEY_LAT) }
                    val lonDef = async { readDoubleAwait(ds, KEY_LON) }
                    latDef.await() to lonDef.await()
                }
            return sanitizeLocation(lat, lon)
        }

        internal fun sanitizeSnapshot(
            constModeRaw: String?,
            showGrid: Boolean,
            showDeepSky: Boolean,
            showPlanets: Boolean,
            magLimitRaw: Double?,
            nightMode: Boolean,
            showBelowHorizon: Boolean,
            fovRaw: Double?,
            latRaw: Double?,
            lonRaw: Double?,
            showSatellites: Boolean = DEFAULT_SHOW_SATELLITES,
        ): AstronomyPrefsSnapshot {
            val constellationMode =
                runCatching {
                    ConstellationMode.valueOf(constModeRaw ?: ConstellationMode.LINES.name)
                }.onFailure {
                    MaLog.debug(TAG, "Recovering invalid constellation mode '$constModeRaw' to default", it)
                }.getOrDefault(ConstellationMode.LINES)

            val magLimit =
                magLimitRaw
                    ?.toFloat()
                    ?.takeIf { it.isFinite() }
                    ?.coerceIn(MIN_MAG_LIMIT, MAX_MAG_LIMIT)
                    ?: DEFAULT_MAG_LIMIT

            val fovDeg =
                fovRaw
                    ?.toFloat()
                    ?.takeIf { it.isFinite() }
                    ?.let { ViewState.clampFov(it) }
                    ?: ViewState.DEFAULT_FOV_DEG

            val (latDeg, lonDeg) = sanitizeLocation(latRaw, lonRaw)
            return AstronomyPrefsSnapshot(
                constellationMode = constellationMode,
                showGrid = showGrid,
                showDeepSky = showDeepSky,
                showPlanets = showPlanets,
                showSatellites = showSatellites,
                magLimit = magLimit,
                nightMode = nightMode,
                showBelowHorizon = showBelowHorizon,
                fovDeg = fovDeg,
                latDeg = latDeg,
                lonDeg = lonDeg,
            )
        }

        internal fun sanitizeLocation(
            latRaw: Double?,
            lonRaw: Double?,
        ): Pair<Double?, Double?> {
            if (latRaw == null || lonRaw == null) return null to null
            val valid =
                latRaw.isFinite() &&
                    lonRaw.isFinite() &&
                    latRaw in MIN_LAT_DEG..MAX_LAT_DEG &&
                    lonRaw in MIN_LON_DEG..MAX_LON_DEG
            return if (valid) latRaw to lonRaw else null to null
        }

        private suspend fun readDoubleAwait(
            ds: DataStoreUtils,
            key: String,
        ): Double? =
            ds.getDouble(key)
                ?: withTimeoutOrNull(DOUBLE_AWAIT_TIMEOUT_MS) { ds.doubleFlow(key).first() }
    }
}
