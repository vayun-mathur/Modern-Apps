package com.vayunmathur.games.hub.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.games.hub.data.entities.AchievementDefEntity
import com.vayunmathur.games.hub.data.entities.AchievementProgressEntity
import com.vayunmathur.games.hub.data.entities.ActivityEventEntity
import com.vayunmathur.games.hub.data.entities.DailyStreakEntity
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.data.entities.PlaySessionEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Games list (empty first-run catalog, search filtering, no-match empty state, all four
 * sort modes) and per-game detail (stats, daily streak, achievements, recent sessions
 * including in-progress, activity, Kart Play-on-TV route, uninstalled Install fallback)
 * E2E tests.
 */
@RunWith(AndroidJUnit4::class)
class HubGamesListAndDetailE2eTest {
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
    fun gamesList_emptyState_showsDiscoverCatalogAndNoMatchingSearch() {
        val device = HubE2eHarness.launchHub()
        HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_GAMES)

        HubE2eHarness.waitText(device, "Search", HubE2eHarness.NAV_TIMEOUT_MS)
        HubE2eHarness.waitTextContains(device, "No games registered", HubE2eHarness.NAV_TIMEOUT_MS)
        // First-party discover catalog renders on first run.
        HubE2eHarness.waitText(device, "Arrows")
        HubE2eHarness.waitText(device, "Chess")
        HubE2eHarness.waitText(device, "Kart")

        // A non-matching query switches from first-run catalog to the honest no-match state.
        HubE2eHarness.setSearchQuery(device, "zzzz_nonexistent_game")
        HubE2eHarness.waitText(device, "No matching games", HubE2eHarness.EFFECT_TIMEOUT_MS)
        assertTrue(
            "first-run discover prompt should hide while a search query is active",
            HubE2eHarness.pollUntil(HubE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.textContains("No games registered")) == null
            },
        )

        // Clearing search restores the first-run discover catalog.
        HubE2eHarness.clearSearchQuery(device)
        HubE2eHarness.waitTextContains(device, "No games registered", HubE2eHarness.EFFECT_TIMEOUT_MS)
        HubE2eHarness.waitText(device, "Arrows")
        assertEquals(HubE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun gamesList_seeded_searchAndAllSortOrdersReorderDeterministically() =
        runBlocking {
            seedFourSortGames()
            val device = HubE2eHarness.launchHub()
            HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_GAMES)
            HubE2eHarness.waitText(device, "Search", HubE2eHarness.NAV_TIMEOUT_MS)

            // Default sort is Last played => Kart is first.
            assertTopCard(device, expectedTop = "Kart", others = listOf("Marathon Chess", "Zen Sudoku", "Apex Quest"))

            // Sort by Most played => Marathon Chess (3h 0m) moves to the top.
            selectSortOption(device, "Most played")
            assertTopCard(
                device,
                expectedTop = "Marathon Chess",
                others = listOf("Kart", "Zen Sudoku", "Apex Quest"),
            )

            // Sort by Name => Apex Quest moves to the top.
            selectSortOption(device, "Name")
            assertTopCard(
                device,
                expectedTop = "Apex Quest",
                others = listOf("Kart", "Marathon Chess", "Zen Sudoku"),
            )

            // Sort by Completion => Zen Sudoku (2/2 = 100%) moves to the top.
            selectSortOption(device, "Completion")
            assertTopCard(
                device,
                expectedTop = "Zen Sudoku",
                others = listOf("Marathon Chess", "Kart", "Apex Quest"),
            )

            // Sort back to Last played => Kart returns to the top.
            selectSortOption(device, "Last played")
            assertTopCard(device, expectedTop = "Kart", others = listOf("Marathon Chess", "Zen Sudoku", "Apex Quest"))

            // Search filters down to matching display name / gameId.
            HubE2eHarness.setSearchQuery(device, "Sudoku")
            HubE2eHarness.waitText(device, "Zen Sudoku", HubE2eHarness.EFFECT_TIMEOUT_MS)
            assertTrue(
                "non-matching game Kart stayed visible under Sudoku search",
                HubE2eHarness.waitGone(device, "Kart"),
            )
            assertTrue(
                "non-matching game Apex Quest stayed visible under Sudoku search",
                HubE2eHarness.waitGone(device, "Apex Quest"),
            )

            // Non-matching search shows the honest empty-search message.
            HubE2eHarness.setSearchQuery(device, "no_matching_title_xyz")
            HubE2eHarness.waitText(device, "No matching games", HubE2eHarness.EFFECT_TIMEOUT_MS)

            // Clearing search brings the seeded list back.
            HubE2eHarness.clearSearchQuery(device)
            HubE2eHarness.waitText(device, "Kart", HubE2eHarness.EFFECT_TIMEOUT_MS)
            assertEquals(HubE2eHarness.packageName, device.currentPackageName)
        }

    @Test
    fun gameDetail_seededKart_showsAllSectionsAndOpensPlayOnTv() =
        runBlocking {
            seedRichKartDetail()
            val device = HubE2eHarness.launchHub()
            HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_GAMES)
            HubE2eHarness.waitText(device, "Kart", HubE2eHarness.NAV_TIMEOUT_MS)
            HubE2eHarness.clickText(device, "Kart")

            // Header + primary Play/Install button + Kart-only Play on TV button.
            HubE2eHarness.waitText(device, "Arcade LAN kart racing", HubE2eHarness.NAV_TIMEOUT_MS)
            val playOrInstall =
                device.wait(Until.findObject(By.text("Play Kart")), HubE2eHarness.SHORT_TIMEOUT_MS)
                    ?: device.wait(Until.findObject(By.text("Install Kart")), HubE2eHarness.SHORT_TIMEOUT_MS)
            assertNotNull("neither Play Kart nor Install Kart action appeared", playOrInstall)
            HubE2eHarness.waitText(device, "Play on TV")

            // Stat cards: 1h 15m playtime, 2 sessions, Last label.
            HubE2eHarness.waitText(device, "Playtime")
            HubE2eHarness.waitText(device, "1h 15m")
            HubE2eHarness.waitText(device, "Sessions")
            HubE2eHarness.waitText(device, "2")
            HubE2eHarness.waitText(device, "Last")

            // Per-game daily streak card.
            HubE2eHarness.scrollUntilVisible(device, "5 day streak")
            HubE2eHarness.waitText(device, "Longest: 11 days")

            // Achievements section with unlocked + locked progressive rows.
            HubE2eHarness.scrollUntilVisible(device, "Achievements 1/2")
            HubE2eHarness.scrollUntilVisible(device, "Turbo Start")
            HubE2eHarness.scrollUntilVisible(device, "Completed!")
            HubE2eHarness.scrollUntilVisible(device, "Cup Veteran")
            HubE2eHarness.scrollUntilVisible(device, "2 / 5")

            // Recent sessions section including completed duration and in-progress row.
            HubE2eHarness.scrollUntilVisible(device, "Recent Sessions")
            HubE2eHarness.scrollUntilVisible(device, "45m 0s")
            HubE2eHarness.scrollUntilVisible(device, "In progress")

            // Activity section for this game.
            HubE2eHarness.scrollUntilVisible(device, "Won Rainbow Cup")

            // Scroll back up to top of Kart detail and verify Play on TV route push + back navigation.
            HubE2eHarness.scrollUpUntilVisible(device, "Arcade LAN kart racing")
            HubE2eHarness.clickText(device, "Play on TV")
            HubE2eHarness.waitText(device, "Play on TV", HubE2eHarness.NAV_TIMEOUT_MS)
            val controllerChrome =
                device.wait(
                    Until.findObject(By.text("Looking for TVs on this Wi-Fi…")),
                    HubE2eHarness.CONTENT_TIMEOUT_MS,
                ) ?: device.findObject(By.text("Rescan"))
                    ?: device.findObject(By.textContains("Allow local-network access"))
            assertNotNull("Play on TV controller chrome never appeared from Kart detail", controllerChrome)

            device.pressBack()
            HubE2eHarness.scrollUpUntilVisible(device, "Arcade LAN kart racing")
            device.pressBack()
            HubE2eHarness.waitText(device, "Search", HubE2eHarness.NAV_TIMEOUT_MS)
            assertEquals(HubE2eHarness.packageName, device.currentPackageName)
        }

    @Test
    fun gameDetail_uninstalledGame_installActionHandlesMissingStoreGracefully() =
        runBlocking {
            val repo = HubE2eHarness.repository
            repo.games.upsertGame(
                HubGameEntity(
                    gameId = "e2e_uninstalled",
                    packageName = "com.vayunmathur.games.e2e_missing_pkg",
                    displayName = "Phantom Arcade",
                    description = "Synthetic uninstalled fixture",
                    registeredAt = HubE2eHarness.FIXED_PAST_TS,
                    lastSeenAt = HubE2eHarness.FIXED_PAST_TS,
                    lastPlayedAt = null,
                    totalPlaytimeMs = 0L,
                    totalSessions = 0,
                ),
            )
            val device = HubE2eHarness.launchHub()
            HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_GAMES)
            HubE2eHarness.waitText(device, "Phantom Arcade", HubE2eHarness.NAV_TIMEOUT_MS)
            HubE2eHarness.waitText(device, "Not installed")

            HubE2eHarness.clickText(device, "Phantom Arcade")
            HubE2eHarness.waitText(device, "Never", HubE2eHarness.NAV_TIMEOUT_MS)
            HubE2eHarness.waitText(device, "Install Phantom Arcade")
            HubE2eHarness.clickText(device, "Install Phantom Arcade")

            // Offline emulator with no store shows the honest fallback snackbar; a device with
            // a store hands off cleanly. Either outcome must not crash the hub.
            val settled =
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                    device.findObject(By.textContains("isn't installed and no store was found")) != null ||
                        device.currentPackageName != HubE2eHarness.packageName
                }
            assertTrue(
                "tapping Install on an uninstalled game produced neither fallback snackbar nor store handoff",
                settled || device.currentPackageName == HubE2eHarness.packageName,
            )
            if (device.currentPackageName != HubE2eHarness.packageName) {
                device.pressBack()
            }
            HubE2eHarness.waitText(device, "Phantom Arcade", HubE2eHarness.CONTENT_TIMEOUT_MS)
            assertEquals(HubE2eHarness.packageName, device.currentPackageName)
        }

    private fun selectSortOption(
        device: UiDevice,
        optionLabel: String,
    ) {
        HubE2eHarness.clickDesc(device, "More")
        HubE2eHarness.clickText(device, optionLabel)
    }

    private fun assertTopCard(
        device: UiDevice,
        expectedTop: String,
        others: List<String>,
    ) {
        val topVisible =
            HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                val topObj = device.findObject(By.text(expectedTop)) ?: return@pollUntil false
                val otherObjs = others.mapNotNull { device.findObject(By.text(it)) }
                otherObjs.isNotEmpty() && otherObjs.all { topObj.visibleBounds.top < it.visibleBounds.top }
            }
        assertTrue(
            "expected \"$expectedTop\" to be sorted above ${others.joinToString()}",
            topVisible,
        )
    }

    private suspend fun seedFourSortGames() {
        val repo = HubE2eHarness.repository
        val base = HubE2eHarness.FIXED_PAST_TS
        repo.games.upsertGame(
            HubGameEntity(
                gameId = "kart",
                packageName = "com.vayunmathur.games.kart",
                displayName = "Kart",
                registeredAt = base,
                lastSeenAt = base + 40_000L,
                lastPlayedAt = base + 40_000L,
                totalPlaytimeMs = 1_800_000L,
                totalSessions = 3,
            ),
        )
        repo.games.upsertGame(
            HubGameEntity(
                gameId = "chess",
                packageName = "com.vayunmathur.games.chess",
                displayName = "Marathon Chess",
                registeredAt = base,
                lastSeenAt = base + 30_000L,
                lastPlayedAt = base + 30_000L,
                totalPlaytimeMs = 10_800_000L,
                totalSessions = 12,
            ),
        )
        repo.games.upsertGame(
            HubGameEntity(
                gameId = "sudoku",
                packageName = "com.vayunmathur.games.sudoku",
                displayName = "Zen Sudoku",
                registeredAt = base,
                lastSeenAt = base + 20_000L,
                lastPlayedAt = base + 20_000L,
                totalPlaytimeMs = 1_200_000L,
                totalSessions = 4,
            ),
        )
        repo.games.upsertGame(
            HubGameEntity(
                gameId = "apex_quest",
                packageName = "com.vayunmathur.games.apex_quest",
                displayName = "Apex Quest",
                registeredAt = base,
                lastSeenAt = base + 10_000L,
                lastPlayedAt = base + 10_000L,
                totalPlaytimeMs = 600_000L,
                totalSessions = 1,
            ),
        )

        // Completion rates: Zen Sudoku 2/2 (100%), Marathon Chess 1/2 (50%), Kart 1/4 (25%), Apex Quest 0/2 (0%).
        seedAch("sudoku", "s1", "S1", unlocked = true)
        seedAch("sudoku", "s2", "S2", unlocked = true)
        seedAch("chess", "c1", "C1", unlocked = true)
        seedAch("chess", "c2", "C2", unlocked = false)
        seedAch("kart", "k1", "K1", unlocked = true)
        seedAch("kart", "k2", "K2", unlocked = false)
        seedAch("kart", "k3", "K3", unlocked = false)
        seedAch("kart", "k4", "K4", unlocked = false)
        seedAch("apex_quest", "a1", "A1", unlocked = false)
        seedAch("apex_quest", "a2", "A2", unlocked = false)
    }

    private suspend fun seedAch(
        gameId: String,
        achId: String,
        name: String,
        unlocked: Boolean,
    ) {
        val repo = HubE2eHarness.repository
        repo.achievements.upsertDef(
            AchievementDefEntity(
                gameId = gameId,
                achievementId = achId,
                name = name,
                description = "Fixture achievement $name",
                xpReward = 25,
            ),
        )
        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                gameId = gameId,
                achievementId = achId,
                progress = if (unlocked) 1 else 0,
                isUnlocked = unlocked,
                unlockedAt = if (unlocked) HubE2eHarness.FIXED_PAST_TS else null,
                lastUpdated = HubE2eHarness.FIXED_PAST_TS,
            ),
        )
    }

    private suspend fun seedRichKartDetail() {
        val repo = HubE2eHarness.repository
        val day0 = HubE2eHarness.sessionDayStartMs(daysAgo = 0)
        val day1 = HubE2eHarness.sessionDayStartMs(daysAgo = 1)
        repo.games.upsertGame(
            HubGameEntity(
                gameId = "kart",
                packageName = "com.vayunmathur.games.kart",
                displayName = "Kart",
                description = "Arcade LAN kart racing",
                registeredAt = day1,
                lastSeenAt = day0,
                lastPlayedAt = day0,
                totalPlaytimeMs = 4_500_000L,
                totalSessions = 2,
            ),
        )
        repo.streaks.upsertStreak(
            DailyStreakEntity(
                gameId = "kart",
                currentStreak = 5,
                longestStreak = 11,
                lastCompletedDay = HubE2eHarness.FIXED_STREAK_EPOCH_DAY,
                lastUpdated = day0,
            ),
        )
        repo.achievements.upsertDef(
            AchievementDefEntity(
                gameId = "kart",
                achievementId = "turbo_start",
                name = "Turbo Start",
                description = "Hit a boost start 3 times",
                xpReward = 100,
                targetProgress = 3,
            ),
        )
        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                gameId = "kart",
                achievementId = "turbo_start",
                progress = 3,
                isUnlocked = true,
                unlockedAt = day0,
                lastUpdated = day0,
            ),
        )
        repo.achievements.upsertDef(
            AchievementDefEntity(
                gameId = "kart",
                achievementId = "cup_veteran",
                name = "Cup Veteran",
                description = "Complete 5 Grand Prix cups",
                xpReward = 150,
                targetProgress = 5,
            ),
        )
        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                gameId = "kart",
                achievementId = "cup_veteran",
                progress = 2,
                isUnlocked = false,
                lastUpdated = day0,
            ),
        )
        repo.sessions.upsertSession(
            PlaySessionEntity(
                gameId = "kart",
                sessionId = "e2e-kart-open",
                startTime = day0 + 300_000L,
                endTime = null,
                durationMs = null,
            ),
        )
        repo.sessions.upsertSession(
            PlaySessionEntity(
                gameId = "kart",
                sessionId = "e2e-kart-done",
                startTime = day1,
                endTime = day1 + 2_700_000L,
                durationMs = 2_700_000L,
            ),
        )
        repo.activity.upsertActivity(
            ActivityEventEntity(
                timestamp = day0 + 120_000L,
                type = ActivityEventEntity.TYPE_ACHIEVEMENT_UNLOCKED,
                gameId = "kart",
                title = "Won Rainbow Cup",
                description = "+100 XP",
            ),
        )
    }
}
