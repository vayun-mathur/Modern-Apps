package com.vayunmathur.things.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import com.vayunmathur.things.platform.Sex

/**
 * Single preferences owner for `:things`.
 *
 * Opens the app's `"hydration"` [SharedPreferences] file and provides typed, non-throwing
 * accessors that recover from corrupt or wrong-typed entries by logging, clearing the offending
 * key, and returning documented defaults.
 */
object ThingsPrefs {
    private const val TAG = "ThingsPrefs"
    private const val FILE_NAME = "hydration"

    /** Opens the app's private preferences store. */
    fun open(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /** Triggers an off-main-thread load of the backing XML file. */
    fun preload(context: Context) {
        // Broad catch is deliberate: disk or XML corruption during preload must not crash startup;
        // subsequent reads recover per-key with defaults.
        @Suppress("TooGenericExceptionCaught")
        try {
            open(context).all
        } catch (e: Exception) {
            Log.error(TAG, "Failed to preload preferences", e)
        }
    }

    /** Reads a [String] value, returning [default] and clearing the key on type/storage corruption. */
    fun getString(
        prefs: SharedPreferences,
        key: String,
        default: String? = null,
    ): String? =
        readRecovering(prefs, key, default) {
            prefs.getString(key, default)
        }

    /** Reads an [Int] if present, returning `null` and clearing the key on corruption. */
    fun getIntOrNull(
        prefs: SharedPreferences,
        key: String,
    ): Int? =
        readRecovering(prefs, key, null) {
            if (prefs.contains(key)) prefs.getInt(key, 0) else null
        }

    /** Reads a [Long] if present, returning `null` and clearing the key on corruption. */
    fun getLongOrNull(
        prefs: SharedPreferences,
        key: String,
    ): Long? =
        readRecovering(prefs, key, null) {
            if (prefs.contains(key)) prefs.getLong(key, 0L) else null
        }

    /** Reads a [Boolean] value, returning [default] and clearing the key on corruption. */
    fun getBoolean(
        prefs: SharedPreferences,
        key: String,
        default: Boolean = false,
    ): Boolean =
        readRecovering(prefs, key, default) {
            prefs.getBoolean(key, default)
        }

    /** Reads a persisted [Sex] enum by name, clearing unknown or wrong-typed values to [default]. */
    fun getSex(
        prefs: SharedPreferences,
        key: String,
        default: Sex = Sex.Male,
    ): Sex {
        val raw = getString(prefs, key) ?: return default
        val parsed = Sex.entries.firstOrNull { it.name == raw }
        if (parsed == null) {
            Log.error(TAG, "Corrupt enum preference '$key'='$raw'; clearing and using $default")
            safeEdit(prefs, "clear corrupt '$key'") { remove(key) }
            return default
        }
        return parsed
    }

    /**
     * Reads the persisted athlete flag. Stored as a string (`"true"`/`"false"`) for backward
     * compatibility with existing installs; tolerates a legacy boolean and recovers from garbage.
     */
    fun getAthlete(
        prefs: SharedPreferences,
        key: String,
        default: Boolean = false,
    ): Boolean {
        if (!prefs.contains(key)) return default
        return try {
            val raw = prefs.getString(key, null) ?: return default
            when (raw) {
                "true" -> true
                "false" -> false
                else -> {
                    Log.error(TAG, "Corrupt boolean-string preference '$key'='$raw'; clearing")
                    safeEdit(prefs, "clear corrupt '$key'") { remove(key) }
                    default
                }
            }
        } catch (e: ClassCastException) {
            Log.error(TAG, "Non-string athlete preference '$key'; attempting boolean fallback", e)
            readRecovering(prefs, key, default) { prefs.getBoolean(key, default) }
        }
    }

    /** Applies an edit transaction, logging any failure instead of silently dropping it. */
    fun safeEdit(
        prefs: SharedPreferences,
        action: String,
        block: SharedPreferences.Editor.() -> Unit,
    ) {
        // Broad catch is deliberate: SharedPreferences writes can fail on direct-boot or
        // storage errors; logging keeps diagnostics intact without crashing UI/BLE callbacks.
        @Suppress("TooGenericExceptionCaught")
        try {
            prefs.edit(action = block)
        } catch (e: Exception) {
            Log.error(TAG, "Failed to $action", e)
        }
    }

    private inline fun <T> readRecovering(
        prefs: SharedPreferences,
        key: String,
        default: T,
        read: () -> T,
    ): T {
        // Broad catch is deliberate: corrupt preferences can raise ClassCastException or
        // storage RuntimeExceptions; recover per-key with the documented default.
        @Suppress("TooGenericExceptionCaught")
        return try {
            read()
        } catch (e: Exception) {
            Log.error(TAG, "Corrupt preference '$key'; clearing and using default", e)
            safeEdit(prefs, "clear corrupt '$key'") { remove(key) }
            default
        }
    }
}
