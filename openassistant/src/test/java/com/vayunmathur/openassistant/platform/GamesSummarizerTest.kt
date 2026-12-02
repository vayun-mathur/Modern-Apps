package com.vayunmathur.openassistant.platform

import com.vayunmathur.library.intents.games.AchievementSummaryData
import com.vayunmathur.library.intents.games.RecentAchievementData
import kotlin.test.Test
import kotlin.test.assertTrue

/** Pins the host-side shape of the Games Hub summary. */
class GamesSummarizerTest {

    @Test
    fun summaryShowsAggregatesAndRecent() {
        val text = summarizeAchievementSummary(
            AchievementSummaryData(
                level = 4, title = "Casual Gamer", xp = 350, xpToNextLevel = 150,
                unlockedCount = 12, totalCount = 40, streakDays = 3, longestStreakDays = 7,
                recent = listOf(RecentAchievementData("Chess", "First Win", 1_000L)),
            ),
        )
        assertTrue(text.contains("Level 4"))
        assertTrue(text.contains("350 XP"))
        assertTrue(text.contains("12/40"))
        assertTrue(text.contains("Chess: First Win"))
    }

    @Test
    fun summaryWithoutRecentIsOneLine() {
        val text = summarizeAchievementSummary(
            AchievementSummaryData(1, "Beginner", 0, 100, 0, 10, 0, 0, emptyList()),
        )
        assertTrue(!text.contains("Recent:"))
    }
}
