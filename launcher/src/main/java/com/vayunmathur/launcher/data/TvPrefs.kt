package com.vayunmathur.launcher.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/** The persisted TV home configuration: row order and focus memory. */
data class TvSettings(
    /** Saved top-row packages in order, or null when the row still follows the defaults. */
    val appOrder: List<String>? = null,
    /** Package that last held focus on the Apps row, restored on the next HOME landing. */
    val lastFocusedPackage: String? = null,
)

private val Context.tvDataStore by preferencesDataStore(
    name = "tvlauncher_config",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** DataStore-backed persistence for [TvSettings] (the BackupConfig pattern, not Room). */
class TvPrefs(private val context: Context) {
    // Legacy keys in an existing store are ignored: DataStore tolerates
    // unknown keys, so removing their parsing stays backward-compatible.
    val settings: Flow<TvSettings> = context.tvDataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }
        .map { p ->
            TvSettings(
                appOrder = p[KEY_APPS]
                    ?.split(',')
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() },
                lastFocusedPackage = p[KEY_LAST_FOCUSED]?.takeIf { it.isNotBlank() },
            )
        }

    /** Saves the top row as the app list, so it no longer follows the defaults. */
    suspend fun saveOrder(order: List<String>) {
        context.tvDataStore.edit { it[KEY_APPS] = order.joinToString(",") }
    }

    suspend fun saveLastFocused(packageName: String) {
        context.tvDataStore.edit { it[KEY_LAST_FOCUSED] = packageName }
    }

    /** Shared constants and helpers for TvPrefs. */
    companion object {
        private val KEY_APPS = stringPreferencesKey("apps")
        private val KEY_LAST_FOCUSED = stringPreferencesKey("last_focused_package")
    }
}
