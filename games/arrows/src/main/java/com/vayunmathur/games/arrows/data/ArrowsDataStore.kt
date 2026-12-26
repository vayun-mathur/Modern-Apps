package com.vayunmathur.games.arrows.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private const val DATA_STORE_TAG = "ArrowsDataStore"

private val Context.dataStore by preferencesDataStore(
    name = "settings",
    corruptionHandler =
        ReplaceFileCorruptionHandler { e ->
            Log.error(DATA_STORE_TAG, "Corrupt arrows preferences; resetting to defaults", e)
            emptyPreferences()
        },
)

/**
 * Everything the game remembers.
 *
 * Casual progress is a single level number plus which arrows have flown and how many hearts are left;
 * advancing clears both, so there is no level list and no way back. Daily progress is kept separately
 * and stamped with the day it belongs to, so yesterday's board can never bleed into today's.
 *
 * Recovers from corrupt preferences files via [ReplaceFileCorruptionHandler] and from transient
 * read/write [IOException]s by falling back to documented defaults and logging via [Log].
 */
class ArrowsDataStore(
    private val context: Context,
) {
    private val prefs: Flow<Preferences> =
        context.dataStore.data.catch { e ->
            if (e is IOException) {
                Log.error(DATA_STORE_TAG, "Failed to read arrows preferences; using defaults", e)
                emit(emptyPreferences())
            } else {
                throw e
            }
        }

    val currentLevel: Flow<Int> = prefs.map { (it[LEVEL_KEY] ?: 1).coerceAtLeast(1) }

    val removedArrows: Flow<Set<Int>> = prefs.map { it[REMOVED_KEY].toIds() }

    val hearts: Flow<Int> = prefs.map { (it[HEARTS_KEY] ?: STARTING_HEARTS).coerceIn(0, STARTING_HEARTS) }

    val gameMode: Flow<GameMode> =
        prefs.map { p ->
            p[GAME_MODE_KEY]?.let { raw -> GameMode.entries.firstOrNull { it.name == raw } }
                ?: GameMode.CASUAL
        }

    /** Whether tapping a blocked arrow should preview why it cannot leave. */
    val showRoutes: Flow<Boolean> = prefs.map { it[SHOW_ROUTES_KEY] ?: true }

    /** Whether the one-time explanation of redirectors has been seen (dismissed or a board cleared). */
    val redirectorHintSeen: Flow<Boolean> =
        prefs.map { it[REDIRECTOR_HINT_SEEN_KEY] ?: false }

    /** Whether the one-time explanation of why a blocked tap costs a heart has been shown. */
    val heartHintSeen: Flow<Boolean> = prefs.map { it[HEART_HINT_SEEN_KEY] ?: false }

    /** Lifetime count of cleared boards, which survives [saveLevel] resetting the current one. */
    val boardsCleared: Flow<Int> = prefs.map { (it[CLEARED_KEY] ?: 0).coerceAtLeast(0) }

    // ---- Daily ----

    val dailyDay: Flow<Long> = prefs.map { it[DAILY_DAY_KEY] ?: NO_DAY }
    val dailyRemoved: Flow<Set<Int>> = prefs.map { it[DAILY_REMOVED_KEY].toIds() }
    val dailyHearts: Flow<Int> =
        prefs.map { (it[DAILY_HEARTS_KEY] ?: STARTING_HEARTS).coerceIn(0, STARTING_HEARTS) }

    suspend fun setGameMode(mode: GameMode) {
        editSafely { it[GAME_MODE_KEY] = mode.name }
    }

    suspend fun setShowRoutes(enabled: Boolean) {
        editSafely { it[SHOW_ROUTES_KEY] = enabled }
    }

    suspend fun markRedirectorHintSeen() {
        editSafely { it[REDIRECTOR_HINT_SEEN_KEY] = true }
    }

    suspend fun markHeartHintSeen() {
        editSafely { it[HEART_HINT_SEEN_KEY] = true }
    }

    /**
     * Moves to [level] and resets the board in the same write.
     *
     * One edit rather than three, so a crash between them cannot leave the previous level's cleared
     * arrows or spent hearts attached to the new board.
     */
    suspend fun saveLevel(level: Int) {
        editSafely { prefs ->
            prefs[LEVEL_KEY] = level.coerceAtLeast(1)
            prefs[REMOVED_KEY] = emptySet()
            prefs[HEARTS_KEY] = STARTING_HEARTS
        }
    }

    /** Puts every arrow back and restores the hearts, for a restart or a failed level. */
    suspend fun resetBoard(daily: Boolean) {
        editSafely { prefs ->
            prefs[if (daily) DAILY_REMOVED_KEY else REMOVED_KEY] = emptySet()
            prefs[if (daily) DAILY_HEARTS_KEY else HEARTS_KEY] = STARTING_HEARTS
        }
    }

    /** Clears every persisted preference key back to its default value. */
    suspend fun clearAll() {
        editSafely { it.clear() }
    }

    /** Records the outcome of a tap: which arrows have gone, and what the hearts stand at. */
    suspend fun saveProgress(
        removed: Set<Int>,
        hearts: Int,
        daily: Boolean,
    ) {
        editSafely { prefs ->
            prefs[if (daily) DAILY_REMOVED_KEY else REMOVED_KEY] =
                removed.mapTo(mutableSetOf()) { it.toString() }
            prefs[if (daily) DAILY_HEARTS_KEY else HEARTS_KEY] = hearts.coerceIn(0, STARTING_HEARTS)
        }
    }

    /**
     * Counts one cleared board, unless [key] was already banked.
     *
     * The check and the bump share one edit, so a won board replaying through a fresh ViewModel
     * after process death — or two collectors firing at once — cannot count it twice. Returns the
     * new total, or null if [key] was already counted (or if persistence failed with an [IOException]).
     *
     * Every banked key is kept, not just the latest: a casual board and today's daily can both
     * sit won at once, and switching back to either replays its clear through the progress
     * collector, so remembering only the most recent key would count the other one again.
     * [BANKED_KEY] is the pre-set store's single key; it still counts as banked and is kept
     * updated so a downgrade keeps its guard for the latest clear.
     */
    suspend fun recordClearedOnce(key: Long): Int? {
        var total: Int? = null
        editSafely { prefs ->
            val banked = prefs[BANKED_KEYS_KEY] ?: emptySet()
            if (key.toString() in banked || prefs[BANKED_KEY] == key) return@editSafely
            val next = (prefs[CLEARED_KEY] ?: 0).coerceAtLeast(0) + 1
            prefs[BANKED_KEYS_KEY] = banked + key.toString()
            prefs[BANKED_KEY] = key
            prefs[CLEARED_KEY] = next
            total = next
        }
        return total
    }

    /**
     * Rolls the daily board over to [day] if it is not already there.
     *
     * Resetting on rollover is what stops yesterday's cleared arrows appearing on today's board. The
     * early return keeps re-entering daily mode from wiping work in progress.
     */
    suspend fun ensureDailyDay(day: Long) {
        editSafely { prefs ->
            if (prefs[DAILY_DAY_KEY] == day) return@editSafely
            prefs[DAILY_DAY_KEY] = day
            prefs[DAILY_REMOVED_KEY] = emptySet()
            prefs[DAILY_HEARTS_KEY] = STARTING_HEARTS
        }
    }

    private suspend inline fun editSafely(crossinline transform: (MutablePreferences) -> Unit) {
        try {
            context.dataStore.edit { transform(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(DATA_STORE_TAG, "Failed to persist arrows preferences", e)
        }
    }

    private companion object {
        val LEVEL_KEY = intPreferencesKey("current_level")

        /** Every clear key already banked; guards the lifetime counter across process death. */
        val BANKED_KEYS_KEY = stringSetPreferencesKey("banked_clears")

        /** The latest banked clear key, kept for stores written before [BANKED_KEYS_KEY]. */
        val BANKED_KEY = longPreferencesKey("last_banked_clear")
        val REMOVED_KEY = stringSetPreferencesKey("removed_arrows")
        val HEARTS_KEY = intPreferencesKey("hearts")
        val GAME_MODE_KEY = stringPreferencesKey("game_mode")
        val SHOW_ROUTES_KEY = booleanPreferencesKey("show_routes")
        val CLEARED_KEY = intPreferencesKey("boards_cleared")
        val REDIRECTOR_HINT_SEEN_KEY = booleanPreferencesKey("redirector_hint_seen")
        val HEART_HINT_SEEN_KEY = booleanPreferencesKey("heart_hint_seen")

        val DAILY_DAY_KEY = longPreferencesKey("daily_day")
        val DAILY_REMOVED_KEY = stringSetPreferencesKey("daily_removed_arrows")
        val DAILY_HEARTS_KEY = intPreferencesKey("daily_hearts")

        /** Sentinel for "no daily played yet"; distinct from epoch day 0, which is a real date. */
        const val NO_DAY = Long.MIN_VALUE
    }
}

/** Arrow ids are stored as strings because DataStore has no int-set type. */
private fun Set<String>?.toIds(): Set<Int> = this?.mapNotNullTo(mutableSetOf()) { it.toIntOrNull() } ?: emptySet()
