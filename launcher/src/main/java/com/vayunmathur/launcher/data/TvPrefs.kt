package com.vayunmathur.launcher.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** The persisted TV home configuration: row order, focus memory and TV-only display choices. */
data class TvSettings(
    /** Saved top-row packages in order, or null when the row still follows the defaults. */
    val appOrder: List<String>? = null,
    /** Package that last held focus on the Apps row, restored on the next HOME landing. */
    val lastFocusedPackage: String? = null,
    /** True when app captions show under every banner, not only under the focused one. */
    val showLabels: Boolean = true,
    /** True once the edit/reorder hint has been acted on, so the first-run hint retires. */
    val editHintSeen: Boolean = false,
)

private val Context.tvDataStore by preferencesDataStore(name = "tvlauncher_config")

/** DataStore-backed persistence for [TvSettings] (the BackupConfig pattern, not Room). */
class TvPrefs(private val context: Context) {
    // A legacy "quick" key in an existing store is ignored: DataStore tolerates
    // unknown keys, so removing its parsing stays backward-compatible.
    val settings: Flow<TvSettings> = context.tvDataStore.data.map { p ->
        TvSettings(
            appOrder = p[KEY_APPS]
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() },
            lastFocusedPackage = p[KEY_LAST_FOCUSED]?.takeIf { it.isNotBlank() },
            showLabels = p[KEY_SHOW_LABELS] ?: true,
            editHintSeen = p[KEY_EDIT_HINT_SEEN] ?: false,
        )
    }

    /** Saves the top row as the app list, so it no longer follows the defaults. */
    suspend fun saveOrder(order: List<String>) {
        context.tvDataStore.edit { it[KEY_APPS] = order.joinToString(",") }
    }

    suspend fun saveLastFocused(packageName: String) {
        context.tvDataStore.edit { it[KEY_LAST_FOCUSED] = packageName }
    }

    suspend fun saveShowLabels(show: Boolean) {
        context.tvDataStore.edit { it[KEY_SHOW_LABELS] = show }
    }

    suspend fun saveEditHintSeen() {
        context.tvDataStore.edit { it[KEY_EDIT_HINT_SEEN] = true }
    }

    /** Shared constants and helpers for TvPrefs. */
    companion object {
        private val KEY_APPS = stringPreferencesKey("apps")
        private val KEY_LAST_FOCUSED = stringPreferencesKey("last_focused_package")
        private val KEY_SHOW_LABELS = booleanPreferencesKey("show_labels")
        private val KEY_EDIT_HINT_SEEN = booleanPreferencesKey("edit_hint_seen")
    }
}
