package com.vayunmathur.games.hub.intents

import com.vayunmathur.games.hub.data.dao.AchievementWithProgress
import com.vayunmathur.games.hub.util.StreakCalculator
import com.vayunmathur.library.intents.games.MAX_RECENT_ACHIEVEMENTS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pins the hub summary caps: aggregates only, recent unlocks capped at 5. */
class AchievementsSummaryIntentTest {

    private fun unlocked(gameId: String, name: String, at: Long) = AchievementWithProgress(
        gameId = gameId, achievementId = "a-$at", name = name, description = "",
        xpReward = 25, targetProgress = 1, isSecret = false, tier = "BRONZE",
        iconResName = null, progress = 1, isUnlocked = true, unlockedAt = at,
    )

    @Test
    fun summaryIsAggregatesWithRecentCappedAtFive() {
        val unlocked = (1L..9L).map { unlocked("chess", "Win $it", at = it * 1_000L) }
        val summary = buildAchievementSummary(
            totalXp = 350, unlocked = unlocked, totalCount = 40,
            streak = StreakCalculator.StreakResult(currentStreak = 3, longestStreak = 7),
            gameNames = mapOf("chess" to "Chess"),
        )
        assertEquals(MAX_RECENT_ACHIEVEMENTS, summary.recent.size)
        assertEquals(5, summary.recent.size)
        assertEquals(9, summary.unlockedCount)
        assertEquals(40, summary.totalCount)
        assertEquals(3, summary.streakDays)
        assertEquals(7, summary.longestStreakDays)
        assertEquals("Chess", summary.recent.first().game)
        // Most recent first.
        assertEquals(9_000L, summary.recent.first().earnedMillis)
        assertTrue(summary.level >= 1)
        assertTrue(summary.xpToNextLevel >= 0)
    }

    @Test
    fun summaryTruncatesNamesAndHandlesEmpty() {
        val summary = buildAchievementSummary(
            totalXp = 0, unlocked = emptyList(), totalCount = 0,
            streak = StreakCalculator.StreakResult(0, 0), gameNames = emptyMap(),
        )
        assertEquals(1, summary.level)
        assertEquals(0, summary.unlockedCount)
        assertTrue(summary.recent.isEmpty())

        val long = buildAchievementSummary(
            totalXp = 10,
            unlocked = listOf(unlocked("g", "N".repeat(150), at = 5L)),
            totalCount = 1, streak = StreakCalculator.StreakResult(0, 0),
            gameNames = mapOf("g" to "G".repeat(100)),
        )
        assertEquals(60, long.recent.first().game.length)
        assertEquals(100, long.recent.first().achievement.length)
    }
}
