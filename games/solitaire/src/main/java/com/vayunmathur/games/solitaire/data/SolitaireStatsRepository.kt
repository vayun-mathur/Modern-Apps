package com.vayunmathur.games.solitaire.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.GameStatsStore

/** Solitaire's stats record; the shared store's record under its old name. */
typealias GameStats = com.vayunmathur.library.util.GameStats

/**
 * Stores stats per (mode, variant) so difficulty variants are tracked
 * separately, while [getModeStats] aggregates all variants of a mode for the
 * grouped per-mode display. Keys look like `stats_KLONDIKE__DRAW_ONE_RELAXED`;
 * a legacy `stats_KLONDIKE` key (no variant) is still folded into the totals.
 *
 * Storage lives in the shared [GameStatsStore] (`solitaire_stats` file, same keys and JSON as
 * before); this class owns only the mode/variant key mapping and guards against corrupt pref
 * types (`ClassCastException`).
 */
class SolitaireStatsRepository(
    context: Context,
) {
    private val store = GameStatsStore(context, STATS_PREFS_NAME)

    private fun key(
        mode: GameMode,
        variant: String,
    ) = "stats_${mode.name}__$variant"

    private fun modePrefix(mode: GameMode) = "stats_${mode.name}"

    private fun readOrNullSafe(key: String): GameStats? =
        try {
            store.readOrNull(key)
        } catch (e: ClassCastException) {
            Log.status(TAG, "Corrupt stats preference type for key '$key'", e)
            null
        }

    /** Stats for one specific variant of a mode. */
    fun getStats(
        mode: GameMode,
        variant: String,
    ): GameStats = readOrNullSafe(key(mode, variant)) ?: GameStats()

    /** All stat records belonging to [mode] (every variant + any legacy record). */
    private fun modeRecords(mode: GameMode): List<GameStats> {
        val prefix = modePrefix(mode)
        return store
            .keys()
            .filter { it == prefix || it.startsWith("${prefix}__") }
            .mapNotNull { readOrNullSafe(it) }
    }

    /** Aggregated stats for a mode, for the grouped per-mode card. */
    fun getModeStats(mode: GameMode): GameStats = GameStatsStore.aggregate(modeRecords(mode))

    fun recordGamePlayed(
        mode: GameMode,
        variant: String,
    ) {
        try {
            store.recordPlayed(key(mode, variant))
        } catch (e: ClassCastException) {
            Log.status(TAG, "Failed to record game played for ${mode.name}/$variant", e)
        }
    }

    fun recordGameWon(
        mode: GameMode,
        variant: String,
        timeSeconds: Int,
    ) {
        try {
            store.recordWon(key(mode, variant), timeSeconds)
        } catch (e: ClassCastException) {
            Log.status(TAG, "Failed to record game won for ${mode.name}/$variant", e)
        }
    }

    fun recordGameLost(
        mode: GameMode,
        variant: String,
    ) {
        try {
            store.recordLost(key(mode, variant))
        } catch (e: ClassCastException) {
            Log.status(TAG, "Failed to record game lost for ${mode.name}/$variant", e)
        }
    }

    private fun allRecords(): List<GameStats> =
        store.keys().filter { it.startsWith("stats_") }.mapNotNull { readOrNullSafe(it) }

    fun getTotalGamesWon(): Int = allRecords().sumOf { it.gamesWon }

    fun getBestWinStreak(): Int = allRecords().maxOfOrNull { it.bestWinStreak } ?: 0

    private companion object {
        const val TAG = "SolitaireStatsRepo"
        const val STATS_PREFS_NAME = "solitaire_stats"
    }
}
