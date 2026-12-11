package com.vayunmathur.keyboard.data

import android.content.Context
import com.vayunmathur.keyboard.domain.KeyboardLayout
import com.vayunmathur.keyboard.domain.KeyboardLayouts
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart

/**
 * All user-tunable keyboard settings, snapshot into one immutable value so both the
 * setup Activity and the IME service read the same shape. Persisted via [KeyboardPrefs]
 * (device-protected, offline DataStore with corruption recovery) under the [Keys] names.
 */
data class KeyboardSettings(
    val haptic: Boolean = true,
    val sound: Boolean = false,
    val autoCapitalize: Boolean = true,
    val doubleSpacePeriod: Boolean = true,
    val showSuggestions: Boolean = true,
    val autoCorrect: Boolean = false,
    /** Show a persistent 1–0 number row above the letters. */
    val numberRow: Boolean = true,
    /** Record what the user copies and offer it back. Off means capture nothing at all. */
    val clipboardEnabled: Boolean = true,
    /** Multiplier on the base key height (0.8..1.4). */
    val keyHeightScale: Float = DEFAULT_KEY_HEIGHT_SCALE,
    /** Id of the layout currently in use, resolved against the catalog. */
    val activeLayoutId: String = KeyboardLayouts.DEFAULT.id,
) {
    /** The layout the letter page draws, from the catalog, falling back to the default. */
    val activeLayout: KeyboardLayout
        get() = KeyboardLayouts.byId(activeLayoutId) ?: KeyboardLayouts.DEFAULT

    /** Singleton holding keys state and operations. */
    object Keys {
        const val HAPTIC = "kb_haptic"
        const val SOUND = "kb_sound"
        const val AUTO_CAP = "kb_auto_cap"
        const val DOUBLE_SPACE_PERIOD = "kb_double_space_period"
        const val SHOW_SUGGESTIONS = "kb_show_suggestions"
        const val AUTO_CORRECT = "kb_auto_correct"
        const val NUMBER_ROW = "kb_number_row"
        const val CLIPBOARD = "kb_clipboard"
        const val CLIPS = "kb_clips"

        /**
         * Bumped whenever the history must be forgotten (settings "clear"). A counter, not
         * a blanked string: blanking the stored clips as the wipe signal meant the
         * startup migration clearing the legacy key looked like a wipe request.
         */
        const val CLIPS_WIPE = "kb_clips_wipe"

        /**
         * The wipe-counter value the IME has actually carried out. A clear requested
         * while the service is not running has to survive until its next start, which
         * a "first flow emission is the baseline" rule cannot distinguish from an
         * already-applied wipe; comparing against this marker can.
         */
        const val CLIPS_WIPE_APPLIED = "kb_clips_wipe_applied"
        const val EMOJI_RECENTS = "kb_emoji_recents"
        const val KEY_HEIGHT = "kb_key_height"
        const val ACTIVE_LAYOUT = "kb_active_layout"
    }

    /** Shared constants and helpers for KeyboardSettings. */
    companion object {
        const val MIN_KEY_HEIGHT_SCALE = 0.8f
        const val MAX_KEY_HEIGHT_SCALE = 1.4f
        const val DEFAULT_KEY_HEIGHT_SCALE = 1f

        /**
         * Clamp and sanitize persisted key height, recovering from NaN, infinity, or
         * out-of-range corruption with [DEFAULT_KEY_HEIGHT_SCALE].
         */
        fun sanitizeKeyHeightScale(raw: Double?): Float {
            val value = raw?.toFloat() ?: return DEFAULT_KEY_HEIGHT_SCALE
            return if (value.isFinite()) {
                value.coerceIn(MIN_KEY_HEIGHT_SCALE, MAX_KEY_HEIGHT_SCALE)
            } else {
                DEFAULT_KEY_HEIGHT_SCALE
            }
        }

        /** Read the current persisted snapshot (defaults applied for unset or corrupt keys). */
        fun load(ds: DataStoreUtils): KeyboardSettings =
            KeyboardSettings(
                haptic = ds.getBoolean(Keys.HAPTIC, true),
                sound = ds.getBoolean(Keys.SOUND, false),
                autoCapitalize = ds.getBoolean(Keys.AUTO_CAP, true),
                doubleSpacePeriod = ds.getBoolean(Keys.DOUBLE_SPACE_PERIOD, true),
                showSuggestions = ds.getBoolean(Keys.SHOW_SUGGESTIONS, true),
                autoCorrect = ds.getBoolean(Keys.AUTO_CORRECT, false),
                numberRow = ds.getBoolean(Keys.NUMBER_ROW, true),
                clipboardEnabled = ds.getBoolean(Keys.CLIPBOARD, true),
                keyHeightScale = sanitizeKeyHeightScale(ds.getDouble(Keys.KEY_HEIGHT)),
                activeLayoutId = ds.getString(Keys.ACTIVE_LAYOUT) ?: KeyboardLayouts.DEFAULT.id,
            )
    }
}

/**
 * Single owner of the keyboard's device-protected preferences DataStore.
 *
 * File-level corruption is recovered automatically by [DataStoreUtils]'s
 * `ReplaceFileCorruptionHandler { emptyPreferences() }`, while value-level corruption
 * (NaN/out-of-range key height, unknown layout id) falls back to documented defaults in
 * [KeyboardSettings].
 */
object KeyboardPrefs {
    fun openDataStore(context: Context): DataStoreUtils = DataStoreUtils.getInstance(context, deviceProtected = true)

    /** Live stream of sanitized [KeyboardSettings] hydrated from DataStore (safe on cold start). */
    fun settingsFlow(ds: DataStoreUtils): Flow<KeyboardSettings> {
        val keys = KeyboardSettings.Keys
        val toggleGroupA =
            combine(
                ds.booleanFlow(keys.HAPTIC, true),
                ds.booleanFlow(keys.SOUND, false),
                ds.booleanFlow(keys.AUTO_CAP, true),
                ds.booleanFlow(keys.DOUBLE_SPACE_PERIOD, true),
            ) { haptic, sound, autoCap, doubleSpace ->
                ToggleGroupA(haptic, sound, autoCap, doubleSpace)
            }
        val toggleGroupB =
            combine(
                ds.booleanFlow(keys.SHOW_SUGGESTIONS, true),
                ds.booleanFlow(keys.AUTO_CORRECT, false),
                ds.booleanFlow(keys.NUMBER_ROW, true),
                ds.booleanFlow(keys.CLIPBOARD, true),
            ) { showSuggestions, autoCorrect, numberRow, clipboardEnabled ->
                ToggleGroupB(showSuggestions, autoCorrect, numberRow, clipboardEnabled)
            }
        val keyHeightFlow =
            ds
                .doubleFlow(keys.KEY_HEIGHT)
                .onStart { emit(ds.getDouble(keys.KEY_HEIGHT) ?: KeyboardSettings.DEFAULT_KEY_HEIGHT_SCALE.toDouble()) }
        val activeLayoutFlow =
            ds
                .stringFlow(keys.ACTIVE_LAYOUT)
                .onStart { emit(ds.getString(keys.ACTIVE_LAYOUT) ?: KeyboardLayouts.DEFAULT.id) }
        return combine(
            toggleGroupA,
            toggleGroupB,
            keyHeightFlow,
            activeLayoutFlow,
        ) { a, b, height, layoutId ->
            KeyboardSettings(
                haptic = a.haptic,
                sound = a.sound,
                autoCapitalize = a.autoCap,
                doubleSpacePeriod = a.doubleSpace,
                showSuggestions = b.showSuggestions,
                autoCorrect = b.autoCorrect,
                numberRow = b.numberRow,
                clipboardEnabled = b.clipboardEnabled,
                keyHeightScale = KeyboardSettings.sanitizeKeyHeightScale(height),
                activeLayoutId = layoutId,
            )
        }
    }

    private data class ToggleGroupA(
        val haptic: Boolean,
        val sound: Boolean,
        val autoCap: Boolean,
        val doubleSpace: Boolean,
    )

    private data class ToggleGroupB(
        val showSuggestions: Boolean,
        val autoCorrect: Boolean,
        val numberRow: Boolean,
        val clipboardEnabled: Boolean,
    )
}
