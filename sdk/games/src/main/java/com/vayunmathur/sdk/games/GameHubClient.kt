@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.sdk.games

import android.content.ContentValues
import android.content.Context
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.uuid.Uuid

private const val TAG = "GameHubClient"

/**
 * Client SDK for games to report into the GameHub hub app.
 * No leaderboards — only game registration, achievements, and sessions.
 *
 * All operations are fail-soft: if the hub is not installed, calls are no-ops.
 * Games remain source of truth (Push + Cache model); hub mirrors via Room.
 */
class GameHubClient(
    private val context: Context,
    private val gameId: String,
) {
    private val appContext = context.applicationContext

    fun isHubInstalled(): Boolean =
        try {
            appContext.packageManager.getPackageInfo(GameHubContract.HUB_PACKAGE, 0)
            true
        } catch (_: Exception) {
            try {
                appContext.packageManager.getPackageInfo(GameHubContract.LEGACY_HUB_PACKAGE, 0)
                true
            } catch (_: Exception) {
                false
            }
        }

    suspend fun registerGame(metadata: GameMetadata): Boolean =
        withContext(Dispatchers.IO) {
            if (!isHubInstalled()) return@withContext false
            val resolver = appContext.contentResolver
            val uri = GameHubContract.buildGameUri(metadata.gameId)
            val pkgName = appContext.packageName
            val now = System.currentTimeMillis()
            val values =
                ContentValues().apply {
                    put(GameHubContract.Games.GAME_ID, metadata.gameId)
                    put(GameHubContract.Games.PACKAGE_NAME, pkgName)
                    put(GameHubContract.Games.DISPLAY_NAME, metadata.displayName)
                    put(GameHubContract.Games.DESCRIPTION, metadata.description)
                    put(GameHubContract.Games.VERSION_NAME, metadata.versionName)
                    put(GameHubContract.Games.VERSION_CODE, metadata.versionCode)
                    put(GameHubContract.Games.REGISTERED_AT, now)
                    put(GameHubContract.Games.LAST_SEEN_AT, now)
                }
            try {
                resolver.insert(uri, values) != null
            } catch (_: Exception) {
                false
            }
        }

    suspend fun registerAchievements(achievements: List<AchievementDefinition>) =
        withContext(Dispatchers.IO) {
            if (!isHubInstalled()) return@withContext
            if (achievements.isEmpty()) return@withContext
            val resolver = appContext.contentResolver
            val uri = GameHubContract.buildAchievementDefsUri(gameId)
            for (def in achievements) {
                val values =
                    ContentValues().apply {
                        put(GameHubContract.AchievementDefs.GAME_ID, gameId)
                        put(GameHubContract.AchievementDefs.ACHIEVEMENT_ID, def.id)
                        put(GameHubContract.AchievementDefs.NAME, def.name)
                        put(GameHubContract.AchievementDefs.DESCRIPTION, def.description)
                        put(GameHubContract.AchievementDefs.XP_REWARD, def.xpReward)
                        put(GameHubContract.AchievementDefs.TARGET_PROGRESS, def.targetProgress)
                        put(GameHubContract.AchievementDefs.IS_SECRET, if (def.isSecret) 1 else 0)
                        put(GameHubContract.AchievementDefs.TIER, def.tier.name)
                        put(GameHubContract.AchievementDefs.ICON_RES_NAME, def.iconResName)
                    }
                try {
                    resolver.insert(uri, values)
                } catch (e: Exception) {
                    Log.error(TAG, "registerAchievements insert ${def.id} failed", e)
                }
            }
        }

    suspend fun syncAchievementProgress(statuses: List<AchievementProgress>) =
        withContext(Dispatchers.IO) {
            if (!isHubInstalled()) return@withContext
            if (statuses.isEmpty()) return@withContext
            val resolver = appContext.contentResolver
            val uri = GameHubContract.buildAchievementProgressUri(gameId)
            val now = System.currentTimeMillis()
            for (s in statuses) {
                val values =
                    ContentValues().apply {
                        put(GameHubContract.AchievementProgressCols.GAME_ID, gameId)
                        put(GameHubContract.AchievementProgressCols.ACHIEVEMENT_ID, s.achievementId)
                        put(GameHubContract.AchievementProgressCols.PROGRESS, s.progress)
                        put(GameHubContract.AchievementProgressCols.IS_UNLOCKED, if (s.isUnlocked) 1 else 0)
                        put(GameHubContract.AchievementProgressCols.UNLOCKED_AT, s.unlockedAt)
                        put(GameHubContract.AchievementProgressCols.LAST_UPDATED, now)
                    }
                try {
                    resolver.insert(uri, values)
                } catch (e: Exception) {
                    Log.error(TAG, "syncAchievementProgress insert ${s.achievementId} failed", e)
                }
            }
        }

    suspend fun unlockAchievement(achievementId: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!isHubInstalled()) return@withContext false
            val resolver = appContext.contentResolver
            val uri = GameHubContract.buildAchievementProgressItemUri(gameId, achievementId)
            val values =
                ContentValues().apply {
                    put(GameHubContract.AchievementProgressCols.GAME_ID, gameId)
                    put(GameHubContract.AchievementProgressCols.ACHIEVEMENT_ID, achievementId)
                    put(GameHubContract.AchievementProgressCols.PROGRESS, 1)
                    put(GameHubContract.AchievementProgressCols.IS_UNLOCKED, 1)
                    put(GameHubContract.AchievementProgressCols.UNLOCKED_AT, System.currentTimeMillis())
                    put(GameHubContract.AchievementProgressCols.LAST_UPDATED, System.currentTimeMillis())
                }
            try {
                val inserted = resolver.insert(uri, values) != null
                if (!inserted) resolver.update(uri, values, null, null) > 0 else inserted
            } catch (_: Exception) {
                false
            }
        }

    suspend fun reportProgress(
        achievementId: String,
        progress: Int,
    ): Boolean =
        withContext(Dispatchers.IO) {
            if (!isHubInstalled()) return@withContext false
            val resolver = appContext.contentResolver
            val uri = GameHubContract.buildAchievementProgressItemUri(gameId, achievementId)
            val now = System.currentTimeMillis()
            val values =
                ContentValues().apply {
                    put(GameHubContract.AchievementProgressCols.GAME_ID, gameId)
                    put(GameHubContract.AchievementProgressCols.ACHIEVEMENT_ID, achievementId)
                    put(GameHubContract.AchievementProgressCols.PROGRESS, progress)
                    put(GameHubContract.AchievementProgressCols.LAST_UPDATED, now)
                }
            try {
                val inserted = resolver.insert(uri, values) != null
                if (!inserted) {
                    val updateValues =
                        ContentValues().apply {
                            put(GameHubContract.AchievementProgressCols.PROGRESS, progress)
                            put(GameHubContract.AchievementProgressCols.LAST_UPDATED, now)
                        }
                    resolver.update(uri, updateValues, null, null) > 0
                } else {
                    inserted
                }
            } catch (_: Exception) {
                false
            }
        }

    suspend fun incrementProgress(
        achievementId: String,
        delta: Int,
    ): Boolean =
        withContext(Dispatchers.IO) {
            if (!isHubInstalled()) return@withContext false
            val resolver = appContext.contentResolver
            val queryUri = GameHubContract.buildAchievementProgressItemUri(gameId, achievementId)
            var currentProgress = 0
            try {
                resolver.query(queryUri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(GameHubContract.AchievementProgressCols.PROGRESS)
                        if (idx >= 0) currentProgress = cursor.getInt(idx)
                    }
                }
            } catch (e: Exception) {
                Log.error(TAG, "incrementProgress query $achievementId failed", e)
            }
            reportProgress(achievementId, currentProgress + delta)
        }

    suspend fun startSession(): String? =
        withContext(Dispatchers.IO) {
            if (!isHubInstalled()) return@withContext null
            val sessionId = Uuid.random().toString()
            val resolver = appContext.contentResolver
            val uri = GameHubContract.buildSessionItemUri(gameId, sessionId)
            val values =
                ContentValues().apply {
                    put(GameHubContract.Sessions.GAME_ID, gameId)
                    put(GameHubContract.Sessions.SESSION_ID, sessionId)
                    put(GameHubContract.Sessions.START_TIME, System.currentTimeMillis())
                }
            try {
                val result = resolver.insert(uri, values)
                if (result != null) sessionId else null
            } catch (_: Exception) {
                null
            }
        }

    suspend fun endSession(sessionId: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!isHubInstalled()) return@withContext false
            val resolver = appContext.contentResolver
            val uri = GameHubContract.buildSessionItemUri(gameId, sessionId)
            val now = System.currentTimeMillis()
            val values =
                ContentValues().apply {
                    put(GameHubContract.Sessions.END_TIME, now)
                }
            try {
                resolver.update(uri, values, null, null) > 0
            } catch (_: Exception) {
                false
            }
        }

    /** Pushes the game's current daily-puzzle streak. Fail-soft, like every other call here. */
    suspend fun reportDailyStreak(streak: DailyStreak): Boolean =
        withContext(Dispatchers.IO) {
            if (!isHubInstalled()) return@withContext false
            val resolver = appContext.contentResolver
            val uri = GameHubContract.buildStreakUri(gameId)
            val values =
                ContentValues().apply {
                    put(GameHubContract.Streaks.GAME_ID, gameId)
                    put(GameHubContract.Streaks.CURRENT_STREAK, streak.currentStreak)
                    put(GameHubContract.Streaks.LONGEST_STREAK, streak.longestStreak)
                    put(GameHubContract.Streaks.LAST_COMPLETED_DAY, streak.lastCompletedDay)
                    put(GameHubContract.Streaks.LAST_UPDATED, System.currentTimeMillis())
                }
            try {
                resolver.insert(uri, values) != null
            } catch (_: Exception) {
                false
            }
        }

    /**
     * Reads the player's active Yuu avatar from Games Hub's read-only provider.
     * Returns null when Games Hub is absent, inaccessible, or has no saved Yuu.
     */
    suspend fun fetchActiveYuu(): YuuProfile? =
        withContext(Dispatchers.IO) {
            if (!isHubInstalled()) return@withContext null
            val resolver = appContext.contentResolver
            val uri = GameHubContract.buildActiveYuuUri()
            try {
                resolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (!cursor.moveToFirst()) return@withContext null
                    val idIdx = cursor.getColumnIndex(GameHubContract.Yuu.ID)
                    val nameIdx = cursor.getColumnIndex(GameHubContract.Yuu.NAME)
                    val configIdx = cursor.getColumnIndex(GameHubContract.Yuu.CONFIG_JSON)
                    val profileIdx = cursor.getColumnIndex(GameHubContract.Yuu.IS_PROFILE)
                    YuuProfile(
                        id = if (idIdx >= 0) cursor.getLong(idIdx) else 0L,
                        name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else "",
                        configJson = if (configIdx >= 0) cursor.getString(configIdx).orEmpty() else "",
                        isProfile = if (profileIdx >= 0) cursor.getInt(profileIdx) == 1 else true,
                    )
                }
            } catch (e: SecurityException) {
                Log.error(TAG, "fetchActiveYuu permission denied", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.error(TAG, "fetchActiveYuu query failed", e)
                null
            } catch (e: IllegalStateException) {
                Log.error(TAG, "fetchActiveYuu provider unavailable", e)
                null
            }
        }

    @Deprecated("Leaderboards removed - no-op")
    suspend fun reportScore(
        @Suppress("UNUSED_PARAMETER") category: String,
        @Suppress("UNUSED_PARAMETER") score: Long,
    ) {
        // No-op: leaderboards removed for now.
    }
}
