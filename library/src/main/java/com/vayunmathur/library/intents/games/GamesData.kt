package com.vayunmathur.library.intents.games

import kotlinx.serialization.Serializable

/** Max recent achievements in one summary (provider-enforced). */
const val MAX_RECENT_ACHIEVEMENTS = 5

/** One recently unlocked achievement: game + achievement names only, no progress dumps. */
@Serializable
data class RecentAchievementData(
    val game: String,
    val achievement: String,
    val earnedMillis: Long,
)

/**
 * Games Hub aggregates for `games_get_achievements_summary`: level/XP,
 * streak and unlock counts plus at most [MAX_RECENT_ACHIEVEMENTS] recent
 * unlocks. Aggregates only — no per-game achievement or session dumps.
 */
@Serializable
data class AchievementSummaryData(
    val level: Int,
    val title: String,
    val xp: Int,
    val xpToNextLevel: Int,
    val unlockedCount: Int,
    val totalCount: Int,
    val streakDays: Int,
    val longestStreakDays: Int,
    val recent: List<RecentAchievementData>,
)
