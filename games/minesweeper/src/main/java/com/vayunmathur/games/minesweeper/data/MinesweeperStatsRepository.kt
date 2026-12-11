package com.vayunmathur.games.minesweeper.data

import android.content.Context
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.GameStatsStore

/** Minesweeper's stats record; the shared store's record under its old name. */
typealias GameStats = com.vayunmathur.library.util.GameStats

/**
 * Played/won/streak/best-time records, kept per field size and mine density.
 *
 * Records are keyed by variant rather than rolled into one number because a best time only means
 * something next to the field it was set on. The home screen wants a single figure per size, so
 * [getSizeStats] aggregates by key rather than keeping a second denormalised record that could drift.
 *
 * Storage lives in the shared [GameStatsStore] (`minesweeper_stats` file, same keys and JSON as
 * before); this class owns only the size/difficulty key mapping and recovers from corrupted entries.
 */
class MinesweeperStatsRepository(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val store by lazy { GameStatsStore(appContext, PREFS_NAME) }
    private val prefs by lazy { appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    /** Touches the backing preferences file so initial disk loading can happen off the main thread. */
    fun warmUp() {
        store
    }

    private fun key(
        size: BoardSize,
        difficulty: Difficulty,
    ) = "stats_${size.name}__${difficulty.name}"

    fun getStats(
        size: BoardSize,
        difficulty: Difficulty,
    ): GameStats {
        val k = key(size, difficulty)
        return readSafe(k) ?: GameStats()
    }

    /** Every density's record for [size], summed for played/won and best-of for the rest. */
    fun getSizeStats(size: BoardSize): GameStats =
        GameStatsStore.aggregate(Difficulty.entries.mapNotNull { readSafe(key(size, it)) })

    /**
     * Counted on the first reveal rather than when the field is dealt, so backing straight out of a
     * board you never touched does not show up as a played game.
     */
    fun recordGamePlayed(
        size: BoardSize,
        difficulty: Difficulty,
    ) {
        val k = key(size, difficulty)
        writeSafe(k) { store.recordPlayed(k) }
    }

    fun recordGameWon(
        size: BoardSize,
        difficulty: Difficulty,
        timeSeconds: Int,
    ) {
        val k = key(size, difficulty)
        writeSafe(k) { store.recordWon(k, timeSeconds) }
    }

    fun recordGameLost(
        size: BoardSize,
        difficulty: Difficulty,
    ) {
        val k = key(size, difficulty)
        writeSafe(k) { store.recordLost(k) }
    }

    fun getTotalGamesWon(): Int =
        BoardSize.entries.sumOf { size -> Difficulty.entries.sumOf { getStats(size, it).gamesWon } }

    fun getBestWinStreak(): Int = BoardSize.entries.maxOfOrNull { getSizeStats(it).bestWinStreak } ?: 0

    private fun readSafe(k: String): GameStats? =
        try {
            store.readOrNull(k)
        } catch (e: ClassCastException) {
            Log.error(TAG, "Corrupted stats preference type for $k; resetting", e)
            prefs.edit { remove(k) }
            null
        }

    private fun writeSafe(
        k: String,
        action: () -> Unit,
    ) {
        try {
            action()
        } catch (e: ClassCastException) {
            Log.error(TAG, "Corrupted stats preference type for $k on write; resetting and retrying", e)
            prefs.edit { remove(k) }
            action()
        }
    }

    /** Storage constants for [MinesweeperStatsRepository]. */
    companion object {
        private const val TAG = "MinesweeperStatsRepository"
        const val PREFS_NAME = "minesweeper_stats"
    }
}
