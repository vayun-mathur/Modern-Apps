package com.vayunmathur.games.hub.viewmodel

import android.app.Application
import android.database.SQLException
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.games.hub.data.GamesHubRepository
import com.vayunmathur.games.hub.data.YuuUiModel
import com.vayunmathur.games.hub.data.dao.AchievementWithProgress
import com.vayunmathur.games.hub.data.entities.ActivityEventEntity
import com.vayunmathur.games.hub.data.entities.DailyStreakEntity
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.data.entities.PlaySessionEntity
import com.vayunmathur.games.hub.data.entities.PlayerProfileEntity
import com.vayunmathur.games.hub.data.entities.YuuFaceConfig
import com.vayunmathur.games.hub.domain.KnownGames
import com.vayunmathur.games.hub.platform.GameLauncher
import com.vayunmathur.games.hub.util.ProfileActions
import com.vayunmathur.games.hub.util.StreakCalculator
import com.vayunmathur.games.hub.util.XpLevelCalculator
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** Immutable value describing cross game stats. */
data class CrossGameStats(
    val totalPlaytimeMs: Long = 0L,
    val totalSessions: Int = 0,
    val totalGames: Int = 0,
    val totalAchievementsUnlocked: Int = 0,
    val totalAchievements: Int = 0,
    val totalXp: Int = 0,
    val level: Int = 1,
    val currentStreak: Int = 0,
    val longestStreak: Int = 0
)

/** View model for the game hub screen: holds UI state and handles its actions. */
class GameHubViewModel(
    application: Application,
    private val repository: GamesHubRepository,
) : AndroidViewModel(application), ProfileActions {

    // Collect Room flows and compute in-memory derivations off the main thread while
    // keeping viewModelScope's lifecycle cancellation.
    private val ioScope: CoroutineScope = viewModelScope + Dispatchers.IO

    private val hasLoadedGames = MutableStateFlow(false)
    private val hasLoadedAllAchievements = MutableStateFlow(false)
    private val hasLoadedProfile = MutableStateFlow(false)
    private val hasLoadedSessions = MutableStateFlow(false)
    private val hasLoadedRecentActivity = MutableStateFlow(false)
    private val _initialInstalledGameIds = MutableStateFlow<Set<String>?>(null)

    /** Installed first-party game ids resolved off-main in parallel with Room startup. */
    val initialInstalledGameIds: StateFlow<Set<String>?> = _initialInstalledGameIds.asStateFlow()

    /**
     * Flips true once the five primary Dashboard Room flows (games, achievements,
     * profile, sessions, and recent activity) have emitted their initial snapshot
     * (even when empty), so `MainRoute.Loading` never resolves to a premature
     * empty state and never waits on redundant aggregate queries, per-game daily
     * streaks, or PackageManager IPC.
     */
    val hasLoaded: StateFlow<Boolean> =
        combine(
            hasLoadedGames,
            hasLoadedAllAchievements,
            hasLoadedProfile,
            hasLoadedSessions,
            hasLoadedRecentActivity,
        ) { games, achievements, profile, sessions, recentActivity ->
            games && achievements && profile && sessions && recentActivity
        }.stateIn(ioScope, SharingStarted.Eagerly, false)

    val gamesFlow: StateFlow<List<HubGameEntity>> =
        repository.games
            .gamesFlow()
            .onEach { hasLoadedGames.value = true }
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val sessionsFlow: StateFlow<List<PlaySessionEntity>> =
        repository.sessions
            .allSessionsFlow()
            .onEach { hasLoadedSessions.value = true }
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allAchievementsFlow: StateFlow<List<AchievementWithProgress>> =
        repository.achievements
            .allWithProgressFlow()
            .onEach { hasLoadedAllAchievements.value = true }
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val totalPlaytimeFromGamesFlow: StateFlow<Long> =
        gamesFlow
            .map { games -> games.sumOf { it.totalPlaytimeMs } }
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val totalPlaytimeSessionsFlow: StateFlow<Long> =
        sessionsFlow
            .map { sessions ->
                sessions.sumOf { session ->
                    if (session.endTime != null) session.durationMs ?: 0L else 0L
                }
            }.stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val totalSessionsFlow: StateFlow<Int> =
        gamesFlow
            .map { games -> games.sumOf { it.totalSessions } }
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), 0)

    val unlockedAchievementsFlow: StateFlow<List<AchievementWithProgress>> =
        allAchievementsFlow
            .map { achievements ->
                achievements
                    .filter { it.isUnlocked }
                    .sortedByDescending { it.unlockedAt }
            }.stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val totalXpFlow: StateFlow<Int> =
        allAchievementsFlow
            .map { achievements ->
                achievements.sumOf { if (it.isUnlocked) it.xpReward else 0 }
            }.stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), 0)

    val levelFlow: StateFlow<Int> =
        totalXpFlow
            .map { XpLevelCalculator.level(it) }
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), 1)

    val xpProgressFlow: StateFlow<Float> =
        totalXpFlow
            .map { XpLevelCalculator.progressToNextLevel(it) }
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), 0f)

    val titleFlow: StateFlow<String> =
        levelFlow
            .map { XpLevelCalculator.title(it) }
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), "Beginner")

    val profileFlow: StateFlow<PlayerProfileEntity?> =
        repository.profile
            .profileFlow()
            .onEach { hasLoadedProfile.value = true }
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), null)

    val yuuListFlow: StateFlow<List<YuuUiModel>> =
        repository.yuus
            .yuusFlow()
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val profileYuuFlow: StateFlow<YuuUiModel?> =
        repository.yuus
            .profileYuuFlow()
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        ioScope.launch {
            try {
                val existing = repository.profile.getProfile()
                if (existing == null) {
                    repository.profile.upsertProfile(PlayerProfileEntity(displayName = "Player"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SQLException) {
                Log.error(TAG, "Initial hub startup profile seed failed", e)
            } catch (e: IllegalStateException) {
                Log.error(TAG, "Initial hub startup profile seed failed", e)
            }
        }
        ioScope.launch {
            val knownPackages = KnownGames.all.associate { it.gameId to it.packageName }
            _initialInstalledGameIds.value = GameLauncher.installedGameIds(getApplication(), knownPackages)
        }
    }

    private fun launchIo(action: String, block: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SQLException) {
                Log.error(TAG, "$action failed", e)
            } catch (e: IllegalStateException) {
                Log.error(TAG, "$action failed", e)
            }
        }
    }

    override fun updateDisplayName(name: String) = launchIo("updateDisplayName") {
        val current = repository.profile.getProfile() ?: PlayerProfileEntity()
        repository.profile.upsertProfile(current.copy(displayName = name))
    }

    override fun updateAvatarSymbol(symbol: String?) = launchIo("updateAvatarSymbol") {
        val current = repository.profile.getProfile() ?: PlayerProfileEntity()
        repository.profile.upsertProfile(current.copy(avatarSymbol = symbol))
    }

    override fun updateProfile(displayName: String?, avatarSymbol: String?) = launchIo("updateProfile") {
        val current = repository.profile.getProfile() ?: PlayerProfileEntity()
        val updatedName = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: current.displayName
        repository.profile.upsertProfile(current.copy(displayName = updatedName, avatarSymbol = avatarSymbol))
    }

    fun createYuu(name: String, config: YuuFaceConfig) = launchIo("createYuu") {
        repository.yuus.createYuu(name, config)
    }

    fun updateYuu(id: Long, name: String, config: YuuFaceConfig) = launchIo("updateYuu") {
        repository.yuus.updateYuu(id, name, config)
    }

    fun duplicateYuu(id: Long) = launchIo("duplicateYuu") {
        repository.yuus.duplicateYuu(id)
    }

    fun deleteYuu(id: Long) = launchIo("deleteYuu") {
        repository.yuus.deleteYuu(id)
    }

    fun setProfileYuu(id: Long) = launchIo("setProfileYuu") {
        repository.yuus.setProfileYuu(id)
    }

    fun clearProfileYuu() = launchIo("clearProfileYuu") {
        repository.yuus.clearProfileYuu()
    }

    override fun updateProfilePose(poseId: String) = launchIo("updateProfilePose") {
        val current = repository.yuus.getProfileYuu() ?: return@launchIo
        repository.yuus.updateYuu(current.id, current.name, current.config.copy(poseId = poseId))
    }

    val streakFlow: StateFlow<StreakCalculator.StreakResult> =
        sessionsFlow
            .map { StreakCalculator.calculate(it) }
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), StreakCalculator.StreakResult(0, 0))

    /** gameId -> (current, longest) daily-puzzle streak, as pushed by each game. */
    val dailyStreaksFlow: StateFlow<Map<String, Pair<Int, Int>>> =
        repository.streaks
            .allStreaksFlow()
            .map { streaks -> streaks.associate { it.gameId to (it.currentStreak to it.longestStreak) } }
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val recentActivityFlow: StateFlow<List<ActivityEventEntity>> =
        repository.activity
            .recentActivityFlow(RECENT_ACTIVITY_LIMIT)
            .onEach { hasLoadedRecentActivity.value = true }
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allActivityFlow: StateFlow<List<ActivityEventEntity>> =
        repository.activity
            .allActivityFlow()
            .stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // Cross-game stats derived in memory from the three primary flows (no extra aggregate queries).
    val crossGameStatsFlow: StateFlow<CrossGameStats> =
        combine(
            gamesFlow,
            sessionsFlow,
            allAchievementsFlow,
        ) { games, sessions, achievements ->
            val fromGames = games.sumOf { it.totalPlaytimeMs }
            val fromSessions =
                sessions.sumOf { session ->
                    if (session.endTime != null) session.durationMs ?: 0L else 0L
                }
            val totalSessions = games.sumOf { it.totalSessions }
            var unlockedCount = 0
            var totalXp = 0
            for (achievement in achievements) {
                if (achievement.isUnlocked) {
                    unlockedCount++
                    totalXp += achievement.xpReward
                }
            }
            val level = XpLevelCalculator.level(totalXp)
            val streak = StreakCalculator.calculate(sessions)
            CrossGameStats(
                totalPlaytimeMs = maxOf(fromGames, fromSessions),
                totalSessions = totalSessions,
                totalGames = games.size,
                totalAchievementsUnlocked = unlockedCount,
                totalAchievements = achievements.size,
                totalXp = totalXp,
                level = level,
                currentStreak = streak.currentStreak,
                longestStreak = streak.longestStreak,
            )
        }.stateIn(ioScope, SharingStarted.WhileSubscribed(5_000), CrossGameStats())

    val crossGameStatsFlowWithDefs: StateFlow<CrossGameStats> = crossGameStatsFlow

    val statsFlow: StateFlow<CrossGameStats> = crossGameStatsFlow

    private val _loadedGameIds = MutableStateFlow<Set<String>>(emptySet())

    /** Game ids whose DAO query has emitted at least once (a null game then means not found). */
    val loadedGameIds: StateFlow<Set<String>> = _loadedGameIds.asStateFlow()

    // Per-game flows
    fun getGameFlow(gameId: String): Flow<HubGameEntity?> = repository.games.gameByIdFlow(gameId)
        .onEach { _loadedGameIds.update { it + gameId } }

    fun getAchievementsForGameFlow(gameId: String): Flow<List<AchievementWithProgress>> =
        repository.achievements.byGameWithProgressFlow(gameId)

    fun getSessionsForGameFlow(gameId: String): Flow<List<PlaySessionEntity>> =
        repository.sessions.sessionsByGameFlow(gameId)

    fun getDailyStreakForGameFlow(gameId: String): Flow<DailyStreakEntity?> =
        repository.streaks.streakByGameFlow(gameId)

    fun getActivityForGameFlow(gameId: String): Flow<List<ActivityEventEntity>> =
        repository.activity.activityByGameFlow(gameId, GAME_ACTIVITY_LIMIT)

    /** Shared constants and helpers for GameHubViewModel. */
    companion object {
        private const val TAG = "GameHubViewModel"
        private const val RECENT_ACTIVITY_LIMIT = 50
        private const val GAME_ACTIVITY_LIMIT = 30
    }
}

/** Creates game hub view model instances. */
class GameHubViewModelFactory(
    private val application: Application,
    private val repository: GamesHubRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(GameHubViewModel::class.java))
        return GameHubViewModel(application, repository) as T
    }
}
