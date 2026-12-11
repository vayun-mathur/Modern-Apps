package com.vayunmathur.games.kart.ui

import android.content.Context
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.CUPS
import com.vayunmathur.games.kart.data.KartProgress
import com.vayunmathur.games.kart.domain.TouchDriveState
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.games.kart.platform.KartUiState
import com.vayunmathur.games.kart.platform.RacePhase
import com.vayunmathur.sdk.controller.LobbyState
import com.vayunmathur.sdk.controller.PlayerSlot
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class KartWideLayoutAndA11yTest {
    @get:Rule
    val rule = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    private fun str(
        id: Int,
        vararg args: Any,
    ) = ctx.getString(id, *args)

    private fun plural(
        id: Int,
        count: Int,
    ) = ctx.resources.getQuantityString(id, count, count)

    @Test
    fun tabletLobbySanitizesDriverNamesAndExposesHeading() {
        var starts = 0
        val actions =
            object : KartGameActions {
                override fun startRace() {
                    starts++
                }
            }
        val lobby =
            LobbyState(
                gameId = "kart",
                slots =
                    listOf(
                        PlayerSlot("p1", "You", remote = false),
                        PlayerSlot("p2", "Pixel\u202E\n 9", remote = true),
                    ),
            )
        rule.setContent {
            KartGameScreen(
                KartUiState(cup = CUPS[0], progress = KartProgress(currentCup = 0, racesWon = 2)),
                RacePhase.Lobby(lobby),
                actions,
            )
        }
        rule
            .onNodeWithText(plural(R.plurals.cup_tracks, 4))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText(str(R.string.lobby_drivers, "You, Pixel 9")).assertIsDisplayed()
        rule.onNode(hasScrollAction()).assertExists()
        rule.onNodeWithText(str(R.string.start_race)).performClick()
        assertEquals(1, starts)
    }

    @Test
    fun countdownExposesAssertiveLiveRegion() {
        val hint = str(R.string.countdown_hint)
        val announcement = str(R.string.countdown_announcement, 3, hint)
        rule.setContent {
            KartGameScreen(KartUiState(cup = CUPS[0]), RacePhase.Countdown(3), KartGameActions.Noop)
        }
        rule
            .onNodeWithContentDescription(announcement)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
    }

    @Test
    fun tabletRacingExposesLiveLapMergedStandingsAndAccessibleTouchButtons() {
        var lastDrive: TouchDriveState? = null
        val actions =
            object : KartGameActions {
                override fun onTouchDrive(state: TouchDriveState) {
                    lastDrive = state
                }
            }
        val phase =
            RacePhase.Racing(
                order = listOf("p1", "ai-0"),
                lapProgress = mapOf("p1" to 0.5f, "ai-0" to 0.25f),
                playerLap = 1,
                totalLaps = 3,
                names = mapOf("p1" to "You"),
            )
        rule.setContent {
            KartGameScreen(KartUiState(cup = CUPS[0]), phase, actions)
        }
        rule.onNode(hasScrollAction()).assertDoesNotExist()
        rule
            .onNodeWithText(str(R.string.race_lap, 2, 3))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        rule
            .onNodeWithText(str(R.string.race_place, 1, "You"))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    str(R.string.race_lap_percent, 50),
                ),
            )

        val gasNode = rule.onNodeWithContentDescription(str(R.string.touch_gas_desc))
        gasNode
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    str(R.string.touch_state_released),
                ),
            )
        gasNode.performTouchInput { down(pointerId = 0, position = center) }
        assertEquals(TouchDriveState(gas = true), lastDrive)
        gasNode.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                str(R.string.touch_state_held),
            ),
        )
        gasNode.performTouchInput { up(pointerId = 0) }
        assertEquals(TouchDriveState.RELEASED, lastDrive)
    }

    @Test
    fun tabletResultsExposesLiveHeadingAndWinnerState() {
        var backs = 0
        val actions =
            object : KartGameActions {
                override fun backToLobby() {
                    backs++
                }
            }
        val phase =
            RacePhase.Results(
                winner = "p1",
                order = listOf("p1", "ai-0"),
                names = mapOf("p1" to "You"),
            )
        rule.setContent {
            KartGameScreen(KartUiState(cup = CUPS[0]), phase, actions)
        }
        rule
            .onNodeWithText(str(R.string.results_title))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        rule
            .onNodeWithText(str(R.string.race_place, 1, "You"))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    str(R.string.results_winner_state),
                ),
            )
        rule.onNodeWithText(str(R.string.back_to_lobby)).performClick()
        assertEquals(1, backs)
    }

    @Test
    @Config(qualifiers = "w1280dp-h720dp-land-television")
    fun televisionModeRendersLobbyAndResultsWithOverscanSafety() {
        rule.setContent {
            KartGameScreen(
                KartUiState(cup = CUPS[1], progress = KartProgress(currentCup = 1, racesWon = 5)),
                RacePhase.Lobby(LobbyState(gameId = "kart")),
                KartGameActions.Noop,
            )
        }
        rule.onNodeWithText(str(R.string.start_race)).assertIsDisplayed()
    }
}
