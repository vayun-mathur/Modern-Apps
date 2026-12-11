package com.vayunmathur.library.util

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.sdk.games.AchievementDefinition
import com.vayunmathur.sdk.games.AchievementProgress
import com.vayunmathur.sdk.games.AchievementTier
import com.vayunmathur.sdk.games.GameHubClient
import com.vayunmathur.sdk.games.GameMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Bridges legacy [AchievementsManager] into [GameHubClient].
 * Push+Cache: games remain source of truth, hub mirrors via Room.
 * No leaderboards — only achievements + registration + sessions handled elsewhere.
 */
object GameHubReporter {

    private const val TAG = "GameHubReporter"
    private const val XP_MASTER = 100
    private const val XP_MAJOR = 50
    private const val XP_BASE = 25

    fun bind(
        ignored: Context,
        gameId: String,
        legacyManager: AchievementsManager,
        hubClient: GameHubClient,
        gameMetadata: GameMetadata = GameMetadata(
            gameId,
            displayName = gameId.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase() else it.toString()
            }
        )
    ): ReporterHandle {
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        launchInitialSync(scope, gameId, legacyManager, hubClient, gameMetadata)
        launchUnlockMirror(scope, gameId, legacyManager, hubClient)
        launchProgressMirror(scope, gameId, legacyManager, hubClient)
        return ReporterHandle(job)
    }

    private fun launchInitialSync(
        scope: CoroutineScope,
        gameId: String,
        legacyManager: AchievementsManager,
        hubClient: GameHubClient,
        gameMetadata: GameMetadata,
    ) {
        scope.launch {
            try {
                hubClient.registerGame(gameMetadata)
                val defs = legacyManager.achievements.map { legacy ->
                    AchievementDefinition(
                        id = legacy.id,
                        name = legacy.name,
                        description = legacy.description,
                        xpReward = xpForAchievement(legacy.id),
                        targetProgress = legacy.targetProgress.coerceAtLeast(1),
                        isSecret = legacy.isSecret,
                        tier = tierForAchievement(legacy.id)
                    )
                }
                hubClient.registerAchievements(defs)

                val statuses = readInitialStatuses(gameId, legacyManager)
                val progressList = toProgressList(statuses)
                if (progressList.isNotEmpty()) hubClient.syncAchievementProgress(progressList)
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.debug(TAG, "Initial game hub sync failed for $gameId", expected)
            }
        }
    }

    private suspend fun readInitialStatuses(
        gameId: String,
        legacyManager: AchievementsManager,
    ): List<AchievementStatus> = try {
        legacyManager.getAchievementStatuses().first()
    } catch (e: CancellationException) {
        throw e
    } catch (expected: Exception) {
        Log.debug(TAG, "Failed to read initial achievement statuses for $gameId", expected)
        emptyList()
    }

    private fun launchUnlockMirror(
        scope: CoroutineScope,
        gameId: String,
        legacyManager: AchievementsManager,
        hubClient: GameHubClient,
    ) {
        scope.launch {
            try {
                legacyManager.newAchievement.collectLatest { achievement ->
                    if (achievement != null) hubClient.unlockAchievement(achievement.id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.debug(TAG, "Achievement unlock forwarding failed for $gameId", expected)
            }
        }
    }

    private fun launchProgressMirror(
        scope: CoroutineScope,
        gameId: String,
        legacyManager: AchievementsManager,
        hubClient: GameHubClient,
    ) {
        scope.launch {
            try {
                legacyManager.getAchievementStatuses().collectLatest { statuses ->
                    hubClient.syncAchievementProgress(toProgressList(statuses))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.debug(TAG, "Achievement progress sync failed for $gameId", expected)
            }
        }
    }

    private fun toProgressList(statuses: List<AchievementStatus>): List<AchievementProgress> =
        statuses.map { s ->
            AchievementProgress(
                achievementId = s.achievement.id,
                progress = s.progress,
                isUnlocked = s.isUnlocked,
                unlockedAt = if (s.isUnlocked) System.currentTimeMillis() else null
            )
        }

    /** Handle to a running reporter binding; [cancel] stops its mirroring job. */
    class ReporterHandle(private val job: Job) {
        fun cancel() { job.cancel() }
    }

    private fun xpForAchievement(id: String): Int = when {
        "win_50" in id || "master" in id -> XP_MASTER
        "win_10" in id || "enthusiast" in id || "100" in id || "500" in id -> XP_MAJOR
        "first_win" in id || "first_mate" in id || "level_1_done" in id -> XP_MAJOR
        else -> XP_BASE
    }

    private fun tierForAchievement(id: String): AchievementTier = when {
        "win_50" in id || "master" in id || "level_500" in id -> AchievementTier.PLATINUM
        "win_10" in id || "win_vs_ai_hard" in id || "level_100" in id -> AchievementTier.GOLD
        id.startsWith("win_") || "first" in id || "level_1_done" in id -> AchievementTier.SILVER
        else -> AchievementTier.BRONZE
    }
}

/** Reports game-session start/stop to the game hub for one client. */
class GameHubSessionReporter(private val client: GameHubClient) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionMutex = Mutex()
    private var currentSessionId: String? = null

    fun start() {
        scope.launch {
            sessionMutex.withLock {
                try {
                    if (currentSessionId == null) currentSessionId = client.startSession()
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.debug(TAG, "Failed to start game hub session", expected)
                }
            }
        }
    }

    fun end() {
        scope.launch {
            sessionMutex.withLock {
                val sid = currentSessionId ?: return@withLock
                currentSessionId = null
                try {
                    client.endSession(sid)
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.debug(TAG, "Failed to end game hub session", expected)
                }
            }
        }
    }

    /** Cancels pending session-reporting work when the caller is torn down. */
    fun close() {
        scope.cancel()
    }

    private companion object {
        const val TAG = "GameHubSessionReporter"
    }
}
