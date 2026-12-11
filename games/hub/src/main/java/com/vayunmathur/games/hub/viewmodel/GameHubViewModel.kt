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
import com.vayunmathur.games.hub.data.entities.PlayerProfileEntity
import com.vayunmathur.games.hub.data.entities.PlaySessionEntity
import com.vayunmathur.games.hub.data.entities.YuuFaceConfig
import com.vayunmathur.games.hub.domain.KnownGames
import com.vayunmathur.games.hub.platform.GameLauncher
import com.vayunmathur.games.hub.util.ProfileActions
import com.vayunmathur.games.hub.util.StreakCalculator
import com.vayunmathur.games.hub.util.XpLevelCalculator
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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

    private val _hasLoadedGames = MutableStateFlow(false)
    private val _hasLoadedGamePlaytime = MutableStateFlow(false)
    private val _hasLoadedSessionPlaytime = MutableStateFlow(false)
    private val _hasLoadedTotalSessions = MutableStateFlow(false)
    private val _hasLoadedAllAchievements = MutableStateFlow(false)
    private val _hasLoadedUnlockedAchievements = MutableStateFlow(false)
    private val _hasLoadedTotalXp = MutableStateFlow(false)
    private val _hasLoadedProfile = MutableStateFlow(false)
    private val _hasLoadedSessions = MutableStateFlow(false)
    private val _hasLoadedStreaks = MutableStateFlow(false)
    private val _hasLoadedRecentActivity = MutableStateFlow(false)
    private val _hasLoadedTotalDefs = MutableStateFlow(false)
    private val _hasLoadedInstalledGames = MutableStateFlow(false)
    private val _initialInstalledGameIds = MutableStateFlow<Set<String>?>(null)

    /** Installed game ids resolved during startup before the first screen renders. */
    val initialInstalledGameIds: StateFlow<Set<String>?> = _initialInstalledGameIds.asStateFlow()

    /**
     * Flips true once initial Room queries (games, activity, achievements,
     * sessions, streaks, profile, and totals) and the startup installed-games
     * check have completed (even when empty), so `MainRoute.Loading` never
     * resolves to a premature empty state.
     */
    val hasLoaded: StateFlow<Boolean> =
        combine(
            listOf(
                _hasLoadedGames,
                _hasLoadedGamePlaytime,
                _hasLoadedSessionPlaytime,
                _hasLoadedTotalSessions,
                _hasLoadedAllAchievements,
                _hasLoadedUnlockedAchievements,
                _hasLoadedTotalXp,
                _hasLoadedProfile,
                _hasLoadedSessions,
                _hasLoadedStreaks,
                _hasLoadedRecentActivity,
                _hasLoadedTotalDefs,
                _hasLoadedInstalledGames,
            )
        ) { flags -> flags.all { it } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val gamesFlow: StateFlow<List<HubGameEntity>> =
        repository.games.gamesFlow()
            .onEach { _hasLoadedGames.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val totalPlaytimeFromGamesFlow: StateFlow<Long> =
        repository.games.totalPlaytimeFlow()
            .onEach { _hasLoadedGamePlaytime.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val totalPlaytimeSessionsFlow: StateFlow<Long> =
        repository.sessions.totalPlaytimeSessionsFlow()
            .onEach { _hasLoadedSessionPlaytime.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val totalSessionsFlow: StateFlow<Int> =
        repository.games.totalSessionsFlow()
            .onEach { _hasLoadedTotalSessions.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val allAchievementsFlow: StateFlow<List<AchievementWithProgress>> =
        repository.achievements.allWithProgressFlow()
            .onEach { _hasLoadedAllAchievements.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val unlockedAchievementsFlow: StateFlow<List<AchievementWithProgress>> =
        repository.achievements.unlockedWithProgressFlow()
            .onEach { _hasLoadedUnlockedAchievements.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val totalXpFlow: StateFlow<Int> =
        repository.achievements.totalXpFlow()
            .onEach { _hasLoadedTotalXp.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val levelFlow: StateFlow<Int> =
        totalXpFlow.map { XpLevelCalculator.level(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1)

    val xpProgressFlow: StateFlow<Float> =
        totalXpFlow.map { XpLevelCalculator.progressToNextLevel(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0f)

    val titleFlow: StateFlow<String> =
        levelFlow.map { XpLevelCalculator.title(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "Beginner")

    val profileFlow: StateFlow<PlayerProfileEntity?> =
        repository.profile.profileFlow()
            .onEach { _hasLoadedProfile.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val yuuListFlow: StateFlow<List<YuuUiModel>> =
        repository.yuus.yuusFlow()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val profileYuuFlow: StateFlow<YuuUiModel?> =
        repository.yuus.profileYuuFlow()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val existing = repository.profile.getProfile()
                if (existing == null) {
                    repository.profile.upsertProfile(PlayerProfileEntity(displayName = "Player"))
                }
                val registered = repository.games.getAllGames().associate { it.gameId to it.packageName }
                val candidates = KnownGames.all.associate { it.gameId to it.packageName } + registered
                _initialInstalledGameIds.value = GameLauncher.installedGameIds(getApplication(), candidates)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SQLException) {
                Log.error(TAG, "Initial hub startup query failed", e)
            } catch (e: IllegalStateException) {
                Log.error(TAG, "Initial hub startup query failed", e)
            } finally {
                _hasLoadedInstalledGames.value = true
            }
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

    val sessionsFlow: StateFlow<List<PlaySessionEntity>> =
        repository.sessions.allSessionsFlow()
            .onEach { _hasLoadedSessions.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val streakFlow: StateFlow<StreakCalculator.StreakResult> =
        sessionsFlow.map { StreakCalculator.calculate(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StreakCalculator.StreakResult(0, 0))

    /** gameId -> (current, longest) daily-puzzle streak, as pushed by each game. */
    val dailyStreaksFlow: StateFlow<Map<String, Pair<Int, Int>>> =
        repository.streaks.allStreaksFlow()
            .onEach { _hasLoadedStreaks.value = true }
            .map { streaks -> streaks.associate { it.gameId to (it.currentStreak to it.longestStreak) } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val recentActivityFlow: StateFlow<List<ActivityEventEntity>> =
        repository.activity.recentActivityFlow(RECENT_ACTIVITY_LIMIT)
            .onEach { _hasLoadedRecentActivity.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allActivityFlow: StateFlow<List<ActivityEventEntity>> =
        repository.activity.allActivityFlow()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // Cross-game stats
    val crossGameStatsFlow: StateFlow<CrossGameStats> =
        combine(
            totalPlaytimeFromGamesFlow,
            totalPlaytimeSessionsFlow,
            totalSessionsFlow,
            gamesFlow,
            unlockedAchievementsFlow,
            totalXpFlow,
            levelFlow,
            streakFlow
        ) { args ->
            val fromGames = args[0] as Long
            val fromSessions = args[1] as Long
            val totalSessions = args[2] as Int
            @Suppress("UNCHECKED_CAST")
            val games = args[3] as List<HubGameEntity>
            @Suppress("UNCHECKED_CAST")
            val unlocked = args[4] as List<AchievementWithProgress>
            val xp = args[5] as Int
            val level = args[6] as Int
            val streak = args[7] as StreakCalculator.StreakResult

            CrossGameStats(
                totalPlaytimeMs = maxOf(fromGames, fromSessions),
                totalSessions = totalSessions,
                totalGames = games.size,
                totalAchievementsUnlocked = unlocked.size,
                totalAchievements = games.size,
                totalXp = xp,
                level = level,
                currentStreak = streak.currentStreak,
                longestStreak = streak.longestStreak
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CrossGameStats())

    val crossGameStatsFlowWithDefs: StateFlow<CrossGameStats> =
        combine(
            crossGameStatsFlow,
            repository.achievements.totalDefsCountFlow().onEach { _hasLoadedTotalDefs.value = true }
        ) { stats, totalDefs ->
            stats.copy(totalAchievements = totalDefs)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CrossGameStats())

    val statsFlow: StateFlow<CrossGameStats> = crossGameStatsFlowWithDefs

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

    fun clearAllData() = launchIo("clearAllData") {
        repository.games.clearGames()
        repository.achievements.clearDefs()
        repository.achievements.clearProgress()
        repository.sessions.clearSessions()
        repository.streaks.clearStreaks()
        repository.activity.clearActivities()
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
