package com.vayunmathur.games.hub.data

import android.app.Application
import android.os.Looper
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.hub.data.entities.AchievementDefEntity
import com.vayunmathur.games.hub.data.entities.AchievementProgressEntity
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.data.entities.PlaySessionEntity
import com.vayunmathur.games.hub.data.entities.PlayerProfileEntity
import com.vayunmathur.games.hub.util.XpLevelCalculator
import com.vayunmathur.games.hub.viewmodel.GameHubViewModel
import com.vayunmathur.library.util.databases
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class HubDerivedFlowsAndStartupTest {
    companion object {
        private var sharedDb: GamesHubDatabase? = null
    }

    private lateinit var app: Application
    private lateinit var repo: GamesHubRepository
    private lateinit var testScope: CoroutineScope

    @BeforeTest
    fun setUp() {
        app = ApplicationProvider.getApplicationContext<Application>()
        val mem =
            sharedDb ?: Room
                .inMemoryDatabaseBuilder(app, GamesHubDatabase::class.java)
                .setSingleConnectionPool()
                .allowMainThreadQueries()
                .build()
                .also { sharedDb = it }
        synchronized(databases) { databases[GamesHubDatabase::class] = mem }
        repo = GamesHubRepository.get(app)
        runBlocking {
            repo.games.clearGames()
            repo.achievements.clearDefs()
            repo.achievements.clearProgress()
            repo.sessions.clearSessions()
            repo.streaks.clearStreaks()
            repo.activity.clearActivities()
            repo.yuus.clearYuus()
        }
        testScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    }

    @AfterTest
    fun tearDown() {
        testScope.cancel()
    }

    private fun await(
        label: String,
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(25)
        }
        error("timed out waiting for $label")
    }

    private suspend fun seedGames() {
        repo.games.upsertGame(
            HubGameEntity(
                gameId = "chess",
                packageName = "com.vayunmathur.games.chess",
                displayName = "Chess",
                registeredAt = 100L,
                lastSeenAt = 100L,
                lastPlayedAt = 500L,
                totalPlaytimeMs = 12_000L,
                totalSessions = 3,
            ),
        )
        repo.games.upsertGame(
            HubGameEntity(
                gameId = "sudoku",
                packageName = "com.vayunmathur.games.sudoku",
                displayName = "Sudoku",
                registeredAt = 100L,
                lastSeenAt = 100L,
                lastPlayedAt = 400L,
                totalPlaytimeMs = 8_000L,
                totalSessions = 2,
            ),
        )
        repo.games.upsertGame(
            HubGameEntity(
                gameId = "arrows",
                packageName = "com.vayunmathur.games.arrows",
                displayName = "Arrows",
                registeredAt = 100L,
                lastSeenAt = 100L,
                totalPlaytimeMs = 0L,
                totalSessions = 0,
            ),
        )
    }

    private suspend fun seedSessions() {
        // Sessions: only rows with endTime != null contribute durationMs (null durationMs contributes 0).
        repo.sessions.upsertSession(
            PlaySessionEntity(
                gameId = "chess",
                sessionId = "s1",
                startTime = 1_000L,
                endTime = 6_000L,
                durationMs = 5_000L,
            ),
        )
        repo.sessions.upsertSession(
            PlaySessionEntity(
                gameId = "sudoku",
                sessionId = "s2",
                startTime = 10_000L,
                endTime = 35_000L,
                durationMs = 25_000L,
            ),
        )
        repo.sessions.upsertSession(
            PlaySessionEntity(
                gameId = "chess",
                sessionId = "s3",
                startTime = 40_000L,
                endTime = 41_000L,
                durationMs = null,
            ),
        )
        repo.sessions.upsertSession(
            PlaySessionEntity(
                gameId = "chess",
                sessionId = "s4",
                startTime = 50_000L,
                endTime = null,
                durationMs = 99_999L,
            ),
        )
        repo.sessions.upsertSession(
            PlaySessionEntity(
                gameId = "arrows",
                sessionId = "s5",
                startTime = 60_000L,
                endTime = null,
                durationMs = null,
            ),
        )
    }

    private suspend fun seedAchievements() {
        // 5 defs across 3 games (proves totalAchievements != totalGames),
        // 3 unlocked (including one with null unlockedAt), 1 locked with progress, 1 untouched.
        repo.achievements.upsertDef(AchievementDefEntity("chess", "a1", "First Win", "d", xpReward = 50))
        repo.achievements.upsertDef(AchievementDefEntity("chess", "a2", "Grandmaster", "d", xpReward = 100))
        repo.achievements.upsertDef(AchievementDefEntity("sudoku", "a3", "Clean Sheet", "d", xpReward = 75))
        repo.achievements.upsertDef(AchievementDefEntity("sudoku", "a4", "Speedster", "d", xpReward = 200))
        repo.achievements.upsertDef(AchievementDefEntity("arrows", "a5", "Bullseye", "d", xpReward = 300))

        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                "chess",
                "a1",
                progress = 1,
                isUnlocked = true,
                unlockedAt = 200L,
                lastUpdated = 200L,
            ),
        )
        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                "chess",
                "a2",
                progress = 1,
                isUnlocked = true,
                unlockedAt = 900L,
                lastUpdated = 900L,
            ),
        )
        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                "sudoku",
                "a3",
                progress = 1,
                isUnlocked = true,
                unlockedAt = null,
                lastUpdated = 300L,
            ),
        )
        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                "sudoku",
                "a4",
                progress = 2,
                isUnlocked = false,
                unlockedAt = null,
                lastUpdated = 400L,
            ),
        )
    }

    private fun subscribeAllDerivedFlows(vm: GameHubViewModel) {
        testScope.launch { vm.gamesFlow.collect {} }
        testScope.launch { vm.sessionsFlow.collect {} }
        testScope.launch { vm.allAchievementsFlow.collect {} }
        testScope.launch { vm.profileFlow.collect {} }
        testScope.launch { vm.recentActivityFlow.collect {} }
        testScope.launch { vm.totalPlaytimeFromGamesFlow.collect {} }
        testScope.launch { vm.totalPlaytimeSessionsFlow.collect {} }
        testScope.launch { vm.totalSessionsFlow.collect {} }
        testScope.launch { vm.unlockedAchievementsFlow.collect {} }
        testScope.launch { vm.totalXpFlow.collect {} }
        testScope.launch { vm.levelFlow.collect {} }
        testScope.launch { vm.statsFlow.collect {} }
    }

    @Test
    fun derivedFlowsMatchDaoSqlFormulas() =
        runBlocking {
            seedGames()
            seedSessions()
            seedAchievements()

            val vm = GameHubViewModel(app, repo)
            subscribeAllDerivedFlows(vm)

            await("derived totals populated") {
                vm.hasLoaded.value &&
                    vm.totalPlaytimeFromGamesFlow.value == 20_000L &&
                    vm.totalPlaytimeSessionsFlow.value == 30_000L &&
                    vm.totalSessionsFlow.value == 5 &&
                    vm.unlockedAchievementsFlow.value.size == 3 &&
                    vm.totalXpFlow.value == 225 &&
                    vm.statsFlow.value.totalAchievements == 5
            }

            assertEquals(repo.games.totalPlaytimeFlow().first(), vm.totalPlaytimeFromGamesFlow.value)
            assertEquals(repo.games.totalSessionsFlow().first(), vm.totalSessionsFlow.value)
            assertEquals(repo.sessions.totalPlaytimeSessionsFlow().first(), vm.totalPlaytimeSessionsFlow.value)
            assertEquals(repo.achievements.totalXpFlow().first(), vm.totalXpFlow.value)
            val daoUnlockedIds =
                repo.achievements
                    .unlockedWithProgressFlow()
                    .first()
                    .map { it.achievementId }
            assertEquals(daoUnlockedIds, vm.unlockedAchievementsFlow.value.map { it.achievementId })
            assertEquals(listOf("a2", "a1", "a3"), vm.unlockedAchievementsFlow.value.map { it.achievementId })

            val stats = vm.statsFlow.value
            assertEquals(stats, vm.crossGameStatsFlow.value)
            assertEquals(stats, vm.crossGameStatsFlowWithDefs.value)
            assertEquals(30_000L, stats.totalPlaytimeMs)
            assertEquals(5, stats.totalSessions)
            assertEquals(3, stats.totalGames)
            assertEquals(3, stats.totalAchievementsUnlocked)
            assertEquals(repo.achievements.totalDefsCountFlow().first(), stats.totalAchievements)
            assertEquals(225, stats.totalXp)
            assertEquals(XpLevelCalculator.level(225), stats.level)
        }

    @Test
    fun hasLoadedGatesOnlyOnDashboardPrimaryFlowsAndInitialInstalledRunsInParallel() {
        runBlocking {
            repo.profile.upsertProfile(PlayerProfileEntity(displayName = "Ada", createdAt = 100L))
        }
        val vm = GameHubViewModel(app, repo)

        // PackageManager check for KnownGames runs in parallel during init without collecting Room flows.
        await("initialInstalledGameIds resolved") { vm.initialInstalledGameIds.value != null }
        assertNotNull(vm.initialInstalledGameIds.value)
        assertFalse(vm.hasLoaded.value)

        // Subscribe to 4 of the 5 primary Dashboard flows: hasLoaded must stay false until all 5 emit.
        testScope.launch { vm.gamesFlow.collect {} }
        testScope.launch { vm.allAchievementsFlow.collect {} }
        testScope.launch { vm.profileFlow.collect {} }
        testScope.launch { vm.sessionsFlow.collect {} }
        await("profile loaded") { vm.profileFlow.value?.displayName == "Ada" }
        assertFalse(vm.hasLoaded.value)

        // Subscribe to the 5th primary Dashboard flow (recentActivityFlow).
        // Secondary flows (dailyStreaksFlow, unlockedAchievementsFlow, allActivityFlow, yuuListFlow)
        // are deliberately NOT collected, yet hasLoaded must flip true cleanly.
        testScope.launch { vm.recentActivityFlow.collect {} }
        await("hasLoaded flips true with primary flows only") { vm.hasLoaded.value }
        assertTrue(vm.hasLoaded.value)
    }

    @Test
    fun hasLoadedResolvesOnEmptyTablesAndProfileSeedsDefault() {
        val vm = GameHubViewModel(app, repo)
        testScope.launch { vm.gamesFlow.collect {} }
        testScope.launch { vm.allAchievementsFlow.collect {} }
        testScope.launch { vm.profileFlow.collect {} }
        testScope.launch { vm.sessionsFlow.collect {} }
        testScope.launch { vm.recentActivityFlow.collect {} }

        await("empty db hasLoaded") { vm.hasLoaded.value }
        assertTrue(vm.hasLoaded.value)
        await("profile seeded") { runBlocking { repo.profile.getProfile() } != null }
        assertNotNull(runBlocking { repo.profile.getProfile() })
    }
}
