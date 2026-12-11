package com.vayunmathur.games.pipes.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.Flow
import java.io.IOException

/**
 * Single owner of Pipes' DataStore user preferences (`datastore_default.preferences_pb`).
 *
 * Corruption recovery is handled by [DataStoreUtils]'s `ReplaceFileCorruptionHandler`, which
 * replaces unreadable files with empty preferences so every key falls back to its documented
 * default ([DEFAULT_COLORBLIND] = `false`).
 */
class PipesPrefs(
    context: Context,
) {
    private val ds = DataStoreUtils.getInstance(context)

    /** Whether flows display identifying letters (A-Z) alongside colours. Defaults to `false`. */
    val colorblindFlow: Flow<Boolean> = ds.booleanFlow(KEY_COLORBLIND, DEFAULT_COLORBLIND)

    /** Non-blocking snapshot of the colorblind setting; returns [DEFAULT_COLORBLIND] before hydration. */
    fun getColorblind(): Boolean = ds.getBoolean(KEY_COLORBLIND, DEFAULT_COLORBLIND)

    /** Persists the colorblind toggle; logs and absorbs storage errors without crashing the UI. */
    suspend fun setColorblind(enabled: Boolean) {
        try {
            ds.setBoolean(KEY_COLORBLIND, enabled)
        } catch (e: IOException) {
            Log.error(TAG, "Failed to persist colorblind preference", e)
        }
    }

    /** Preference keys and documented defaults for [PipesPrefs]. */
    companion object {
        private const val TAG = "PipesPrefs"
        const val KEY_COLORBLIND = "pipes_colorblind"
        const val DEFAULT_COLORBLIND = false
    }
}
