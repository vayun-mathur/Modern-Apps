package com.vayunmathur.clock.data

import android.content.Context
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/**
 * Single preferences owner for the Clock app.
 *
 * Wraps the shared [DataStoreUtils] backing store (`datastore_default.preferences_pb`,
 * which installs a `ReplaceFileCorruptionHandler` returning empty preferences on disk
 * corruption) and enforces documented defaults and value bounds for every key Clock
 * reads or writes: alarm defaults, stopwatch state, and world-clock city ordering.
 */
class ClockPrefs private constructor(
    val dataStore: DataStoreUtils,
) {
    /** Default ringtone URI for new alarms (`null` = system default, `"silent"` = silent). */
    fun defaultRingtone(): String? = dataStore.getString(KEY_DEFAULT_RINGTONE)

    /** Suspend read of the default ringtone URI. */
    suspend fun defaultRingtoneAwait(): String? = dataStore.getStringAwait(KEY_DEFAULT_RINGTONE)

    /** Reactive stream of the default ringtone URI (`null` when unset). */
    fun defaultRingtoneFlow(): Flow<String?> =
        dataStore
            .stringFlow(KEY_DEFAULT_RINGTONE)
            .map<String, String?> { it }
            .onStart { emit(dataStore.getStringAwait(KEY_DEFAULT_RINGTONE)) }

    /** Persist the default ringtone URI for new alarms. */
    suspend fun setDefaultRingtone(uri: String) {
        dataStore.setString(KEY_DEFAULT_RINGTONE, uri)
    }

    /** Default vibrate flag for new alarms. */
    fun defaultVibrate(): Boolean = dataStore.getBoolean(KEY_DEFAULT_VIBRATE, DEFAULT_VIBRATE)

    /** Suspend read of the default vibrate flag. */
    suspend fun defaultVibrateAwait(): Boolean = dataStore.getBooleanAwait(KEY_DEFAULT_VIBRATE, DEFAULT_VIBRATE)

    /** Reactive stream of the default vibrate flag. */
    fun defaultVibrateFlow(): Flow<Boolean> = dataStore.booleanFlow(KEY_DEFAULT_VIBRATE, DEFAULT_VIBRATE)

    /** Persist the default vibrate flag for new alarms. */
    suspend fun setDefaultVibrate(vibrate: Boolean) {
        dataStore.setBoolean(KEY_DEFAULT_VIBRATE, vibrate)
    }

    /** Default snooze length in minutes, clamped to [MIN_SNOOZE_MINUTES]..[MAX_SNOOZE_MINUTES]. */
    fun defaultSnoozeMinutes(): Int = sanitizeSnoozeMinutes(dataStore.getLong(KEY_DEFAULT_SNOOZE))

    /** Suspend read of the default snooze length in minutes. */
    suspend fun defaultSnoozeMinutesAwait(): Int = sanitizeSnoozeMinutes(dataStore.getLongAwait(KEY_DEFAULT_SNOOZE))

    /** Reactive stream of the default snooze length in minutes. */
    fun defaultSnoozeMinutesFlow(): Flow<Int> =
        dataStore
            .longFlow(KEY_DEFAULT_SNOOZE, DEFAULT_SNOOZE_MINUTES.toLong())
            .map { sanitizeSnoozeMinutes(it) }

    /** Persist the default snooze length in minutes. */
    suspend fun setDefaultSnoozeMinutes(minutes: Int) {
        dataStore.setLong(
            KEY_DEFAULT_SNOOZE,
            minutes.coerceIn(MIN_SNOOZE_MINUTES, MAX_SNOOZE_MINUTES).toLong(),
        )
    }

    /** Default gradual volume ramp duration in seconds, clamped to 0..[MAX_GRADUAL_SECONDS]. */
    fun defaultGradualVolumeSeconds(): Int = sanitizeGradualSeconds(dataStore.getLong(KEY_DEFAULT_GRADUAL))

    /** Suspend read of the default gradual volume ramp duration in seconds. */
    suspend fun defaultGradualVolumeSecondsAwait(): Int =
        sanitizeGradualSeconds(dataStore.getLongAwait(KEY_DEFAULT_GRADUAL))

    /** Reactive stream of the default gradual volume ramp duration in seconds. */
    fun defaultGradualVolumeSecondsFlow(): Flow<Int> =
        dataStore
            .longFlow(KEY_DEFAULT_GRADUAL, DEFAULT_GRADUAL_SECONDS.toLong())
            .map { sanitizeGradualSeconds(it) }

    /** Persist the default gradual volume ramp duration in seconds. */
    suspend fun setDefaultGradualVolumeSeconds(seconds: Int) {
        dataStore.setLong(
            KEY_DEFAULT_GRADUAL,
            seconds.coerceIn(0, MAX_GRADUAL_SECONDS).toLong(),
        )
    }

    /** Process-wide [ClockPrefs] factory and documented defaults / key constants. */
    companion object {
        const val KEY_DEFAULT_RINGTONE = "alarm_default_ringtone"
        const val KEY_DEFAULT_VIBRATE = "alarm_default_vibrate"
        const val KEY_DEFAULT_SNOOZE = "alarm_default_snooze"
        const val KEY_DEFAULT_GRADUAL = "alarm_default_gradual"

        const val DEFAULT_VIBRATE = true
        const val DEFAULT_SNOOZE_MINUTES = 5
        const val MIN_SNOOZE_MINUTES = 1
        const val MAX_SNOOZE_MINUTES = 60
        const val DEFAULT_GRADUAL_SECONDS = 0
        const val MAX_GRADUAL_SECONDS = 60

        /** Clamp a persisted snooze length to a safe positive range, falling back on null/corrupt values. */
        fun sanitizeSnoozeMinutes(raw: Long?): Int {
            if (raw == null || raw < MIN_SNOOZE_MINUTES) return DEFAULT_SNOOZE_MINUTES
            return raw.coerceAtMost(MAX_SNOOZE_MINUTES.toLong()).toInt()
        }

        /** Clamp a persisted gradual-volume ramp duration to 0..[MAX_GRADUAL_SECONDS]. */
        fun sanitizeGradualSeconds(raw: Long?): Int {
            if (raw == null || raw < 0L) return DEFAULT_GRADUAL_SECONDS
            return raw.coerceAtMost(MAX_GRADUAL_SECONDS.toLong()).toInt()
        }

        /** Parse persisted comma-separated stopwatch lap milliseconds, dropping corrupt tokens. */
        fun parseStopwatchLapsMs(raw: String?): List<Long> =
            raw
                ?.takeIf { it.isNotEmpty() }
                ?.split(",")
                ?.mapNotNull { token -> token.trim().toLongOrNull()?.takeIf { it >= 0L } }
                .orEmpty()

        /** Clamp a persisted stopwatch total to non-negative milliseconds. */
        fun sanitizeNonNegativeMillis(raw: Long?): Long = (raw ?: 0L).coerceAtLeast(0L)

        /** Obtain [ClockPrefs] for [context]. */
        fun get(context: Context): ClockPrefs = ClockPrefs(DataStoreUtils.getInstance(context))

        /** Wrap an explicit [DataStoreUtils] instance (used by screens and tests). */
        fun from(dataStore: DataStoreUtils): ClockPrefs = ClockPrefs(dataStore)
    }
}
