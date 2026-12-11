package com.vayunmathur.office.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vayunmathur.library.log.Log

/**
 * Single owner of Office's SharedPreferences (`office_settings` and `office_recent`).
 *
 * Every read recovers from type/corruption failures with documented defaults so
 * malformed preference XML can never crash app startup.
 */
object OfficePrefs {
    private const val TAG = "OfficePrefs"
    private const val SETTINGS_PREFS = "office_settings"
    private const val RECENT_PREFS = "office_recent"

    private const val KEY_AUTO_SAVE = "auto_save"
    private const val KEY_AUTO_SAVE_INTERVAL = "auto_save_interval"
    private const val KEY_DEFAULT_FONT_SIZE = "default_font_size"
    private const val KEY_DOCUMENT_THEME_MODE = "document_theme_mode"
    private const val KEY_LEGACY_DARK_MODE = "document_dark_mode"
    private const val KEY_RECENT_COUNT = "count"

    internal const val DEFAULT_AUTO_SAVE = true
    internal const val DEFAULT_AUTO_SAVE_SECONDS = 60
    internal const val DEFAULT_FONT_SIZE = 16f
    internal const val MIN_FONT_SIZE = 8f
    internal const val MAX_FONT_SIZE = 48f
    internal const val MAX_RECENT = 20

    private fun settings(context: Context): SharedPreferences? =
        runCatching { context.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE) }
            .onFailure { Log.dev(TAG, "failed opening $SETTINGS_PREFS", it) }
            .getOrNull()

    private fun recent(context: Context): SharedPreferences? =
        runCatching { context.getSharedPreferences(RECENT_PREFS, Context.MODE_PRIVATE) }
            .onFailure { Log.dev(TAG, "failed opening $RECENT_PREFS", it) }
            .getOrNull()

    private fun SharedPreferences.safeBoolean(
        key: String,
        default: Boolean,
    ): Boolean =
        try {
            getBoolean(key, default)
        } catch (expected: Exception) {
            Log.dev(TAG, "corrupt boolean pref $key; using default $default", expected)
            default
        }

    private fun SharedPreferences.safeInt(
        key: String,
        default: Int,
    ): Int =
        try {
            getInt(key, default)
        } catch (expected: Exception) {
            Log.dev(TAG, "corrupt int pref $key; using default $default", expected)
            default
        }

    private fun SharedPreferences.safeFloat(
        key: String,
        default: Float,
    ): Float =
        try {
            getFloat(key, default)
        } catch (expected: Exception) {
            Log.dev(TAG, "corrupt float pref $key; using default $default", expected)
            default
        }

    private fun SharedPreferences.safeString(
        key: String,
        default: String?,
    ): String? =
        try {
            getString(key, default)
        } catch (expected: Exception) {
            Log.dev(TAG, "corrupt string pref $key; using default", expected)
            default
        }

    fun isAutoSaveEnabled(context: Context): Boolean =
        settings(context)?.safeBoolean(KEY_AUTO_SAVE, DEFAULT_AUTO_SAVE) ?: DEFAULT_AUTO_SAVE

    fun autoSaveIntervalSeconds(context: Context): Int {
        val stored =
            settings(context)?.safeInt(KEY_AUTO_SAVE_INTERVAL, DEFAULT_AUTO_SAVE_SECONDS)
                ?: DEFAULT_AUTO_SAVE_SECONDS
        return stored.coerceAtLeast(1)
    }

    fun defaultFontSize(context: Context): Float {
        val raw = settings(context)?.safeFloat(KEY_DEFAULT_FONT_SIZE, DEFAULT_FONT_SIZE) ?: DEFAULT_FONT_SIZE
        return if (raw.isFinite()) raw.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE) else DEFAULT_FONT_SIZE
    }

    fun rawDocumentThemeMode(context: Context): String? = settings(context)?.safeString(KEY_DOCUMENT_THEME_MODE, null)

    fun hasDocumentThemeMode(context: Context): Boolean =
        runCatching { settings(context)?.contains(KEY_DOCUMENT_THEME_MODE) == true }.getOrDefault(false)

    fun legacyDocumentDarkMode(context: Context): Boolean? {
        val prefs = settings(context) ?: return null
        val present = runCatching { prefs.contains(KEY_LEGACY_DARK_MODE) }.getOrDefault(false)
        return if (present) prefs.safeBoolean(KEY_LEGACY_DARK_MODE, false) else null
    }

    fun saveSettings(
        context: Context,
        autoSave: Boolean,
        autoSaveInterval: Int,
        defaultFontSize: Float,
        documentThemeModeName: String,
    ) {
        val safeInterval = autoSaveInterval.coerceAtLeast(1)
        val safeFont =
            if (defaultFontSize.isFinite()) {
                defaultFontSize.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
            } else {
                DEFAULT_FONT_SIZE
            }
        runCatching {
            settings(context)?.edit {
                putBoolean(KEY_AUTO_SAVE, autoSave)
                putInt(KEY_AUTO_SAVE_INTERVAL, safeInterval)
                putFloat(KEY_DEFAULT_FONT_SIZE, safeFont)
                putString(KEY_DOCUMENT_THEME_MODE, documentThemeModeName)
            }
        }.onFailure { Log.dev(TAG, "failed writing settings", it) }
    }

    fun saveDocumentThemeMode(
        context: Context,
        documentThemeModeName: String,
    ) {
        runCatching {
            settings(context)?.edit { putString(KEY_DOCUMENT_THEME_MODE, documentThemeModeName) }
        }.onFailure { Log.dev(TAG, "failed writing theme mode", it) }
    }

    fun getRecentFiles(context: Context): List<Pair<String, String>> {
        val prefs = recent(context) ?: return emptyList()
        val count = prefs.safeInt(KEY_RECENT_COUNT, 0).coerceIn(0, MAX_RECENT)
        return (0 until count).mapNotNull { i ->
            val uri = prefs.safeString("uri_$i", null) ?: return@mapNotNull null
            val name = prefs.safeString("name_$i", null) ?: return@mapNotNull null
            Pair(uri, name)
        }
    }

    fun saveRecentFiles(
        context: Context,
        entries: List<Pair<String, String>>,
    ) {
        val capped = entries.take(MAX_RECENT)
        runCatching {
            recent(context)?.edit {
                putInt(KEY_RECENT_COUNT, capped.size)
                capped.forEachIndexed { i, (uri, name) ->
                    putString("uri_$i", uri)
                    putString("name_$i", name)
                }
            }
        }.onFailure { Log.dev(TAG, "failed writing recent files", it) }
    }

    fun clearRecentFiles(context: Context) {
        runCatching {
            recent(context)?.edit { clear() }
        }.onFailure { Log.dev(TAG, "failed clearing recent files", it) }
    }
}
