package com.vayunmathur.screentime.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vayunmathur.library.log.Log

private const val TAG = "ScreenTimePrefs"

/**
 * The single owner of SharedPreferences for `:screentime`.
 *
 * Keeps the four on-device scratch/enforcement files (`screentime_spent`,
 * `screentime_observers`, `screentime_suspended`, `screentime_winddown_applied`)
 * under their existing file and key names so upgrades preserve live enforcement
 * state. Every typed read guards against [ClassCastException] from corrupt or
 * hand-edited preference entries, clears the corrupt key, logs, and falls back
 * to its documented default.
 */
class ScreenTimePrefs(
    context: Context,
) {
    private val app = context.applicationContext

    private val spentPrefs: SharedPreferences
        get() = app.getSharedPreferences(PREFS_SPENT, Context.MODE_PRIVATE)

    private val observerPrefs: SharedPreferences
        get() = app.getSharedPreferences(PREFS_OBSERVERS, Context.MODE_PRIVATE)

    private val suspendedPrefs: SharedPreferences
        get() = app.getSharedPreferences(PREFS_SUSPENDED, Context.MODE_PRIVATE)

    private val windDownPrefs: SharedPreferences
        get() = app.getSharedPreferences(PREFS_WINDDOWN_APPLIED, Context.MODE_PRIVATE)

    /** Packages whose daily timer has been spent today. Default: empty set. */
    fun spentPackages(): Set<String> = spentPrefs.safeStringSet(KEY_SPENT)

    /** ISO local date string (`YYYY-MM-DD`) of the current spent set. Default: null. */
    fun spentDay(): String? = spentPrefs.safeString(KEY_DAY)

    /** Persists the set of spent packages for the active day. */
    fun setSpentPackages(packages: Set<String>) {
        spentPrefs.edit { putStringSet(KEY_SPENT, packages) }
    }

    /** Clears yesterday's spent packages and stamps [day]. */
    fun resetSpentForDay(day: String) {
        spentPrefs.edit {
            remove(KEY_SPENT)
            putString(KEY_DAY, day)
        }
    }

    /** Packages currently carrying a platform usage observer. Default: empty set. */
    fun registeredObserverPackages(): Set<String> = observerPrefs.safeStringSet(KEY_REGISTERED)

    /** Persists the set of packages with armed platform usage observers. */
    fun setRegisteredObserverPackages(packages: Set<String>) {
        observerPrefs.edit { putStringSet(KEY_REGISTERED, packages) }
    }

    /** Packages currently held suspended by Screen Time. Default: empty set. */
    fun suspendedPackages(): Set<String> = suspendedPrefs.safeStringSet(KEY_PAUSED)

    /** Persists the set of packages currently suspended by Screen Time. */
    fun setSuspendedPackages(packages: Set<String>) {
        suspendedPrefs.edit { putStringSet(KEY_PAUSED, packages) }
    }

    /** Whether Wind Down currently owns display grayscale. Default: false. */
    fun appliedGrayscale(): Boolean = windDownPrefs.safeBoolean(KEY_APPLIED_GRAYSCALE, false)

    /** Whether Wind Down currently owns Do Not Disturb. Default: false. */
    fun appliedDnd(): Boolean = windDownPrefs.safeBoolean(KEY_APPLIED_DND, false)

    /** Prior `accessibility_display_daltonizer_enabled` value before Wind Down. Default: 0. */
    fun priorDaltonizerEnabled(): Int = windDownPrefs.safeInt(KEY_PRIOR_DALTONIZER_ENABLED, 0)

    /** Prior `accessibility_display_daltonizer_mode` value before Wind Down. Default: null. */
    fun priorDaltonizerMode(): String? = windDownPrefs.safeString(KEY_PRIOR_DALTONIZER_MODE)

    /** Prior `NotificationManager` interruption filter before Wind Down. Default: [defaultFilter]. */
    fun priorDndFilter(defaultFilter: Int): Int = windDownPrefs.safeInt(KEY_PRIOR_FILTER, defaultFilter)

    /** When a manual ("custom") wind-down ends, as epoch millis; 0 when none is set. */
    fun manualWindDownUntil(): Long = windDownPrefs.safeLong(KEY_MANUAL_WINDDOWN_UNTIL, 0L)

    /** Sets (or clears, with 0) the manual wind-down end instant. */
    fun setManualWindDownUntil(untilEpochMs: Long) {
        windDownPrefs.edit { putLong(KEY_MANUAL_WINDDOWN_UNTIL, untilEpochMs) }
    }

    /** Records that Wind Down enabled grayscale together with the user's prior values. */
    fun recordGrayscaleApplied(
        priorEnabled: Int,
        priorMode: String?,
    ) {
        windDownPrefs.edit {
            putBoolean(KEY_APPLIED_GRAYSCALE, true)
            putInt(KEY_PRIOR_DALTONIZER_ENABLED, priorEnabled)
            if (priorMode != null) {
                putString(KEY_PRIOR_DALTONIZER_MODE, priorMode)
            } else {
                remove(KEY_PRIOR_DALTONIZER_MODE)
            }
        }
    }

    /** Clears the Wind Down grayscale ownership record after restore succeeds. */
    fun clearGrayscaleApplied() {
        windDownPrefs.edit {
            putBoolean(KEY_APPLIED_GRAYSCALE, false)
            remove(KEY_PRIOR_DALTONIZER_ENABLED)
            remove(KEY_PRIOR_DALTONIZER_MODE)
        }
    }

    /** Records that Wind Down enabled DND together with the user's prior interruption filter. */
    fun recordDndApplied(priorFilter: Int) {
        windDownPrefs.edit {
            putBoolean(KEY_APPLIED_DND, true)
            putInt(KEY_PRIOR_FILTER, priorFilter)
        }
    }

    /** Clears the Wind Down DND ownership record after restore succeeds. */
    fun clearDndApplied() {
        windDownPrefs.edit {
            putBoolean(KEY_APPLIED_DND, false)
            remove(KEY_PRIOR_FILTER)
        }
    }

    private fun SharedPreferences.safeStringSet(key: String): Set<String> =
        try {
            getStringSet(key, emptySet())?.toSet().orEmpty()
        } catch (e: ClassCastException) {
            Log.status(TAG, "corrupt StringSet preference '$key'; resetting to default", e)
            edit { remove(key) }
            emptySet()
        }

    private fun SharedPreferences.safeString(key: String): String? =
        try {
            getString(key, null)
        } catch (e: ClassCastException) {
            Log.status(TAG, "corrupt String preference '$key'; resetting to default", e)
            edit { remove(key) }
            null
        }

    private fun SharedPreferences.safeBoolean(
        key: String,
        default: Boolean,
    ): Boolean =
        try {
            getBoolean(key, default)
        } catch (e: ClassCastException) {
            Log.status(TAG, "corrupt Boolean preference '$key'; resetting to $default", e)
            edit { remove(key) }
            default
        }

    private fun SharedPreferences.safeInt(
        key: String,
        default: Int,
    ): Int =
        try {
            getInt(key, default)
        } catch (e: ClassCastException) {
            Log.status(TAG, "corrupt Int preference '$key'; resetting to $default", e)
            edit { remove(key) }
            default
        }

    private fun SharedPreferences.safeLong(
        key: String,
        default: Long,
    ): Long =
        try {
            getLong(key, default)
        } catch (e: ClassCastException) {
            Log.status(TAG, "corrupt Long preference '$key'; resetting to $default", e)
            edit { remove(key) }
            default
        }

    private companion object {
        const val PREFS_SPENT = "screentime_spent"
        const val KEY_SPENT = "spent"
        const val KEY_DAY = "day"

        const val PREFS_OBSERVERS = "screentime_observers"
        const val KEY_REGISTERED = "registered"

        const val PREFS_SUSPENDED = "screentime_suspended"
        const val KEY_PAUSED = "paused"

        const val PREFS_WINDDOWN_APPLIED = "screentime_winddown_applied"
        const val KEY_APPLIED_GRAYSCALE = "applied_grayscale"
        const val KEY_APPLIED_DND = "applied_dnd"
        const val KEY_PRIOR_DALTONIZER_ENABLED = "prior_daltonizer_enabled"
        const val KEY_PRIOR_DALTONIZER_MODE = "prior_daltonizer_mode"
        const val KEY_PRIOR_FILTER = "prior_filter"
        const val KEY_MANUAL_WINDDOWN_UNTIL = "manual_winddown_until"
    }
}
