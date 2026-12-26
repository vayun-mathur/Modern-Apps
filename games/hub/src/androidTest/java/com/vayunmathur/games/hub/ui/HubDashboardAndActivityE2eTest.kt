package com.vayunmathur.games.hub.ui

import android.content.ContentValues
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.hub.data.entities.AchievementDefEntity
import com.vayunmathur.games.hub.data.entities.AchievementProgressEntity
import com.vayunmathur.games.hub.data.entities.ActivityEventEntity
import com.vayunmathur.games.hub.data.entities.DailyStreakEntity
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.data.entities.PlaySessionEntity
import com.vayunmathur.sdk.games.GameHubContract
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Dashboard, cross-game stats, streaks, activity feed, and `:sdk:games` ContentProvider
 * IPC ingestion E2E tests covering both empty first-run and deterministically seeded states.
 */
@RunWith(AndroidJUnit4::class)
class HubDashboardAndActivityE2eTest {
    @Before
    fun setUp() =
        runBlocking {
            HubE2eHarness.clearAllHubData()
        }

    @After
    fun tearDown() =
        runBlocking {
            HubE2eHarness.clearAllHubData()
        }

    @Test
    fun dashboard_emptyState_showsZeroStatsNoStreakAndNavigatesToGamesAndProfile() {
        val device = HubE2eHarness.launchHub()

        HubE2eHarness.waitText(device, "GameHub")
        HubE2eHarness.waitText(device, "Player")
        HubE2eHarness.waitText(device, "Level 1 • Beginner")
        HubE2eHarness.waitText(device, "0 XP total")
        HubE2eHarness.waitText(device, "100 XP to L2")
        HubE2eHarness.waitText(device, "Next: 100 XP")

        // Cross-game stat cards all show zeroed defaults on a clean install.
        HubE2eHarness.waitText(device, "Playtime")
        HubE2eHarness.waitText(device, "0m")
        HubE2eHarness.waitText(device, "0")
        HubE2eHarness.waitText(device, "0/0")

        // No streak card renders when current and longest streaks are both 0.
        assertNull(
            "empty hub must not render a streak card",
            device.findObject(By.textContains("day streak")),
        )

        // Empty activity card invites browsing the catalog; tapping Browse games opens Games tab.
        HubE2eHarness.scrollUntilVisible(device, "Browse games")
        HubE2eHarness.waitText(device, "No activity yet — play a game")
        HubE2eHarness.clickText(device, "Browse games")

        HubE2eHarness.waitText(device, "Search", HubE2eHarness.NAV_TIMEOUT_MS)
        HubE2eHarness.waitTextContains(device, "No games registered", HubE2eHarness.NAV_TIMEOUT_MS)

        // Return Home and tap the Dashboard profile card to switch to Profile tab.
        HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_HOME)
        HubE2eHarness.scrollUpUntilVisible(device, "Player")
        HubE2eHarness.clickText(device, "Player")

        HubE2eHarness.waitText(device, "Stats", HubE2eHarness.NAV_TIMEOUT_MS)
        assertEquals(HubE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun dashboard_seededState_showsXpLevelStreakStatsRecentlyPlayedAndActivityFeed() =
        runBlocking {
            seedDashboardFixture()
            val device = HubE2eHarness.launchHub()

            // Profile XP/level summary: 450 XP => Level 3 (Novice), 450 XP to L4, Next: 900 XP.
            HubE2eHarness.waitText(device, "Level 3 • Novice")
            HubE2eHarness.waitText(device, "450 XP total")
            HubE2eHarness.waitText(device, "450 XP to L4")
            HubE2eHarness.waitText(device, "Next: 900 XP")

            // 3 consecutive calendar-day sessions => active 3-day streak card.
            HubE2eHarness.waitText(device, "3 day streak")
            HubE2eHarness.waitText(device, "Longest: 3 days")

            // Aggregated stat cards: 90m + 45m + 15m = 2h 30m, 3 games, 2/4 achievements.
            HubE2eHarness.waitText(device, "2h 30m")
            HubE2eHarness.waitText(device, "3")
            HubE2eHarness.waitText(device, "2/4")

            // Continue playing section + See all navigates to Games tab.
            HubE2eHarness.scrollUntilVisible(device, "Continue playing")
            assertNotNull(
                "seeded recently played game never appeared in Continue playing",
                device.wait(Until.findObject(By.text("Kart")), HubE2eHarness.CONTENT_TIMEOUT_MS),
            )
            HubE2eHarness.clickTopMost(device, "See all")
            HubE2eHarness.waitText(device, "Search", HubE2eHarness.NAV_TIMEOUT_MS)
            HubE2eHarness.waitText(device, "Kart", HubE2eHarness.NAV_TIMEOUT_MS)

            // Return Home, scroll to Recent activity, open full Activity feed via See all.
            HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_HOME)
            HubE2eHarness.scrollUntilVisible(device, "Recent activity")
            HubE2eHarness.scrollUntilVisible(device, "Unlocked Drift King")
            HubE2eHarness.clickBottomMost(device, "See all")

            HubE2eHarness.waitText(device, "Activity", HubE2eHarness.NAV_TIMEOUT_MS)
            HubE2eHarness.waitText(device, "Unlocked Drift King")
            HubE2eHarness.waitText(device, "Played Kart")
            HubE2eHarness.waitText(device, "Reached Level 3")

            // Tapping a game-linked activity row opens that game's detail screen.
            HubE2eHarness.clickText(device, "Unlocked Drift King")
            HubE2eHarness.waitText(device, "Last", HubE2eHarness.NAV_TIMEOUT_MS)
            HubE2eHarness.waitText(device, "Kart")

            // Back pops GameDetail -> Activity -> Dashboard.
            device.pressBack()
            HubE2eHarness.waitText(device, "Activity", HubE2eHarness.NAV_TIMEOUT_MS)
            device.pressBack()
            HubE2eHarness.waitText(device, "GameHub", HubE2eHarness.NAV_TIMEOUT_MS)
            assertEquals(HubE2eHarness.packageName, device.currentPackageName)
        }

    @Test
    fun providerIpc_reportsGameAchievementsSessionAndStreak_reflectedInHubUi() {
        val resolver = HubE2eHarness.targetContext.contentResolver
        val day0 = HubE2eHarness.sessionDayStartMs(daysAgo = 0)

        val gameUri = GameHubContract.buildGameUri("chess")
        assertNotNull(
            "GamesHubProvider refused game registration",
            resolver.insert(
                gameUri,
                ContentValues().apply {
                    put(GameHubContract.Games.GAME_ID, "chess")
                    put(GameHubContract.Games.PACKAGE_NAME, "com.vayunmathur.games.chess")
                    put(GameHubContract.Games.DISPLAY_NAME, "Chess")
                    put(GameHubContract.Games.DESCRIPTION, "Classic board strategy")
                    put(GameHubContract.Games.VERSION_CODE, 7L)
                },
            ),
        )
        assertNotNull(
            "GamesHubProvider refused achievement definition insert",
            resolver.insert(
                GameHubContract.buildAchievementDefsUri("chess"),
                ContentValues().apply {
                    put(GameHubContract.AchievementDefs.ACHIEVEMENT_ID, "ipc_first_win")
                    put(GameHubContract.AchievementDefs.NAME, "IPC First Win")
                    put(GameHubContract.AchievementDefs.DESCRIPTION, "Win one reported match")
                    put(GameHubContract.AchievementDefs.XP_REWARD, 150)
                    put(GameHubContract.AchievementDefs.TARGET_PROGRESS, 1)
                },
            ),
        )
        assertNotNull(
            "GamesHubProvider refused achievement progress insert",
            resolver.insert(
                GameHubContract.buildAchievementProgressItemUri("chess", "ipc_first_win"),
                ContentValues().apply {
                    put(GameHubContract.AchievementProgressCols.PROGRESS, 1)
                    put(GameHubContract.AchievementProgressCols.IS_UNLOCKED, 1)
                    put(GameHubContract.AchievementProgressCols.UNLOCKED_AT, day0 + 60_000L)
                },
            ),
        )
        val sessionUri = GameHubContract.buildSessionItemUri("chess", "ipc-sess-1")
        assertNotNull(
            "GamesHubProvider refused session start insert",
            resolver.insert(
                sessionUri,
                ContentValues().apply {
                    put(GameHubContract.Sessions.SESSION_ID, "ipc-sess-1")
                    put(GameHubContract.Sessions.START_TIME, day0)
                },
            ),
        )
        val endedRows =
            resolver.update(
                sessionUri,
                ContentValues().apply {
                    put(GameHubContract.Sessions.END_TIME, day0 + 900_000L)
                },
                null,
                null,
            )
        assertEquals("GamesHubProvider did not complete session", 1, endedRows)

        assertNotNull(
            "GamesHubProvider refused daily streak insert",
            resolver.insert(
                GameHubContract.buildStreakUri("chess"),
                ContentValues().apply {
                    put(GameHubContract.Streaks.CURRENT_STREAK, 6)
                    put(GameHubContract.Streaks.LONGEST_STREAK, 12)
                    put(GameHubContract.Streaks.LAST_COMPLETED_DAY, HubE2eHarness.FIXED_STREAK_EPOCH_DAY)
                },
            ),
        )

        val device = HubE2eHarness.launchHub()

        // Dashboard reflects 150 XP => Level 2 (Novice), 1-day streak, 15m playtime, 1/1 achievements.
        HubE2eHarness.waitText(device, "Level 2 • Novice")
        HubE2eHarness.waitText(device, "150 XP total")
        HubE2eHarness.waitText(device, "1 day streak")
        HubE2eHarness.waitText(device, "15m")
        HubE2eHarness.waitText(device, "1/1")

        // Games tab shows the registered game + mirrored per-game daily streak.
        HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_GAMES)
        HubE2eHarness.waitText(device, "Chess", HubE2eHarness.NAV_TIMEOUT_MS)
        HubE2eHarness.waitText(device, "Daily streak: 6 (best 12)")

        // Achievements tab shows the provider-ingested unlocked achievement.
        HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_ACHIEVEMENTS)
        HubE2eHarness.waitText(device, "IPC First Win", HubE2eHarness.NAV_TIMEOUT_MS)
        assertTrue(
            "unlocked XP badge missing on provider-ingested achievement",
            HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                device.findObject(By.text("+150 XP")) != null
            },
        )
        assertEquals(HubE2eHarness.packageName, device.currentPackageName)
    }

    private suspend fun seedDashboardFixture() {
        val repo = HubE2eHarness.repository
        val day0 = HubE2eHarness.sessionDayStartMs(daysAgo = 0)
        val day1 = HubE2eHarness.sessionDayStartMs(daysAgo = 1)
        val day2 = HubE2eHarness.sessionDayStartMs(daysAgo = 2)

        repo.games.upsertGame(
            HubGameEntity(
                gameId = "kart",
                packageName = "com.vayunmathur.games.kart",
                displayName = "Kart",
                description = "Arcade LAN kart racing",
                registeredAt = day2,
                lastSeenAt = day0,
                lastPlayedAt = day0,
                totalPlaytimeMs = 5_400_000L,
                totalSessions = 4,
            ),
        )
        repo.games.upsertGame(
            HubGameEntity(
                gameId = "chess",
                packageName = "com.vayunmathur.games.chess",
                displayName = "Chess",
                description = "Classic strategy chess",
                registeredAt = day2,
                lastSeenAt = day1,
                lastPlayedAt = day1,
                totalPlaytimeMs = 2_700_000L,
                totalSessions = 2,
            ),
        )
        repo.games.upsertGame(
            HubGameEntity(
                gameId = "sudoku",
                packageName = "com.vayunmathur.games.sudoku",
                displayName = "Sudoku",
                description = "Daily logic puzzles",
                registeredAt = day2,
                lastSeenAt = day2,
                lastPlayedAt = day2,
                totalPlaytimeMs = 900_000L,
                totalSessions = 1,
            ),
        )

        repo.sessions.upsertSession(
            PlaySessionEntity(
                gameId = "kart",
                sessionId = "e2e-dash-s0",
                startTime = day0,
                endTime = day0 + 1_800_000L,
                durationMs = 1_800_000L,
            ),
        )
        repo.sessions.upsertSession(
            PlaySessionEntity(
                gameId = "chess",
                sessionId = "e2e-dash-s1",
                startTime = day1,
                endTime = day1 + 1_200_000L,
                durationMs = 1_200_000L,
            ),
        )
        repo.sessions.upsertSession(
            PlaySessionEntity(
                gameId = "sudoku",
                sessionId = "e2e-dash-s2",
                startTime = day2,
                endTime = day2 + 900_000L,
                durationMs = 900_000L,
            ),
        )

        repo.streaks.upsertStreak(
            DailyStreakEntity(
                gameId = "sudoku",
                currentStreak = 4,
                longestStreak = 9,
                lastCompletedDay = HubE2eHarness.FIXED_STREAK_EPOCH_DAY,
                lastUpdated = day0,
            ),
        )

        repo.achievements.upsertDef(
            AchievementDefEntity(
                gameId = "kart",
                achievementId = "drift_king",
                name = "Drift King",
                description = "Finish a cup without going off-track",
                xpReward = 250,
            ),
        )
        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                gameId = "kart",
                achievementId = "drift_king",
                progress = 1,
                isUnlocked = true,
                unlockedAt = day0,
                lastUpdated = day0,
            ),
        )
        repo.achievements.upsertDef(
            AchievementDefEntity(
                gameId = "chess",
                achievementId = "checkmate",
                name = "Checkmate Master",
                description = "Deliver checkmate in under 20 moves",
                xpReward = 200,
            ),
        )
        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                gameId = "chess",
                achievementId = "checkmate",
                progress = 1,
                isUnlocked = true,
                unlockedAt = day1,
                lastUpdated = day1,
            ),
        )
        repo.achievements.upsertDef(
            AchievementDefEntity(
                gameId = "chess",
                achievementId = "opening",
                name = "Opening Scholar",
                description = "Win 10 games with different openings",
                xpReward = 50,
                targetProgress = 10,
            ),
        )
        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                gameId = "chess",
                achievementId = "opening",
                progress = 3,
                isUnlocked = false,
                lastUpdated = day1,
            ),
        )
        repo.achievements.upsertDef(
            AchievementDefEntity(
                gameId = "sudoku",
                achievementId = "secret_grid",
                name = "Secret Grid",
                description = "Solve an expert board without notes",
                xpReward = 100,
                isSecret = true,
            ),
        )

        repo.activity.upsertActivity(
            ActivityEventEntity(
                timestamp = day0 + 300_000L,
                type = ActivityEventEntity.TYPE_ACHIEVEMENT_UNLOCKED,
                gameId = "kart",
                title = "Unlocked Drift King",
                description = "+250 XP",
            ),
        )
        repo.activity.upsertActivity(
            ActivityEventEntity(
                timestamp = day0 + 200_000L,
                type = ActivityEventEntity.TYPE_SESSION_COMPLETED,
                gameId = "kart",
                title = "Played Kart",
                description = "30m 0s",
            ),
        )
        repo.activity.upsertActivity(
            ActivityEventEntity(
                timestamp = day0 + 100_000L,
                type = ActivityEventEntity.TYPE_LEVEL_UP,
                gameId = null,
                title = "Reached Level 3",
                description = "Novice",
            ),
        )
        repo.activity.upsertActivity(
            ActivityEventEntity(
                timestamp = day1,
                type = ActivityEventEntity.TYPE_GAME_REGISTERED,
                gameId = "chess",
                title = "Registered Chess",
            ),
        )
    }
}
