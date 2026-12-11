package com.vayunmathur.games.pipes.platform

import android.content.Context
import com.vayunmathur.games.pipes.data.CompletedLevelsRepository
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AchievementsManager
import com.vayunmathur.library.util.DailyChallengeStore
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Manages pipes achievements. */
class PipesAchievementsManager(
    context: Context,
    json: String,
    private val repository: CompletedLevelsRepository,
    externalScope: CoroutineScope? = null,
) : AchievementsManager(context, json) {
    private val dailyStore = DailyChallengeStore(context, PipesViewModel.DAILY_KEY_PREFIX)

    private val exceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            Log.error(TAG, "Achievement recheck failed", throwable)
        }

    private val ownedScope: CoroutineScope? =
        if (externalScope == null) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
        } else {
            null
        }

    private val checkScope: CoroutineScope = externalScope ?: checkNotNull(ownedScope)

    override fun checkExistingAchievements() {
        checkScope.launch(Dispatchers.IO + exceptionHandler) {
            val stats = repository.getLevelStats()
            if (stats.isNotEmpty()) {
                onAchievementUnlocked("first_flow")
                onAchievementUnlocked("first_level")
            }
            onProgressUpdated("level_50", stats.size)
            onProgressUpdated("pipes_1000", repository.getTotalPipesPlaced())

            val bestStreak = dailyStore.bestStreak()
            if (bestStreak > 0) {
                onProgressUpdated("daily_streak_7", bestStreak.toInt())
                onProgressUpdated("daily_streak_30", bestStreak.toInt())
            }
        }
    }

    /** Cancels any owned recheck scope and the base [AchievementsManager] scope. */
    fun shutdown() {
        ownedScope?.cancel()
        close()
    }

    private companion object {
        const val TAG = "PipesAchievements"
    }
}
