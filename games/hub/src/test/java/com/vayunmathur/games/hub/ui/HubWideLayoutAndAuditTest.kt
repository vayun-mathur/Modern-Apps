package com.vayunmathur.games.hub.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.hub.data.YuuUiModel
import com.vayunmathur.games.hub.data.entities.ActivityEventEntity
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.data.entities.YuuFaceConfig
import com.vayunmathur.games.hub.platform.GameLauncher
import com.vayunmathur.games.hub.platform.LaunchOutcome
import com.vayunmathur.games.hub.ui.components.ActivityItemCard
import com.vayunmathur.games.hub.ui.components.LevelBadge
import com.vayunmathur.games.hub.ui.screens.ControllerPad
import com.vayunmathur.games.hub.ui.screens.ControllerPadState
import com.vayunmathur.games.hub.ui.screens.DashboardScreen
import com.vayunmathur.games.hub.ui.screens.GamesListScreen
import com.vayunmathur.games.hub.ui.screens.ProfileScreen
import com.vayunmathur.games.hub.ui.screens.YuuScreen
import com.vayunmathur.games.hub.ui.yuu.YuuListActions
import com.vayunmathur.games.hub.ui.yuu.YuuListUiState
import com.vayunmathur.games.hub.util.DashboardActions
import com.vayunmathur.games.hub.util.DashboardUiState
import com.vayunmathur.games.hub.util.GamesListActions
import com.vayunmathur.games.hub.util.GamesListUiState
import com.vayunmathur.games.hub.util.ProfileActions
import com.vayunmathur.games.hub.util.ProfileUiState
import com.vayunmathur.games.hub.viewmodel.CrossGameStats
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.sdk.controller.ClientState
import com.vayunmathur.sdk.controller.LobbyState
import com.vayunmathur.sdk.controller.PlayerSlot
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Verifies tablet/wide-screen layouts, accessibility semantics, and launcher safety guards. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h800dp")
class HubWideLayoutAndAuditTest {
    @get:Rule
    val rule = createComposeRule()

    private fun sampleGame(
        id: String,
        name: String,
    ) =
        HubGameEntity(
            gameId = id,
            packageName = "com.vayunmathur.games.$id",
            displayName = name,
            totalPlaytimeMs = 3_600_000L,
            totalSessions = 4,
        )

    @Test
    fun dashboardRendersExpandedLayoutWithSectionHeadings() {
        val state =
            DashboardUiState(
                playerName = "Ada",
                level = 4,
                totalXp = 900,
                stats =
                    CrossGameStats(
                        totalPlaytimeMs = 7_200_000L,
                        totalGames = 2,
                        totalAchievementsUnlocked = 5,
                        totalAchievements = 10,
                        currentStreak = 3,
                        longestStreak = 7,
                    ),
                recentlyPlayed = listOf(sampleGame("chess", "Chess"), sampleGame("sudoku", "Sudoku")),
                recentActivity =
                    listOf(
                        ActivityEventEntity(
                            id = 1L,
                            type = ActivityEventEntity.TYPE_ACHIEVEMENT_UNLOCKED,
                            gameId = "chess",
                            title = "First Win",
                            timestamp = 1_768_651_200_000L,
                        ),
                    ),
                installedGameIds = setOf("chess", "sudoku"),
                gameNames = mapOf("chess" to "Chess", "sudoku" to "Sudoku"),
            )
        rule.setContent { DynamicTheme { DashboardScreen(state, DashboardActions.Noop) } }
        rule.onNodeWithText("Ada").assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText("Chess").fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithText("Sudoku").assertIsDisplayed()
        val headings = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
        assertTrue(headings.isNotEmpty(), "Expected heading semantics on dashboard section headers")
    }

    @Test
    fun gamesListRendersOnExpandedWidth() {
        val games = listOf(sampleGame("chess", "Chess"), sampleGame("sudoku", "Sudoku"))
        rule.setContent {
            DynamicTheme {
                GamesListScreen(
                    GamesListUiState(games = games, installedGameIds = setOf("chess")),
                    GamesListActions.Noop,
                )
            }
        }
        rule.onNodeWithText("Chess").assertIsDisplayed()
        rule.onNodeWithText("Sudoku").assertIsDisplayed()
    }

    @Test
    fun profileScreenExpandedRendersStatsAndLevelHeadings() {
        val state =
            ProfileUiState(
                playerName = "Grace",
                level = 5,
                totalXp = 1_700,
                stats = CrossGameStats(totalGames = 3, totalSessions = 12, longestStreak = 6),
            )
        rule.setContent { DynamicTheme { ProfileScreen(state, ProfileActions.Noop) } }
        rule.onNodeWithText("Grace").assertIsDisplayed()
        rule.onNodeWithText("Stats").assertIsDisplayed()
        val headings = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
        assertTrue(headings.isNotEmpty())
    }

    @Test
    fun yuuScreenExpandedRendersAdaptiveGrid() {
        val yuus =
            listOf(
                YuuUiModel(1L, "Alpha", YuuFaceConfig(), isProfile = true, updatedAt = 1L),
                YuuUiModel(2L, "Beta", YuuFaceConfig(), isProfile = false, updatedAt = 2L),
            )
        rule.setContent {
            DynamicTheme {
                YuuScreen(
                    YuuListUiState(yuus = yuus, profileYuuId = 1L),
                    YuuListActions.Noop,
                )
            }
        }
        rule.onNodeWithText("Alpha").assertIsDisplayed()
        rule.onNodeWithText("Beta").assertIsDisplayed()
    }

    @Test
    fun controllerPadWideDeckHasAnalogStickContentDescription() {
        rule.setContent {
            DynamicTheme {
                ControllerPad(
                    state =
                        ControllerPadState(
                            clientState = ClientState.JOINED,
                            lobby = LobbyState(slots = listOf(PlayerSlot("1", "Ada", true)), racing = true),
                        ),
                    onConnect = {},
                    onProveCode = {},
                    onJoin = {},
                    onInput = { _, _, _, _ -> },
                    onLeave = {},
                    onRescan = {},
                )
            }
        }
        rule.onNodeWithContentDescription("Analog stick").assertIsDisplayed()
        rule.onNodeWithContentDescription("D-pad up").assertIsDisplayed()
        rule.onNodeWithText("Leave").assertIsDisplayed()
    }

    @Test
    fun levelBadgeSpeaksLevelAndInertActivityCardIsNotClickable() {
        val event =
            ActivityEventEntity(
                id = 9L,
                type = ActivityEventEntity.TYPE_LEVEL_UP,
                gameId = null,
                title = "Reached Level 5",
                timestamp = 1_768_651_200_000L,
            )
        rule.setContent {
            DynamicTheme {
                Column {
                    LevelBadge(level = 7)
                    ActivityItemCard(event = event, onGameClick = null)
                }
            }
        }
        rule.onNodeWithContentDescription("Level 7").assertIsDisplayed()
        assertTrue(rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("Reached Level 5").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun gameLauncherRejectsBlankAndUnknownPackages() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(LaunchOutcome.UNAVAILABLE, GameLauncher.launchOrInstall(ctx, ""))
        assertEquals(LaunchOutcome.UNAVAILABLE, GameLauncher.launchOrInstall(ctx, "   "))
        assertEquals(LaunchOutcome.UNAVAILABLE, GameLauncher.launchOrInstall(ctx, "unknown"))
    }
}
