package com.vayunmathur.networklocation.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * Sole preferences owner for `:networklocation`.
 *
 * Wraps the shared [DataStoreUtils] store (which installs a
 * `ReplaceFileCorruptionHandler` returning empty preferences on corruption)
 * used by `:library:downloadservice`'s `ModelDownloadWorker` to publish
 * per-file download progress and speed. All values are sanitized to finite,
 * bounded defaults so corrupt or out-of-range entries never break the UI.
 */
class NetworkLocationPrefs internal constructor(
    private val dataStore: DataStoreUtils,
) {
    /** Observed download progress for [fileName], clamped to `0.0..1.0`. */
    fun progressFlow(fileName: String): Flow<Double> =
        dataStore
            .doubleFlow("$KEY_PROGRESS_PREFIX$fileName")
            .map(::sanitizeProgress)
            .catch { error ->
                if (error is IOException) {
                    Log.error(TAG, "Failed to read download progress for $fileName", error)
                    emit(DEFAULT_METRIC)
                } else {
                    throw error
                }
            }

    /** Observed download throughput in Mbps for [fileName], non-negative. */
    fun speedMbpsFlow(fileName: String): Flow<Double> =
        dataStore
            .doubleFlow("$KEY_SPEED_PREFIX$fileName")
            .map(::sanitizeSpeed)
            .catch { error ->
                if (error is IOException) {
                    Log.error(TAG, "Failed to read download speed for $fileName", error)
                    emit(DEFAULT_METRIC)
                } else {
                    throw error
                }
            }

    /** Factory and metric sanitization helpers for [NetworkLocationPrefs]. */
    companion object {
        private const val TAG = "NetworkLocationPrefs"
        private const val KEY_PROGRESS_PREFIX = "progress_"
        private const val KEY_SPEED_PREFIX = "speed_"

        /** Documented fallback metric when absent or recovered from corruption. */
        const val DEFAULT_METRIC = 0.0

        private const val MAX_PROGRESS = 1.0

        /** Returns the app's preferences owner backed by [DataStoreUtils]. */
        fun getInstance(context: Context): NetworkLocationPrefs =
            NetworkLocationPrefs(DataStoreUtils.getInstance(context))

        /** Clamps a persisted progress fraction to `[0.0, 1.0]`, replacing non-finite values with `0.0`. */
        fun sanitizeProgress(raw: Double): Double =
            if (raw.isFinite()) raw.coerceIn(DEFAULT_METRIC, MAX_PROGRESS) else DEFAULT_METRIC

        /** Clamps a persisted throughput in Mbps to `>= 0.0`, replacing non-finite values with `0.0`. */
        fun sanitizeSpeed(raw: Double): Double =
            if (raw.isFinite()) raw.coerceAtLeast(DEFAULT_METRIC) else DEFAULT_METRIC
    }
}
