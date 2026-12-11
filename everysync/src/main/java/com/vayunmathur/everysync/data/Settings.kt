package com.vayunmathur.everysync.data

import android.content.Context
import kotlinx.coroutines.flow.Flow

/** Global EverySync settings facade delegating to [EverysyncPrefs]. */
object Settings {
    const val CONFLICT_LWW = EverysyncPrefs.CONFLICT_LWW
    const val CONFLICT_REMOTE = EverysyncPrefs.CONFLICT_REMOTE
    const val CONFLICT_LOCAL = EverysyncPrefs.CONFLICT_LOCAL
    const val MIN_INTERVAL_MINUTES = EverysyncPrefs.MIN_INTERVAL_MINUTES

    fun intervalMinutes(context: Context): Long = EverysyncPrefs.intervalMinutes(context)

    suspend fun intervalMinutesAwait(context: Context): Long = EverysyncPrefs.intervalMinutesAwait(context)

    suspend fun setIntervalMinutes(
        context: Context,
        minutes: Long,
    ) = EverysyncPrefs.setIntervalMinutes(context, minutes)

    fun intervalFlow(context: Context): Flow<Long> = EverysyncPrefs.intervalFlow(context)

    fun wifiOnly(context: Context): Boolean = EverysyncPrefs.wifiOnly(context)

    suspend fun wifiOnlyAwait(context: Context): Boolean = EverysyncPrefs.wifiOnlyAwait(context)

    suspend fun setWifiOnly(
        context: Context,
        value: Boolean,
    ) = EverysyncPrefs.setWifiOnly(context, value)

    fun wifiOnlyFlow(context: Context): Flow<Boolean> = EverysyncPrefs.wifiOnlyFlow(context)

    fun conflictPolicy(context: Context): String = EverysyncPrefs.conflictPolicy(context)

    suspend fun conflictPolicyAwait(context: Context): String = EverysyncPrefs.conflictPolicyAwait(context)

    fun conflictPolicyFlow(context: Context): Flow<String> = EverysyncPrefs.conflictPolicyFlow(context)

    suspend fun setConflictPolicy(
        context: Context,
        policy: String,
    ) = EverysyncPrefs.setConflictPolicy(context, policy)
}
