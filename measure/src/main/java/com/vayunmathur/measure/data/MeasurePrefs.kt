package com.vayunmathur.measure.data

import android.content.Context
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.measure.data.model.UnitSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.vayunmathur.library.log.Log as MaLog

/** Snapshot of every persisted Measure preference, sanitized against corrupt or out-of-range values. */
data class MeasurePreferences(
    val system: UnitSystem = DEFAULT_UNIT_SYSTEM,
    val fractional: Boolean = DEFAULT_FRACTIONAL_INCHES,
    val trueNorth: Boolean = DEFAULT_TRUE_NORTH,
    val diagnostics: Boolean = DEFAULT_SHOW_DIAGNOSTICS,
    val haptics: Boolean = DEFAULT_HAPTICS,
    val keepOn: Boolean = DEFAULT_KEEP_SCREEN_ON,
    val levelPitch: Double? = null,
    val levelRoll: Double? = null,
    val levelEdge: Double? = null,
) {
    /** Default values for [MeasurePreferences]. */
    companion object {
        val DEFAULT_UNIT_SYSTEM: UnitSystem = UnitSystem.Metric
        const val DEFAULT_IMPERIAL: Boolean = false
        const val DEFAULT_FRACTIONAL_INCHES: Boolean = true
        const val DEFAULT_TRUE_NORTH: Boolean = true
        const val DEFAULT_SHOW_DIAGNOSTICS: Boolean = false
        const val DEFAULT_HAPTICS: Boolean = true
        const val DEFAULT_KEEP_SCREEN_ON: Boolean = true
    }
}

/**
 * Sole owner of persisted Measure preferences over [DataStoreUtils].
 *
 * Recovers from corrupt, non-finite, or out-of-range stored values using documented defaults
 * (see [MeasurePreferences]), and supports both immediate snapshot reads and cold-start
 * awaiting hydration. All writes run on [Dispatchers.IO] so DataStore edits never hold locks
 * on the main dispatcher.
 */
class MeasurePrefs(
    internal val ds: DataStoreUtils,
    private val scope: CoroutineScope,
) {
    constructor(context: Context, scope: CoroutineScope) : this(
        DataStoreUtils.getInstance(context),
        scope,
    )

    /** Reads the current in-memory mirror snapshot immediately without blocking. */
    fun loadSnapshot(): MeasurePreferences =
        sanitizeSnapshot(
            imperial = ds.getBoolean(KEY_IMPERIAL, MeasurePreferences.DEFAULT_IMPERIAL),
            fractional = ds.getBoolean(KEY_FRACTIONAL, MeasurePreferences.DEFAULT_FRACTIONAL_INCHES),
            trueNorth = ds.getBoolean(KEY_TRUE_NORTH, MeasurePreferences.DEFAULT_TRUE_NORTH),
            diagnostics = ds.getBoolean(KEY_DIAGNOSTICS, MeasurePreferences.DEFAULT_SHOW_DIAGNOSTICS),
            haptics = ds.getBoolean(KEY_HAPTICS, MeasurePreferences.DEFAULT_HAPTICS),
            keepOn = ds.getBoolean(KEY_KEEP_SCREEN_ON, MeasurePreferences.DEFAULT_KEEP_SCREEN_ON),
            levelPitchRaw = ds.getDouble(KEY_LEVEL_PITCH),
            levelRollRaw = ds.getDouble(KEY_LEVEL_ROLL),
            levelEdgeRaw = ds.getDouble(KEY_LEVEL_EDGE),
        )

    /**
     * Suspends until DataStore has hydrated from disk, then returns a sanitized snapshot.
     * Falls back to documented defaults if reading fails due to I/O or store corruption.
     */
    suspend fun loadAwait(): MeasurePreferences =
        try {
            val imperial = ds.getBooleanAwait(KEY_IMPERIAL, MeasurePreferences.DEFAULT_IMPERIAL)
            val fractional = ds.getBooleanAwait(KEY_FRACTIONAL, MeasurePreferences.DEFAULT_FRACTIONAL_INCHES)
            val trueNorth = ds.getBooleanAwait(KEY_TRUE_NORTH, MeasurePreferences.DEFAULT_TRUE_NORTH)
            val diagnostics = ds.getBooleanAwait(KEY_DIAGNOSTICS, MeasurePreferences.DEFAULT_SHOW_DIAGNOSTICS)
            val haptics = ds.getBooleanAwait(KEY_HAPTICS, MeasurePreferences.DEFAULT_HAPTICS)
            val keepOn = ds.getBooleanAwait(KEY_KEEP_SCREEN_ON, MeasurePreferences.DEFAULT_KEEP_SCREEN_ON)
            val (pitchRaw, rollRaw, edgeRaw) =
                coroutineScope {
                    val pitch = async { readDoubleAwait(ds, KEY_LEVEL_PITCH) }
                    val roll = async { readDoubleAwait(ds, KEY_LEVEL_ROLL) }
                    val edge = async { readDoubleAwait(ds, KEY_LEVEL_EDGE) }
                    Triple(pitch.await(), roll.await(), edge.await())
                }
            sanitizeSnapshot(
                imperial = imperial,
                fractional = fractional,
                trueNorth = trueNorth,
                diagnostics = diagnostics,
                haptics = haptics,
                keepOn = keepOn,
                levelPitchRaw = pitchRaw,
                levelRollRaw = rollRaw,
                levelEdgeRaw = edgeRaw,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            MaLog.error(TAG, "Failed to hydrate preferences; falling back to defaults", expected)
            MeasurePreferences()
        }

    fun saveBoolean(
        key: String,
        value: Boolean,
    ) {
        scope.launch(Dispatchers.IO) {
            try {
                ds.setBoolean(key, value)
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                MaLog.error(TAG, "Failed to persist boolean preference '$key'", expected)
            }
        }
    }

    fun saveLevelCalibration(
        pitch: Double,
        roll: Double,
        edge: Double,
    ) {
        val safePitch = sanitizeCalibrationAngle(pitch) ?: return
        val safeRoll = sanitizeCalibrationAngle(roll) ?: return
        val safeEdge = sanitizeCalibrationAngle(edge) ?: 0.0
        scope.launch(Dispatchers.IO) {
            try {
                ds.setDouble(KEY_LEVEL_PITCH, safePitch)
                ds.setDouble(KEY_LEVEL_ROLL, safeRoll)
                ds.setDouble(KEY_LEVEL_EDGE, safeEdge)
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                MaLog.error(TAG, "Failed to persist level calibration offsets", expected)
            }
        }
    }

    fun clearLevelCalibration() {
        scope.launch(Dispatchers.IO) {
            try {
                // Remove the keys rather than writing NaN sentinels: a stored NaN reads back as a
                // non-null Double and would mark the level as calibrated with NaN offsets.
                ds.removeKeys(listOf(KEY_LEVEL_PITCH, KEY_LEVEL_ROLL, KEY_LEVEL_EDGE))
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                MaLog.error(TAG, "Failed to clear level calibration offsets", expected)
            }
        }
    }

    /** Preference keys and corruption-recovery sanitizers for [MeasurePrefs]. */
    companion object {
        private const val TAG = "MeasurePrefs"
        private const val DOUBLE_AWAIT_TIMEOUT_MS = 50L
        private const val MIN_CALIBRATION_DEG = -180.0
        private const val MAX_CALIBRATION_DEG = 180.0

        const val KEY_IMPERIAL = "measure_imperial"
        const val KEY_FRACTIONAL = "measure_fractional_inches"
        const val KEY_TRUE_NORTH = "measure_true_north"
        const val KEY_DIAGNOSTICS = "measure_show_diagnostics"
        const val KEY_HAPTICS = "measure_haptics"
        const val KEY_KEEP_SCREEN_ON = "measure_keep_screen_on"
        const val KEY_LEVEL_PITCH = "measure_level_pitch_offset"
        const val KEY_LEVEL_ROLL = "measure_level_roll_offset"
        const val KEY_LEVEL_EDGE = "measure_level_edge_offset"

        internal fun sanitizeCalibrationAngle(raw: Double?): Double? {
            if (raw == null) return null
            return raw.takeIf { it.isFinite() && it in MIN_CALIBRATION_DEG..MAX_CALIBRATION_DEG }
        }

        @Suppress("LongParameterList")
        internal fun sanitizeSnapshot(
            imperial: Boolean,
            fractional: Boolean,
            trueNorth: Boolean,
            diagnostics: Boolean,
            haptics: Boolean,
            keepOn: Boolean,
            levelPitchRaw: Double?,
            levelRollRaw: Double?,
            levelEdgeRaw: Double?,
        ): MeasurePreferences {
            val pitch = sanitizeCalibrationAngle(levelPitchRaw)
            val roll = sanitizeCalibrationAngle(levelRollRaw)
            val edge = sanitizeCalibrationAngle(levelEdgeRaw)
            val calibrated = pitch != null && roll != null
            return MeasurePreferences(
                system = if (imperial) UnitSystem.Imperial else UnitSystem.Metric,
                fractional = fractional,
                trueNorth = trueNorth,
                diagnostics = diagnostics,
                haptics = haptics,
                keepOn = keepOn,
                levelPitch = if (calibrated) pitch else null,
                levelRoll = if (calibrated) roll else null,
                levelEdge = if (calibrated) edge else null,
            )
        }

        private suspend fun readDoubleAwait(
            ds: DataStoreUtils,
            key: String,
        ): Double? =
            ds.getDouble(key)
                ?: withTimeoutOrNull(DOUBLE_AWAIT_TIMEOUT_MS) { ds.doubleFlow(key).first() }
    }
}
