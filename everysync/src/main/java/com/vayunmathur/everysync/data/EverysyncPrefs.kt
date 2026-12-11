package com.vayunmathur.everysync.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Single preferences owner for EverySync global settings.
 *
 * All persisted values are validated on read and recover to documented defaults
 * when corrupted or out of range:
 * - `global_interval_minutes`: defaults to [DEFAULT_INTERVAL_MINUTES] (60),
 *   minimum [MIN_INTERVAL_MINUTES] (15).
 * - `wifi_only`: defaults to `false`.
 * - `conflict_policy`: defaults to [CONFLICT_LWW]; must be one of
 *   [VALID_CONFLICT_POLICIES].
 */
object EverysyncPrefs {
    private const val TAG = "EverysyncPrefs"

    const val CONFLICT_LWW = "lww"
    const val CONFLICT_REMOTE = "remote"
    const val CONFLICT_LOCAL = "local"

    val VALID_CONFLICT_POLICIES: Set<String> = setOf(CONFLICT_LWW, CONFLICT_REMOTE, CONFLICT_LOCAL)

    internal const val KEY_INTERVAL = "global_interval_minutes"
    internal const val KEY_WIFI_ONLY = "wifi_only"
    internal const val KEY_CONFLICT = "conflict_policy"
    const val DEFAULT_INTERVAL_MINUTES = 60L
    const val MIN_INTERVAL_MINUTES = 15L

    /** Recovers a stored sync interval to [DEFAULT_INTERVAL_MINUTES] when absent or below minimum. */
    internal fun normalizeInterval(raw: Long?): Long {
        if (raw == null) return DEFAULT_INTERVAL_MINUTES
        if (raw < MIN_INTERVAL_MINUTES) {
            Log.status(TAG, "Recovering invalid sync interval ($raw) to $DEFAULT_INTERVAL_MINUTES")
            return DEFAULT_INTERVAL_MINUTES
        }
        return raw
    }

    /** Recovers a stored conflict policy to [CONFLICT_LWW] when absent or unrecognized. */
    internal fun normalizeConflictPolicy(raw: String?): String {
        if (raw.isNullOrBlank()) return CONFLICT_LWW
        if (raw !in VALID_CONFLICT_POLICIES) {
            Log.status(TAG, "Recovering invalid conflict policy '$raw' to '$CONFLICT_LWW'")
            return CONFLICT_LWW
        }
        return raw
    }

    fun intervalMinutes(context: Context): Long =
        normalizeInterval(DataStoreUtils.getInstance(context).getLong(KEY_INTERVAL))

    suspend fun intervalMinutesAwait(context: Context): Long =
        normalizeInterval(DataStoreUtils.getInstance(context).getLongAwait(KEY_INTERVAL))

    suspend fun setIntervalMinutes(
        context: Context,
        minutes: Long,
    ) {
        DataStoreUtils
            .getInstance(context)
            .setLong(KEY_INTERVAL, minutes.coerceAtLeast(MIN_INTERVAL_MINUTES))
    }

    fun intervalFlow(context: Context): Flow<Long> =
        DataStoreUtils
            .getInstance(context)
            .longFlow(KEY_INTERVAL, DEFAULT_INTERVAL_MINUTES)
            .map { normalizeInterval(it) }

    fun wifiOnly(context: Context): Boolean = DataStoreUtils.getInstance(context).getBoolean(KEY_WIFI_ONLY, false)

    suspend fun wifiOnlyAwait(context: Context): Boolean =
        DataStoreUtils.getInstance(context).getBooleanAwait(KEY_WIFI_ONLY, false)

    suspend fun setWifiOnly(
        context: Context,
        value: Boolean,
    ) {
        DataStoreUtils.getInstance(context).setBoolean(KEY_WIFI_ONLY, value)
    }

    fun wifiOnlyFlow(context: Context): Flow<Boolean> =
        DataStoreUtils.getInstance(context).booleanFlow(KEY_WIFI_ONLY, false)

    fun conflictPolicy(context: Context): String =
        normalizeConflictPolicy(DataStoreUtils.getInstance(context).getString(KEY_CONFLICT))

    suspend fun conflictPolicyAwait(context: Context): String =
        normalizeConflictPolicy(DataStoreUtils.getInstance(context).getStringAwait(KEY_CONFLICT))

    fun conflictPolicyFlow(context: Context): Flow<String> =
        DataStoreUtils
            .getInstance(context)
            .stringFlow(KEY_CONFLICT)
            .map { normalizeConflictPolicy(it) }

    suspend fun setConflictPolicy(
        context: Context,
        policy: String,
    ) {
        DataStoreUtils.getInstance(context).setString(KEY_CONFLICT, normalizeConflictPolicy(policy))
    }
}
