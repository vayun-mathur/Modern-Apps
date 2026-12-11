package com.vayunmathur.parentalcontrols.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vayunmathur.library.log.Log

private const val TAG = "ParentalControlsPrefs"

/**
 * Single preferences owner for Parental Controls.
 *
 * Consolidates all app SharedPreferences files (master switch, web-filter preference,
 * usage-observer registry, managed blocked packages, per-day limit-trip scratch state, and
 * non-keystore PIN metadata) behind corruption-recovering accessors. Every read guards against
 * [ClassCastException] by clearing the corrupt key and returning a documented safe default, and
 * returns defensive copies of string sets so Android's mutable `getStringSet` cache cannot be
 * corrupted in place.
 *
 * Keeps the existing per-feature preference file names and keys intact so upgrades preserve
 * existing rules, lockout timers, and daily limit state.
 */
class ParentalControlsPrefs private constructor(
    private val appContext: Context,
) {
    // ---- Master switch ----

    /** Whether device-wide parental controls enforcement is enabled (default: true). */
    fun isControlsEnabled(): Boolean = prefs(PREFS_MASTER).readBoolean(KEY_CONTROLS_ENABLED, default = true)

    fun setControlsEnabled(enabled: Boolean) {
        prefs(PREFS_MASTER).edit { putBoolean(KEY_CONTROLS_ENABLED, enabled) }
    }

    // ---- Web content filters ----

    /** Whether explicit-site web filtering is enabled (default: false). */
    fun isWebFilterEnabled(): Boolean = prefs(PREFS_WEB_FILTERS).readBoolean(KEY_FILTER_EXPLICIT_SITES, default = false)

    fun setWebFilterEnabled(enabled: Boolean) {
        prefs(PREFS_WEB_FILTERS).edit { putBoolean(KEY_FILTER_EXPLICIT_SITES, enabled) }
    }

    // ---- Registered usage observers ----

    /** Packages currently registered with `UsageStatsManager` (default: empty). */
    fun registeredObserverPackages(): Set<String> = prefs(PREFS_OBSERVERS).readStringSet(KEY_REGISTERED_OBSERVERS)

    fun setRegisteredObserverPackages(packages: Set<String>) {
        prefs(PREFS_OBSERVERS).edit { putStringSet(KEY_REGISTERED_OBSERVERS, packages.toSet()) }
    }

    // ---- Managed blocked packages ----

    /**
     * Stores [blocked] as the set of packages currently blocked by this app and returns any
     * previously managed packages that are no longer in [blocked].
     */
    fun replaceManagedBlockedPackages(blocked: Set<String>): Set<String> {
        val store = prefs(PREFS_MANAGED)
        val previous = store.readStringSet(KEY_MANAGED_BLOCKED)
        store.edit { putStringSet(KEY_MANAGED_BLOCKED, blocked.toSet()) }
        return previous - blocked
    }

    // ---- Per-day limit-trip scratch state ----

    /** Local ISO date string for the stored daily limit-trip state, or null if absent/corrupt. */
    fun limitDay(): String? = prefs(PREFS_LIMITS).readString(KEY_LIMIT_DAY)

    /** Packages marked as having spent their daily budget today (default: empty). */
    fun reachedPackages(): Set<String> = prefs(PREFS_LIMITS).readStringSet(KEY_REACHED_PACKAGES)

    /** Whether the device-wide daily budget was already marked reached today (default: false). */
    fun isDeviceLimitReached(): Boolean = prefs(PREFS_LIMITS).readBoolean(KEY_DEVICE_REACHED, default = false)

    fun saveReachedPackages(
        packages: Set<String>,
        day: String? = null,
    ) {
        prefs(PREFS_LIMITS).edit {
            putStringSet(KEY_REACHED_PACKAGES, packages.toSet())
            if (day != null) putString(KEY_LIMIT_DAY, day)
        }
    }

    fun setDeviceLimitReached(
        reached: Boolean,
        day: String? = null,
    ) {
        prefs(PREFS_LIMITS).edit {
            putBoolean(KEY_DEVICE_REACHED, reached)
            if (day != null) putString(KEY_LIMIT_DAY, day)
        }
    }

    fun resetLimitStateForDay(day: String) {
        prefs(PREFS_LIMITS).edit {
            remove(KEY_REACHED_PACKAGES)
            putBoolean(KEY_DEVICE_REACHED, false)
            putString(KEY_LIMIT_DAY, day)
        }
    }

    // ---- Parent PIN metadata (non-keystore fields) ----

    /** Base64-encoded per-PIN salt, or null if unset/corrupt. */
    fun pinSaltB64(): String? = prefs(PREFS_PIN).readString(KEY_PIN_SALT_B64)

    /** Consecutive wrong PIN attempts since last success or reset (default: 0). */
    fun pinFailedAttempts(): Int = prefs(PREFS_PIN).readInt(KEY_PIN_ATTEMPTS, default = 0).coerceAtLeast(0)

    /** Epoch millis until PIN verification lockout expires (default: 0). */
    fun pinLockoutUntilMillis(): Long = prefs(PREFS_PIN).readLong(KEY_PIN_LOCKOUT_UNTIL, default = 0L).coerceAtLeast(0L)

    fun savePinSaltAndResetLockout(saltB64: String) {
        prefs(PREFS_PIN).edit {
            putString(KEY_PIN_SALT_B64, saltB64)
            remove(KEY_PIN_ATTEMPTS)
            remove(KEY_PIN_LOCKOUT_UNTIL)
        }
    }

    fun clearPinMetadata() {
        prefs(PREFS_PIN).edit {
            remove(KEY_PIN_SALT_B64)
            remove(KEY_PIN_ATTEMPTS)
            remove(KEY_PIN_LOCKOUT_UNTIL)
        }
    }

    fun clearPinLockout() {
        prefs(PREFS_PIN).edit {
            remove(KEY_PIN_ATTEMPTS)
            remove(KEY_PIN_LOCKOUT_UNTIL)
        }
    }

    fun recordPinFailure(
        attempts: Int,
        lockoutUntilMillis: Long?,
    ) {
        prefs(PREFS_PIN).edit {
            putInt(KEY_PIN_ATTEMPTS, attempts)
            if (lockoutUntilMillis != null) {
                putLong(KEY_PIN_LOCKOUT_UNTIL, lockoutUntilMillis)
            }
        }
    }

    private fun prefs(name: String): SharedPreferences = appContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    /** Shared preference file constants and factory for [ParentalControlsPrefs]. */
    companion object {
        const val PREFS_PIN = "parentalcontrols_pin"
        const val PREFS_MASTER = "parentalcontrols_master"
        const val PREFS_WEB_FILTERS = "parentalcontrols_web_filters"
        const val PREFS_OBSERVERS = "parentalcontrols_observers"
        const val PREFS_MANAGED = "parentalcontrols_managed"
        const val PREFS_LIMITS = "parentalcontrols_limits"

        private const val KEY_CONTROLS_ENABLED = "controls_enabled"
        private const val KEY_FILTER_EXPLICIT_SITES = "filter_explicit_sites"
        private const val KEY_REGISTERED_OBSERVERS = "registered"
        private const val KEY_MANAGED_BLOCKED = "blocked"
        private const val KEY_REACHED_PACKAGES = "reached"
        private const val KEY_DEVICE_REACHED = "device_reached"
        private const val KEY_LIMIT_DAY = "day"
        private const val KEY_PIN_SALT_B64 = "salt_b64"
        private const val KEY_PIN_ATTEMPTS = "attempts"
        private const val KEY_PIN_LOCKOUT_UNTIL = "lockout_until"

        fun get(context: Context): ParentalControlsPrefs = ParentalControlsPrefs(context.applicationContext)
    }
}

private fun SharedPreferences.readBoolean(
    key: String,
    default: Boolean,
): Boolean =
    try {
        getBoolean(key, default)
    } catch (e: ClassCastException) {
        recoverCorruptKey(key, e)
        default
    }

private fun SharedPreferences.readInt(
    key: String,
    default: Int,
): Int =
    try {
        getInt(key, default)
    } catch (e: ClassCastException) {
        recoverCorruptKey(key, e)
        default
    }

private fun SharedPreferences.readLong(
    key: String,
    default: Long,
): Long =
    try {
        getLong(key, default)
    } catch (e: ClassCastException) {
        recoverCorruptKey(key, e)
        default
    }

private fun SharedPreferences.readString(key: String): String? =
    try {
        getString(key, null)
    } catch (e: ClassCastException) {
        recoverCorruptKey(key, e)
        null
    }

private fun SharedPreferences.readStringSet(key: String): Set<String> =
    try {
        getStringSet(key, emptySet())?.toSet() ?: emptySet()
    } catch (e: ClassCastException) {
        recoverCorruptKey(key, e)
        emptySet()
    }

private fun SharedPreferences.recoverCorruptKey(
    key: String,
    error: Throwable,
) {
    Log.status(TAG, "recovering corrupt preference key=$key", error)
    edit { remove(key) }
}
