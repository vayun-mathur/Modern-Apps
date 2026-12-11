package com.vayunmathur.games.wordmaker.platform

import android.content.Context
import com.vayunmathur.games.wordmaker.data.LevelDataStore
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AchievementsManager
import com.vayunmathur.library.util.DailyChallengeStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Unlocks Word Maker achievements from level progress, bonus words, and daily streaks. */
class WordMakerAchievementsManager(
    context: Context,
    json: String,
    private val levelDataStore: LevelDataStore,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AchievementsManager(context, json) {
    private val dailyStore = DailyChallengeStore(context, "wordmaker_daily")

    private val exceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            Log.error(TAG, "Failed to check existing achievements", throwable)
        }

    private val checkScope = CoroutineScope(SupervisorJob() + ioDispatcher + exceptionHandler)
    private var checkJob: Job? = null

    override fun checkExistingAchievements() {
        checkJob?.cancel()
        checkJob =
            checkScope.launch {
                val currentLevel = levelDataStore.currentLevel.first()
                if (currentLevel > 1) onAchievementUnlocked("level_1_done")

                onProgressUpdated("manual_levels_done", currentLevel - 1)
                onProgressUpdated("level_50", currentLevel)
                onProgressUpdated("level_100", currentLevel)
                onProgressUpdated("level_500", currentLevel)

                val totalBonus = levelDataStore.totalBonusWords.first()
                onProgressUpdated("bonus_hunter", totalBonus)

                val bestStreak = dailyStore.bestStreak()
                if (bestStreak > 0) {
                    onAchievementUnlocked("first_daily")
                    onProgressUpdated("daily_streak_7", bestStreak.toInt())
                    onProgressUpdated("daily_streak_30", bestStreak.toInt())
                }
            }
    }

    /** Cancels pending progress checks and closes the underlying achievement worker scope. */
    fun closeAll() {
        checkScope.cancel()
        close()
    }

    private companion object {
        const val TAG = "WordMakerAchievements"
    }
}
