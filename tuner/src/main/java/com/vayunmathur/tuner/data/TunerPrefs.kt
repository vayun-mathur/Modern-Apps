package com.vayunmathur.tuner.data

import android.content.Context
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vayunmathur.library.log.Log as MaLog

/**
 * Sole owner of persisted Tuner preferences over [DataStoreUtils].
 *
 * Recovers from corrupt, blank, or unknown instrument IDs using the supplied default
 * (falling back to [DEFAULT_INSTRUMENT_ID]), supports both immediate snapshot reads and
 * cold-start awaiting hydration, and runs all disk I/O on [Dispatchers.IO].
 */
class TunerPrefs(
    internal val ds: DataStoreUtils,
    private val scope: CoroutineScope,
) {
    constructor(context: Context, scope: CoroutineScope) : this(
        DataStoreUtils.getInstance(context),
        scope,
    )

    /** Reads the current in-memory mirror snapshot immediately without blocking. */
    fun loadInstrumentIdSnapshot(
        validIds: Set<String>,
        defaultId: String = DEFAULT_INSTRUMENT_ID,
    ): String = sanitizeInstrumentId(ds.getString(KEY_INSTRUMENT), validIds, defaultId)

    /**
     * Suspends until DataStore has hydrated from disk, then returns a sanitized instrument ID.
     * Falls back to [defaultId] if reading fails due to I/O or store corruption.
     */
    suspend fun loadInstrumentIdAwait(
        validIds: Set<String>,
        defaultId: String = DEFAULT_INSTRUMENT_ID,
    ): String =
        try {
            val raw = withContext(Dispatchers.IO) { ds.getStringAwait(KEY_INSTRUMENT) }
            sanitizeInstrumentId(raw, validIds, defaultId)
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            MaLog.error(TAG, "Failed to hydrate instrument preference; using default", expected)
            defaultId
        }

    /**
     * Persists the selected instrument ID off the main thread.
     *
     * Runs under [NonCancellable] so closing or recreating the Activity right after a selection
     * (which cancels the ViewModel's scope) cannot abort the in-flight DataStore write.
     */
    fun saveInstrumentId(id: String) {
        val cleaned = id.trim()
        if (cleaned.isEmpty()) return
        scope.launch(Dispatchers.IO + NonCancellable) {
            try {
                ds.setString(KEY_INSTRUMENT, cleaned)
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                MaLog.error(TAG, "Failed to persist instrument preference '$cleaned'", expected)
            }
        }
    }

    /** Preference keys and corruption-recovery sanitizers for [TunerPrefs]. */
    companion object {
        private const val TAG = "TunerPrefs"
        const val KEY_INSTRUMENT: String = "tuner_instrument"
        const val DEFAULT_INSTRUMENT_ID: String = "guitar-standard"

        internal fun sanitizeInstrumentId(
            raw: String?,
            validIds: Set<String>,
            defaultId: String = DEFAULT_INSTRUMENT_ID,
        ): String {
            val trimmed = raw?.trim().orEmpty()
            return if (trimmed.isNotEmpty() && trimmed in validIds) trimmed else defaultId
        }
    }
}
