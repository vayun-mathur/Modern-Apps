package com.vayunmathur.games.hub.intents

import com.vayunmathur.games.hub.data.GamesHubRepository
import com.vayunmathur.games.hub.data.dao.AchievementWithProgress
import com.vayunmathur.games.hub.util.StreakCalculator
import com.vayunmathur.games.hub.util.XpLevelCalculator
import com.vayunmathur.library.intents.games.AchievementSummaryData
import com.vayunmathur.library.intents.games.MAX_RECENT_ACHIEVEMENTS
import com.vayunmathur.library.intents.games.RecentAchievementData
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.coroutines.flow.first
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

private const val GAME_NAME_CHARS = 60
private const val ACHIEVEMENT_NAME_CHARS = 100

/** Intent contract for the Games Hub summary (`games_get_achievements_summary`). */
@OptIn(InternalSerializationApi::class)
class AchievementsSummaryIntent :
    AssistantIntent<Unit, AchievementSummaryData>(
        serializer<Unit>(),
        serializer<AchievementSummaryData>(),
    ) {

    override suspend fun performCalculation(input: Unit): AchievementSummaryData {
        val repo = GamesHubRepository.get(this)
        val totalXp = repo.achievements.totalXpFlow().first()
        val unlocked = repo.achievements.unlockedWithProgressFlow().first()
        val totalCount = repo.achievements.totalDefsCountFlow().first()
        val streak = StreakCalculator.calculate(repo.sessions.allSessionsFlow().first())
        val gameNames = repo.games.getAllGames().associate { it.gameId to it.displayName }
        return buildAchievementSummary(totalXp, unlocked, totalCount, streak, gameNames)
    }
}

/** Pure summary shaping: aggregates + at most [MAX_RECENT_ACHIEVEMENTS] recent unlocks. */
internal fun buildAchievementSummary(
    totalXp: Int,
    unlocked: List<AchievementWithProgress>,
    totalCount: Int,
    streak: StreakCalculator.StreakResult,
    gameNames: Map<String, String>,
): AchievementSummaryData {
    val level = XpLevelCalculator.level(totalXp)
    val recent = unlocked
        .sortedByDescending { it.unlockedAt ?: 0L }
        .take(MAX_RECENT_ACHIEVEMENTS)
        .map {
            RecentAchievementData(
                game = (gameNames[it.gameId] ?: it.gameId).take(GAME_NAME_CHARS),
                achievement = it.name.take(ACHIEVEMENT_NAME_CHARS),
                earnedMillis = it.unlockedAt ?: 0L,
            )
        }
    return AchievementSummaryData(
        level = level,
        title = XpLevelCalculator.title(level),
        xp = totalXp,
        xpToNextLevel = XpLevelCalculator.xpToNextLevel(totalXp),
        unlockedCount = unlocked.size,
        totalCount = totalCount,
        streakDays = streak.currentStreak,
        longestStreakDays = streak.longestStreak,
        recent = recent,
    )
}
