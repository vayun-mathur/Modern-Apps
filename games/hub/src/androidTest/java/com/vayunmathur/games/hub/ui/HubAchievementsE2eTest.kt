package com.vayunmathur.games.hub.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.games.hub.data.entities.AchievementDefEntity
import com.vayunmathur.games.hub.data.entities.AchievementProgressEntity
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Achievements tab E2E coverage across empty and seeded states: status filter chips
 * (All / Unlocked / Locked), per-game filter chips (All games / single game / toggle-off),
 * combined status + game filtering, search queries + no-match state, progressive bar text,
 * and secret-achievement masking.
 */
@RunWith(AndroidJUnit4::class)
class HubAchievementsE2eTest {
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
    fun achievements_emptyState_statusFilterChipsToggleAndKeepEmptyMessage() {
        val device = HubE2eHarness.launchHub()
        HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_ACHIEVEMENTS)

        HubE2eHarness.waitText(device, "No matching achievements", HubE2eHarness.NAV_TIMEOUT_MS)
        assertNull(
            "empty achievements screen should not show the All games chip row",
            device.findObject(By.text("All games")),
        )
        assertTrue(
            "All chip should start selected",
            HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                HubE2eHarness.isChipSelected(device, "All")
            },
        )

        // Tap Unlocked -> selection moves from All to Unlocked.
        HubE2eHarness.clickTopMost(device, "Unlocked")
        assertTrue(
            "Unlocked chip did not become selected",
            HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                HubE2eHarness.isChipSelected(device, "Unlocked") &&
                    !HubE2eHarness.isChipSelected(device, "All")
            },
        )
        HubE2eHarness.waitText(device, "No matching achievements")

        // Tap Locked -> selection moves from Unlocked to Locked.
        HubE2eHarness.clickTopMost(device, "Locked")
        assertTrue(
            "Locked chip did not become selected",
            HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                HubE2eHarness.isChipSelected(device, "Locked") &&
                    !HubE2eHarness.isChipSelected(device, "Unlocked")
            },
        )
        HubE2eHarness.waitText(device, "No matching achievements")

        // Tap All -> restores initial selection.
        HubE2eHarness.clickTopMost(device, "All")
        assertTrue(
            "All chip did not re-select",
            HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                HubE2eHarness.isChipSelected(device, "All")
            },
        )
        assertEquals(HubE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun achievements_seeded_statusChipsGameChipsSearchAndSecretMasking() =
        runBlocking {
            seedAchievementsFixture()
            val device = HubE2eHarness.launchHub()
            HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_ACHIEVEMENTS)

            HubE2eHarness.waitText(device, "All games", HubE2eHarness.NAV_TIMEOUT_MS)
            HubE2eHarness.waitText(device, "Checkmate Master")
            HubE2eHarness.waitText(device, "Completed!")
            HubE2eHarness.waitText(device, "Speed Solver")
            HubE2eHarness.scrollUntilVisible(device, "Opening Scholar")
            HubE2eHarness.waitText(device, "4 / 10")
            HubE2eHarness.scrollUntilVisible(device, "???")
            HubE2eHarness.waitText(device, "Keep playing to reveal")
            // Secret locked achievement must never leak its raw title or description.
            assertNull(
                "secret locked achievement leaked its title",
                device.findObject(By.text("Hidden Gambit")),
            )
            HubE2eHarness.scrollUpUntilVisible(device, "All")

            // Status filter: Unlocked keeps only unlocked rows.
            HubE2eHarness.clickTopMost(device, "Unlocked")
            assertTrue(
                "Unlocked chip not selected",
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                    HubE2eHarness.isChipSelected(device, "Unlocked")
                },
            )
            HubE2eHarness.waitText(device, "Checkmate Master")
            HubE2eHarness.waitText(device, "Speed Solver")
            assertTrue(
                "locked row stayed visible under Unlocked filter",
                HubE2eHarness.waitGone(device, "Opening Scholar"),
            )
            assertTrue(
                "secret locked row stayed visible under Unlocked filter",
                HubE2eHarness.waitGone(device, "???"),
            )

            // Status filter: Locked keeps only locked rows (normal + secret).
            HubE2eHarness.clickTopMost(device, "Locked")
            assertTrue(
                "Locked chip not selected",
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                    HubE2eHarness.isChipSelected(device, "Locked")
                },
            )
            HubE2eHarness.waitText(device, "Opening Scholar")
            HubE2eHarness.waitText(device, "???")
            assertTrue(
                "unlocked row stayed visible under Locked filter",
                HubE2eHarness.waitGone(device, "Checkmate Master"),
            )
            assertTrue(
                "unlocked Sudoku row stayed visible under Locked filter",
                HubE2eHarness.waitGone(device, "Speed Solver"),
            )

            // Reset to All, then filter by game chip "Sudoku".
            HubE2eHarness.clickTopMost(device, "All")
            HubE2eHarness.clickTopMost(device, "Sudoku")
            assertTrue(
                "Sudoku game chip not selected",
                HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                    HubE2eHarness.isChipSelected(device, "Sudoku")
                },
            )
            HubE2eHarness.waitText(device, "Speed Solver")
            assertTrue(
                "Chess achievement stayed visible under Sudoku game filter",
                HubE2eHarness.waitGone(device, "Checkmate Master"),
            )

            // Combined filter: Chess + Unlocked shows only Checkmate Master.
            HubE2eHarness.clickTopMost(device, "Chess")
            HubE2eHarness.clickTopMost(device, "Unlocked")
            HubE2eHarness.waitText(device, "Checkmate Master")
            assertTrue(
                "Sudoku row stayed visible under Chess + Unlocked",
                HubE2eHarness.waitGone(device, "Speed Solver"),
            )
            assertTrue(
                "locked Chess row stayed visible under Chess + Unlocked",
                HubE2eHarness.waitGone(device, "Opening Scholar"),
            )

            // Reset filters via All games + All, then exercise Search + No matching achievements.
            HubE2eHarness.clickTopMost(device, "All games")
            HubE2eHarness.clickTopMost(device, "All")
            HubE2eHarness.setSearchQuery(device, "Scholar")
            HubE2eHarness.waitText(device, "Opening Scholar", HubE2eHarness.EFFECT_TIMEOUT_MS)
            assertTrue(
                "non-matching achievement stayed visible under Scholar query",
                HubE2eHarness.waitGone(device, "Speed Solver"),
            )

            HubE2eHarness.setSearchQuery(device, "zzz_unmatched_achievement")
            HubE2eHarness.waitText(device, "No matching achievements", HubE2eHarness.EFFECT_TIMEOUT_MS)

            HubE2eHarness.clearSearchQuery(device)
            HubE2eHarness.waitText(device, "Checkmate Master", HubE2eHarness.EFFECT_TIMEOUT_MS)
            assertEquals(HubE2eHarness.packageName, device.currentPackageName)
        }

    private suspend fun seedAchievementsFixture() {
        val repo = HubE2eHarness.repository
        val ts = HubE2eHarness.FIXED_PAST_TS
        repo.games.upsertGame(
            HubGameEntity(
                gameId = "chess",
                packageName = "com.vayunmathur.games.chess",
                displayName = "Chess",
                registeredAt = ts,
                lastSeenAt = ts,
                lastPlayedAt = ts,
                totalPlaytimeMs = 1_800_000L,
                totalSessions = 3,
            ),
        )
        repo.games.upsertGame(
            HubGameEntity(
                gameId = "sudoku",
                packageName = "com.vayunmathur.games.sudoku",
                displayName = "Sudoku",
                registeredAt = ts,
                lastSeenAt = ts,
                lastPlayedAt = ts,
                totalPlaytimeMs = 900_000L,
                totalSessions = 2,
            ),
        )

        repo.achievements.upsertDef(
            AchievementDefEntity(
                gameId = "chess",
                achievementId = "checkmate_master",
                name = "Checkmate Master",
                description = "Win 5 matches by checkmate",
                xpReward = 100,
                targetProgress = 5,
            ),
        )
        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                gameId = "chess",
                achievementId = "checkmate_master",
                progress = 5,
                isUnlocked = true,
                unlockedAt = ts,
                lastUpdated = ts,
            ),
        )
        repo.achievements.upsertDef(
            AchievementDefEntity(
                gameId = "chess",
                achievementId = "opening_scholar",
                name = "Opening Scholar",
                description = "Play 10 distinct openings",
                xpReward = 50,
                targetProgress = 10,
            ),
        )
        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                gameId = "chess",
                achievementId = "opening_scholar",
                progress = 4,
                isUnlocked = false,
                lastUpdated = ts,
            ),
        )
        repo.achievements.upsertDef(
            AchievementDefEntity(
                gameId = "chess",
                achievementId = "hidden_gambit",
                name = "Hidden Gambit",
                description = "Secret queen sacrifice victory",
                xpReward = 200,
                isSecret = true,
            ),
        )
        repo.achievements.upsertDef(
            AchievementDefEntity(
                gameId = "sudoku",
                achievementId = "speed_solver",
                name = "Speed Solver",
                description = "Finish a daily board under 3 minutes",
                xpReward = 75,
            ),
        )
        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                gameId = "sudoku",
                achievementId = "speed_solver",
                progress = 1,
                isUnlocked = true,
                unlockedAt = ts,
                lastUpdated = ts,
            ),
        )
    }
}
