package com.vayunmathur.games.solitaire.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vayunmathur.library.log.Log

/**
 * Single SharedPreferences owner for solitaire settings (`solitaire_settings`) and in-progress
 * game snapshots (`solitaire_in_progress`).
 *
 * File names and key strings are frozen for backup compatibility with [AppBackupAgent] and
 * existing installs. Every read guards against corrupt preference types (`ClassCastException`)
 * or invalid persisted values, logging via [Log] and falling back to documented defaults.
 */
class SolitairePrefs(
    context: Context,
) {
    private val settingsPrefs: SharedPreferences =
        context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
    private val progressPrefs: SharedPreferences =
        context.getSharedPreferences(PROGRESS_PREFS_NAME, Context.MODE_PRIVATE)

    /** Persisted card suit colour scheme, defaulting to [DEFAULT_CARD_COLOR_SCHEME]. */
    fun getCardColorScheme(): CardColorScheme {
        val raw = readStringSafely(settingsPrefs, CARD_COLORS_KEY) ?: return DEFAULT_CARD_COLOR_SCHEME
        return try {
            CardColorScheme.valueOf(raw)
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "Corrupt card color scheme '$raw'; resetting to default", e)
            settingsPrefs.edit { remove(CARD_COLORS_KEY) }
            DEFAULT_CARD_COLOR_SCHEME
        }
    }

    /** Persists the player's card suit colour scheme. */
    fun setCardColorScheme(scheme: CardColorScheme) {
        settingsPrefs.edit { putString(CARD_COLORS_KEY, scheme.name) }
    }

    /** Raw encoded JSON for an unfinished [mode] game, or null if absent or unreadable. */
    fun getInProgressJson(mode: GameMode): String? = readStringSafely(progressPrefs, mode.name)

    /** Persists encoded JSON for an unfinished [mode] game and marks [mode] as last active. */
    fun setInProgressJson(
        mode: GameMode,
        encoded: String,
    ) {
        progressPrefs.edit {
            putString(mode.name, encoded)
            putString(LAST_ACTIVE_MODE_KEY, mode.name)
        }
    }

    /** Removes any unfinished game snapshot for [mode], clearing last-active if it matched. */
    fun clearInProgress(mode: GameMode) {
        val lastActive = getLastActiveMode()
        progressPrefs.edit {
            remove(mode.name)
            if (lastActive == mode) remove(LAST_ACTIVE_MODE_KEY)
        }
    }

    /** Last unfinished mode saved before pause/process death, if any valid snapshot exists. */
    fun getLastActiveMode(): GameMode? {
        val raw = readStringSafely(progressPrefs, LAST_ACTIVE_MODE_KEY) ?: return null
        val mode =
            try {
                GameMode.valueOf(raw)
            } catch (e: IllegalArgumentException) {
                Log.status(TAG, "Corrupt last active mode '$raw'; clearing", e)
                progressPrefs.edit { remove(LAST_ACTIVE_MODE_KEY) }
                return null
            }
        return mode.takeIf { readStringSafely(progressPrefs, mode.name) != null }
    }

    private fun readStringSafely(
        prefs: SharedPreferences,
        key: String,
    ): String? =
        try {
            prefs.getString(key, null)
        } catch (e: ClassCastException) {
            Log.status(TAG, "Corrupt preference type for key '$key'; clearing", e)
            prefs.edit { remove(key) }
            null
        }

    /** Preference file names, keys, and defaults for [SolitairePrefs]. */
    companion object {
        private const val TAG = "SolitairePrefs"
        const val SETTINGS_PREFS_NAME = "solitaire_settings"
        const val PROGRESS_PREFS_NAME = "solitaire_in_progress"
        const val CARD_COLORS_KEY = "card_color_scheme"
        const val LAST_ACTIVE_MODE_KEY = "last_active_mode"
        val DEFAULT_CARD_COLOR_SCHEME: CardColorScheme = CardColorScheme.TWO_COLOUR
    }
}
