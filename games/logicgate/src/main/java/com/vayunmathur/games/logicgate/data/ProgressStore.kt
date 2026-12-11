package com.vayunmathur.games.logicgate.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.LevelStatsRepository

/**
 * Which levels are solved and at what best NAND cost (lower wins), plus which level briefs the
 * player has already seen. A level is complete exactly when it has a best cost.
 */
class ProgressStore(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val stats by lazy { LevelStatsRepository(appContext, PREFS_NAME) }
    private val ds by lazy { DataStoreUtils.getInstance(appContext) }

    fun bestCosts(): Map<String, Int> =
        try {
            stats.getLevelStats().mapValues { it.value.bestScore }
        } catch (e: ClassCastException) {
            Log.error(TAG, "Corrupted level stats preference type; falling back to empty", e)
            emptyMap()
        }

    fun record(
        levelId: String,
        cost: Int,
    ) {
        try {
            stats.updateBestScore(levelId, cost)
        } catch (e: ClassCastException) {
            Log.error(TAG, "Failed to update corrupted level stats preference", e)
        }
    }

    /** Marks the brief for [levelId] seen; true when this is the first visit. */
    suspend fun markBriefSeen(levelId: String): Boolean = ds.addStringToSetIfAbsent(BRIEFS_KEY, levelId)

    /** Storage names. */
    companion object {
        private const val TAG = "ProgressStore"
        const val PREFS_NAME = "logicgate2_stats"
        private const val BRIEFS_KEY = "logicgate2_briefs_seen"
    }
}
