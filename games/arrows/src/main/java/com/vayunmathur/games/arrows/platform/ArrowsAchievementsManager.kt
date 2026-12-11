package com.vayunmathur.games.arrows.platform

import android.content.Context
import com.vayunmathur.games.arrows.data.ArrowsDataStore
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AchievementsManager
import com.vayunmathur.library.util.DailyChallengeStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException

/** Reports Arrows achievements and progress to the shared games hub. */
class ArrowsAchievementsManager(
    context: Context,
    json: String,
    private val dataStore: ArrowsDataStore,
    private val dailyStore: DailyChallengeStore,
    private val scope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AchievementsManager(context, json) {
    private val exceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            Log.error(TAG, "Achievement backfill failed", throwable)
        }

    // Lazily owned only when no lifecycle-bound parent scope is supplied (e.g., standalone tests);
    // cancelled cleanly by [shutdown].
    private var ownedScope: CoroutineScope? = null

    private fun backfillScope(): CoroutineScope =
        scope ?: synchronized(this) {
            ownedScope ?: CoroutineScope(SupervisorJob() + ioDispatcher + exceptionHandler).also {
                ownedScope = it
            }
        }

    /**
     * Back-fills from stored progress on launch, so an achievement added in a later release is awarded
     * for work the player has already done rather than only for the next board they clear.
     *
     * The reads are suspending, so this runs on the injected/owned scope rather than blocking the
     * caller or leaking an unmanaged scope. Anything about how a single board was played — whether
     * a heart was lost, whether it had mirrors — is gone once the level advances, so those are
     * unlocked from the clear handler instead.
     */
    override fun checkExistingAchievements() {
        backfillScope().launch(ioDispatcher + exceptionHandler) {
            try {
                val total = dataStore.boardsCleared.first()
                if (total > 0) onAchievementUnlocked("first_board")
                onProgressUpdated("boards_10", total)
                onProgressUpdated("boards_50", total)

                if (dailyStore.lastCompletedDay() != DailyChallengeStore.NO_DAY) {
                    onAchievementUnlocked("first_daily")
                }
                val best = dailyStore.bestStreak().toInt()
                onProgressUpdated("daily_streak_7", best)
                onProgressUpdated("daily_streak_30", best)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.error(TAG, "Failed to back-fill achievements from storage", e)
            }
        }
    }

    /** Cancels any owned backfill scope and the base [AchievementsManager] background scope. */
    fun shutdown() {
        synchronized(this) {
            ownedScope?.cancel()
            ownedScope = null
        }
        close()
    }

    private companion object {
        const val TAG = "ArrowsAchievements"
    }
}
