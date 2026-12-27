package com.vayunmathur.games.kart.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private const val TAG = "KartDataStore"

private val Context.dataStore by preferencesDataStore(
    name = "settings",
    corruptionHandler =
        ReplaceFileCorruptionHandler { ex ->
            Log.error(TAG, "Kart settings DataStore corrupted; resetting to defaults", ex)
            emptyPreferences()
        },
)

/**
 * Everything the game remembers.
 *
 * Persists selected cup, track index within the cup, speed class (50cc / 100cc / 150cc),
 * and lifetime counters (`racesWon`, `bestLapMs`). Recovers from file corruption or I/O
 * errors with documented defaults.
 */
class KartDataStore(
    private val context: Context,
) {
    private val safeData: Flow<Preferences> =
        context.dataStore.data.catch { error ->
            if (error is CancellationException) throw error
            if (error is IOException) {
                Log.error(TAG, "Could not read Kart settings DataStore; falling back to defaults", error)
                emit(emptyPreferences())
            } else {
                throw error
            }
        }

    val currentCup: Flow<Int> = safeData.map { (it[CUP_KEY] ?: DEFAULT_CUP).coerceAtLeast(0) }

    /** Selected track index (`0..3`) inside the current cup. */
    val selectedTrack: Flow<Int> =
        safeData.map { (it[TRACK_KEY] ?: DEFAULT_TRACK).coerceIn(0, MAX_TRACK_INDEX) }

    /** Selected engine speed class (`50cc` / `100cc` / `150cc`). */
    val speedClass: Flow<SpeedClass> =
        safeData.map { SpeedClass.fromId(it[SPEED_CLASS_KEY] ?: SpeedClass.CC_100.id) }

    /** Lifetime race wins, banked by [recordRaceResult] when a native race finishes. */
    val racesWon: Flow<Int> = safeData.map { (it[RACES_WON_KEY] ?: DEFAULT_RACES_WON).coerceAtLeast(0) }

    /** Best lap in milliseconds; zero means no lap has been timed yet. */
    val bestLapMs: Flow<Long> = safeData.map { (it[BEST_LAP_KEY] ?: DEFAULT_BEST_LAP_MS).coerceAtLeast(0L) }

    /** Moves to [cup] without touching the lifetime counters. */
    suspend fun saveCup(cup: Int) {
        val sanitizedCup = cup.coerceAtLeast(0)
        try {
            context.dataStore.edit { prefs -> prefs[CUP_KEY] = sanitizedCup }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Could not persist current cup", e)
        }
    }

    /** Persists the selected track index (`0..3`) within the active cup. */
    suspend fun saveSelectedTrack(trackIndex: Int) {
        val sanitized = trackIndex.coerceIn(0, MAX_TRACK_INDEX)
        try {
            context.dataStore.edit { prefs -> prefs[TRACK_KEY] = sanitized }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Could not persist selected track", e)
        }
    }

    /** Persists the selected speed class (`50cc` / `100cc` / `150cc`). */
    suspend fun saveSpeedClass(speedClass: SpeedClass) {
        try {
            context.dataStore.edit { prefs -> prefs[SPEED_CLASS_KEY] = speedClass.id }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Could not persist speed class", e)
        }
    }

    /**
     * Bank one finished native race: +1 win when [won], and [bestLapMs] replaces the stored
     * best only when it beats it.
     */
    suspend fun recordRaceResult(
        won: Boolean,
        bestLapMs: Long?,
    ) {
        try {
            context.dataStore.edit { prefs ->
                if (won) {
                    val currentWins = (prefs[RACES_WON_KEY] ?: DEFAULT_RACES_WON).coerceAtLeast(0)
                    prefs[RACES_WON_KEY] = currentWins + 1
                }
                if (bestLapMs != null && bestLapMs > 0L) {
                    val stored = (prefs[BEST_LAP_KEY] ?: DEFAULT_BEST_LAP_MS).coerceAtLeast(0L)
                    if (stored == 0L || bestLapMs < stored) {
                        prefs[BEST_LAP_KEY] = bestLapMs
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Could not persist race result", e)
        }
    }

    private companion object {
        const val DEFAULT_CUP = 0
        const val DEFAULT_TRACK = 0
        const val MAX_TRACK_INDEX = 3
        const val DEFAULT_RACES_WON = 0
        const val DEFAULT_BEST_LAP_MS = 0L

        val CUP_KEY = intPreferencesKey("current_cup")
        val TRACK_KEY = intPreferencesKey("selected_track")
        val SPEED_CLASS_KEY = intPreferencesKey("speed_class")
        val RACES_WON_KEY = intPreferencesKey("races_won")
        val BEST_LAP_KEY = longPreferencesKey("best_lap_ms")
    }
}
