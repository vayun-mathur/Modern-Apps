package com.vayunmathur.games.kart.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.CUPS
import com.vayunmathur.games.kart.data.KartProgress
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.games.kart.platform.KartUiState
import com.vayunmathur.games.kart.platform.RacePhase
import com.vayunmathur.sdk.controller.LobbyState
import com.vayunmathur.sdk.controller.PlayerSlot
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class KartGameScreenTest {
    @get:Rule val rule = createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun str(
        id: Int,
        vararg args: Any,
    ) = ctx.getString(id, *args)

    private fun plural(
        id: Int,
        count: Int,
    ) = ctx.resources.getQuantityString(id, count, count)

    private class RecordingActions : KartGameActions {
        var starts = 0
        var backs = 0
        var selectedCup: Int? = null
        var selectedTrack: Int? = null
        var selectedSpeed: com.vayunmathur.games.kart.data.SpeedClass? = null
        var touch: com.vayunmathur.games.kart.domain.TouchDriveState? = null

        override fun startRace() {
            starts++
        }

        override fun backToLobby() {
            backs++
        }

        override fun selectCup(cupIndex: Int) {
            selectedCup = cupIndex
        }

        override fun selectTrack(trackIndex: Int) {
            selectedTrack = trackIndex
        }

        override fun selectSpeedClass(speedClass: com.vayunmathur.games.kart.data.SpeedClass) {
            selectedSpeed = speedClass
        }

        override fun onTouchDrive(state: com.vayunmathur.games.kart.domain.TouchDriveState) {
            touch = state
        }
    }

    @Test fun lobbyLoadingWhenCupMissing() {
        rule.setContent {
            KartGameScreen(KartUiState(cup = null), RacePhase.Lobby(LobbyState(gameId = "kart")), KartGameActions.Noop)
        }
        rule.onNodeWithText(str(R.string.garage_loading)).assertIsDisplayed()
    }

    @Test fun lobbyShowsCupWinsSeatsAndStartFires() {
        val actions = RecordingActions()
        val lobby =
            LobbyState(
                gameId = "kart",
                slots =
                    listOf(
                        PlayerSlot("p1", "You", remote = false),
                        PlayerSlot("p2", "Phone", remote = true),
                    ),
            )
        rule.setContent {
            KartGameScreen(
                KartUiState(cup = CUPS[1], progress = KartProgress(currentCup = 1, racesWon = 3, bestLapMs = 10_000L)),
                RacePhase.Lobby(lobby),
                actions,
            )
        }
        rule.onNodeWithText(str(R.string.cup_title, "Flower Cup")).assertIsDisplayed()
        rule.onNodeWithText(plural(R.plurals.cup_tracks, 4)).assertIsDisplayed()
        rule.onNodeWithText(plural(R.plurals.races_won, 3)).assertIsDisplayed()
        rule.onNodeWithText(plural(R.plurals.lobby_seats, 2)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.start_race)).performClick()
        assertEquals(1, actions.starts)
        assertEquals(0, actions.backs)
    }

    @Test fun lobbyShowsOpenLanAndDriverNames() {
        val lobby =
            LobbyState(
                gameId = "kart",
                slots =
                    listOf(
                        PlayerSlot("p1", "You", remote = false),
                        PlayerSlot("p2", "Pixel 9", remote = true),
                    ),
            )
        rule.setContent {
            KartGameScreen(
                KartUiState(cup = CUPS[0], progress = KartProgress()),
                RacePhase.Lobby(lobby),
                KartGameActions.Noop,
            )
        }
        // Open broadcast, no pairing code anywhere to type.
        rule.onNodeWithText(str(R.string.lan_open_lobby)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.lobby_drivers, "You, Pixel 9")).assertIsDisplayed()
    }

    @Test fun racingShowsLanDriverNames() {
        val phase =
            RacePhase.Racing(
                order = listOf("p1", "p2", "ai-0"),
                lapProgress = emptyMap(),
                playerLap = 0,
                totalLaps = 3,
                names = mapOf("p1" to "You", "p2" to "Pixel 9"),
            )
        rule.setContent { KartGameScreen(KartUiState(cup = CUPS[0]), phase, KartGameActions.Noop) }
        rule.onNodeWithText(str(R.string.race_place, 1, "You")).assertExists()
        rule.onNodeWithText(str(R.string.race_place, 2, "Pixel 9")).assertExists()
        rule.onNodeWithText(str(R.string.race_place, 3, "Rival 0")).assertExists()
    }

    @Test fun lobbyWithoutWinsOrSeatsHidesThoseRows() {
        rule.setContent {
            KartGameScreen(
                KartUiState(cup = CUPS[0], progress = KartProgress()),
                RacePhase.Lobby(LobbyState(gameId = "kart")),
                KartGameActions.Noop,
            )
        }
        rule.onNodeWithText(str(R.string.start_race)).assertIsDisplayed()
        rule.onNodeWithText(plural(R.plurals.races_won, 0)).assertDoesNotExist()
    }

    @Test fun countdownShowsNumberAndHint() {
        rule.setContent {
            KartGameScreen(KartUiState(cup = CUPS[0]), RacePhase.Countdown(2), KartGameActions.Noop)
        }
        rule.onNodeWithText("2").assertIsDisplayed()
        rule.onNodeWithText(str(R.string.countdown_hint)).assertIsDisplayed()
    }

    @Test fun racingShowsLapTimesAndStandings() {
        val phase =
            RacePhase.Racing(
                order = listOf("p1", "ai-0", "ai-12"),
                lapProgress = mapOf("p1" to 0.5f, "ai-0" to 0.25f),
                playerLap = 1,
                totalLaps = 3,
                lastLapMs = 83_456L,
                bestLapMs = 61_005L,
            )
        rule.setContent { KartGameScreen(KartUiState(cup = CUPS[2]), phase, KartGameActions.Noop) }
        rule.onNodeWithText(str(R.string.race_lap, 2, 3)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.race_last_lap, "1:23.456")).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.race_best_lap, "1:01.005")).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.race_place, 1, "You")).assertExists()
        rule.onNodeWithText(str(R.string.race_place, 2, "Rival 0")).assertExists()
        rule.onNodeWithText(str(R.string.race_place, 3, "Rival 12")).assertExists()
    }

    @Test fun racingWithoutLapTimesHidesTimeRows() {
        val phase =
            RacePhase.Racing(
                order = listOf("p1"),
                lapProgress = emptyMap(),
                playerLap = 0,
                totalLaps = 3,
            )
        rule.setContent { KartGameScreen(KartUiState(cup = CUPS[0]), phase, KartGameActions.Noop) }
        rule.onNodeWithText(str(R.string.race_lap, 1, 3)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.race_place, 1, "You")).assertIsDisplayed()
    }

    @Test fun resultsShowsWinnerAndBackFires() {
        val actions = RecordingActions()
        val phase = RacePhase.Results(winner = "ai-1", order = listOf("ai-1", "p1"))
        rule.setContent { KartGameScreen(KartUiState(cup = CUPS[0]), phase, actions) }
        rule.onNodeWithText(str(R.string.results_title)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.race_place, 1, "Rival 1")).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.race_place, 2, "You")).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.back_to_lobby)).performClick()
        assertEquals(1, actions.backs)
        assertEquals(0, actions.starts)
    }

    @Test fun racingShowsTouchControls() {
        val phase =
            RacePhase.Racing(
                order = listOf("p1"),
                lapProgress = emptyMap(),
                playerLap = 0,
                totalLaps = 3,
            )
        rule.setContent { KartGameScreen(KartUiState(cup = CUPS[0]), phase, KartGameActions.Noop) }
        rule.onNodeWithText(str(R.string.touch_left)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.touch_right)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.touch_gas)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.touch_brake)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.touch_drift)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.touch_item)).assertIsDisplayed()
    }

    @Test fun racingTouchControlsSupportSimultaneousHold() {
        val actions = RecordingActions()
        val phase =
            RacePhase.Racing(
                order = listOf("p1"),
                lapProgress = emptyMap(),
                playerLap = 0,
                totalLaps = 3,
            )
        rule.setContent { KartGameScreen(KartUiState(cup = CUPS[0]), phase, actions) }
        rule.onNodeWithText(str(R.string.touch_gas)).performTouchInput { down(pointerId = 0, position = center) }
        assertEquals(
            com.vayunmathur.games.kart.domain
                .TouchDriveState(gas = true),
            actions.touch,
        )
        rule.onNodeWithText(str(R.string.touch_left)).performTouchInput { down(pointerId = 1, position = center) }
        assertEquals(
            com.vayunmathur.games.kart.domain
                .TouchDriveState(steerLeft = true, gas = true),
            actions.touch,
        )
        rule.onNodeWithText(str(R.string.touch_left)).performTouchInput { up(pointerId = 1) }
        assertEquals(
            com.vayunmathur.games.kart.domain
                .TouchDriveState(gas = true),
            actions.touch,
        )
        rule.onNodeWithText(str(R.string.touch_gas)).performTouchInput { up(pointerId = 0) }
        assertEquals(com.vayunmathur.games.kart.domain.TouchDriveState.RELEASED, actions.touch)
    }

    @Test fun racingClampsLapDisplayToTotalLaps() {
        val phase =
            RacePhase.Racing(
                order = listOf("p1"),
                lapProgress = mapOf("p1" to 1f),
                playerLap = 3,
                totalLaps = 3,
            )
        rule.setContent { KartGameScreen(KartUiState(cup = CUPS[0]), phase, KartGameActions.Noop) }
        rule.onNodeWithText(str(R.string.race_lap, 3, 3)).assertIsDisplayed()
    }

    @Test fun lobbyCupTrackAndSpeedClassSelectorsFireActions() {
        val actions = RecordingActions()
        rule.setContent {
            KartGameScreen(
                KartUiState(
                    cup = CUPS[0],
                    selectedTrack = CUPS[0].tracks[0],
                    speedClass = com.vayunmathur.games.kart.data.SpeedClass.CC_100,
                ),
                RacePhase.Lobby(LobbyState(gameId = "kart")),
                actions,
            )
        }
        rule.onNodeWithText("Flower").performClick()
        assertEquals(1, actions.selectedCup)
        rule.onNodeWithText("Palm Coast").performClick()
        assertEquals(2, actions.selectedTrack)
        rule.onNodeWithText(str(R.string.speed_cc, 150)).performClick()
        assertEquals(com.vayunmathur.games.kart.data.SpeedClass.CC_150, actions.selectedSpeed)
    }

    @Test fun racingHudShowsPositionSpeedItemWrongWayAndBoost() {
        val phase =
            RacePhase.Racing(
                order = listOf("ai-0", "p1", "ai-1", "ai-2"),
                lapProgress = mapOf("ai-0" to 0.7f, "p1" to 0.6f, "ai-1" to 0.4f, "ai-2" to 0.2f),
                playerLap = 1,
                totalLaps = 3,
                telemetry =
                    com.vayunmathur.games.kart.platform.KartHudTelemetry(
                        speedKmh = 162,
                        heldItem = com.vayunmathur.games.kart.data.KartItem.SEEKER_DRONE,
                        isBoosting = true,
                        wrongWay = true,
                        elapsedRaceMs = 35_400L,
                        trackId = 8,
                        localPlayerId = "p1",
                    ),
            )
        rule.setContent { KartGameScreen(KartUiState(cup = CUPS[2]), phase, KartGameActions.Noop) }
        rule.onNodeWithText(str(R.string.place_2nd)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.race_speed_kmh, 162)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.item_red_shell)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.hud_boost_active)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.race_wrong_way)).assertIsDisplayed()
    }

    @Test fun noopActionsAreHarmless() {
        KartGameActions.Noop.startRace()
        KartGameActions.Noop.backToLobby()
        KartGameActions.Noop.selectCup(1)
        KartGameActions.Noop.selectTrack(2)
        KartGameActions.Noop.selectSpeedClass(com.vayunmathur.games.kart.data.SpeedClass.CC_150)
        KartGameActions.Noop.onTouchDrive(
            com.vayunmathur.games.kart.domain
                .TouchDriveState(gas = true),
        )
    }
}
