package com.vayunmathur.games.kart

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.kart.data.ARENAS
import com.vayunmathur.games.kart.data.CUPS
import com.vayunmathur.games.kart.data.CupRecord
import com.vayunmathur.games.kart.data.CupTrophy
import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.KartBuild
import com.vayunmathur.games.kart.data.KartItem
import com.vayunmathur.games.kart.data.KartProgress
import com.vayunmathur.games.kart.data.TimeTrialRecord
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.games.kart.platform.KartHudTelemetry
import com.vayunmathur.games.kart.platform.KartUiState
import com.vayunmathur.games.kart.platform.PlayerQuadTelemetry
import com.vayunmathur.games.kart.platform.RacePhase
import com.vayunmathur.games.kart.ui.KartGameScreen
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.sdk.controller.LobbyState
import com.vayunmathur.sdk.controller.PlayerSlot

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val TABLET = "spec:width=960dp,height=720dp,dpi=240"

/** Translation-only previews (`group = "translate"`) covering lobby modes, builder, and results. */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90Loading() {
        Screen(KartUiState(cup = null), RacePhase.Lobby(LobbyState(gameId = "kart")))
    }

    @PreviewTest
    @Preview(name = "91-countdown", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91Countdown() {
        Screen(KartUiState(cup = CUPS[0]), RacePhase.Countdown(secondsLeft = 2, rocketChargeReady = true))
    }

    @PreviewTest
    @Preview(name = "92-vs-builder-tablet", device = TABLET, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92VsBuilderTablet() {
        Screen(
            KartUiState(
                cup = CUPS[1],
                progress =
                    KartProgress(
                        currentCup = 1,
                        gameMode = GameMode.VS_RACE,
                        audioMuted = true,
                        build = KartBuild(driverId = 1),
                        cupRecords = mapOf("1:1" to CupRecord(CupTrophy.SILVER, 0)),
                    ),
                selectedTrack = CUPS[1].tracks[0],
            ),
            RacePhase.Lobby(LobbyState(gameId = "kart")),
        )
    }

    @PreviewTest
    @Preview(name = "93-battle-lobby", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93BattleLobby() {
        Screen(
            KartUiState(
                cup = CUPS[0],
                progress = KartProgress(gameMode = GameMode.BALLOON_BATTLE),
                selectedTrack = ARENAS[0],
            ),
            RacePhase.Lobby(LobbyState(gameId = "kart")),
        )
    }

    @PreviewTest
    @Preview(name = "94-time-trial-lobby", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94TimeTrialLobby() {
        Screen(
            KartUiState(
                cup = CUPS[2],
                progress =
                    KartProgress(
                        currentCup = 2,
                        gameMode = GameMode.TIME_TRIALS,
                        cupRecords = mapOf("2:1" to CupRecord(CupTrophy.BRONZE, 0)),
                        timeTrials = mapOf(8 to TimeTrialRecord(bestTotalMs = 74_250L, bestLapMs = 24_100L)),
                    ),
                selectedTrack = CUPS[2].tracks[0],
            ),
            RacePhase.Lobby(LobbyState(gameId = "kart")),
        )
    }

    @PreviewTest
    @Preview(name = "95-results-gp", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95ResultsGrandPrix() {
        Screen(
            KartUiState(cup = CUPS[0]),
            RacePhase.Results(
                winner = "you",
                order = listOf("you", "ai-0", "ai-1"),
                gameMode = GameMode.GRAND_PRIX,
                racePoints = mapOf("you" to 15, "ai-0" to 12, "ai-1" to 10),
                cumulativePoints = mapOf("you" to 45, "ai-0" to 36, "ai-1" to 30),
                seriesRaceIndex = 2,
                seriesRaceCount = 4,
                canAdvanceSeries = true,
                awardedTrophy = CupTrophy.GOLD,
                awardedStars = 3,
            ),
        )
    }

    @PreviewTest
    @Preview(name = "96-results-tt-battle", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96ResultsTimeTrial() {
        Screen(
            KartUiState(cup = CUPS[0]),
            RacePhase.Results(
                winner = "you",
                order = listOf("you"),
                gameMode = GameMode.TIME_TRIALS,
                totalRaceMs = 74_820L,
                bestLapMs = 23_904L,
                isNewRecord = true,
            ),
        )
    }

    @PreviewTest
    @Preview(name = "97-results-battle", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97ResultsBattle() {
        Screen(
            KartUiState(cup = CUPS[0], selectedTrack = ARENAS[0]),
            RacePhase.Results(
                winner = "you",
                order = listOf("you", "ai-0"),
                gameMode = GameMode.BALLOON_BATTLE,
                battleScores = mapOf("you" to 8, "ai-0" to 4),
            ),
        )
    }

    @PreviewTest
    @Preview(name = "98-racing-battle-balloon", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98RacingBalloonBattle() {
        Screen(
            KartUiState(cup = CUPS[0], selectedTrack = ARENAS[0]),
            RacePhase.Racing(
                order = listOf("you", "ai-0", "ai-1"),
                lapProgress = mapOf("you" to 0.5f, "ai-0" to 0.4f, "ai-1" to 0.3f),
                playerLap = 0,
                totalLaps = 3,
                lastLapMs = 24_318L,
                bestLapMs = 23_904L,
                telemetry =
                    KartHudTelemetry(
                        speedKmh = 112,
                        heldItem = KartItem.NONE,
                        balloons = 3,
                        battleScore = 4,
                        battleTimeLeftMs = 64_200L,
                        gameMode = GameMode.BALLOON_BATTLE,
                        trackId = 16,
                        localPlayerId = "you",
                    ),
            ),
        )
    }

    @PreviewTest
    @Preview(name = "99-racing-coin-runners", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99RacingCoinRunners() {
        Screen(
            KartUiState(cup = CUPS[0], selectedTrack = ARENAS[1]),
            RacePhase.Racing(
                order = listOf("ai-0", "you", "ai-1"),
                lapProgress = mapOf("ai-0" to 0.6f, "you" to 0.5f, "ai-1" to 0.4f),
                playerLap = 0,
                totalLaps = 3,
                telemetry =
                    KartHudTelemetry(
                        speedKmh = 134,
                        heldItem = KartItem.ROCKET_POD,
                        secondaryItem = KartItem.SOOT_CLOUD,
                        isBulletActive = true,
                        coins = 14,
                        battleTimeLeftMs = 45_000L,
                        gameMode = GameMode.COIN_RUNNERS,
                        trackId = 17,
                        localPlayerId = "you",
                    ),
            ),
        )
    }

    @PreviewTest
    @Preview(name = "99a-tv-lobby-yuu-slots", device = TABLET, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aTvLobbyYuuSlots() {
        Screen(
            KartUiState(
                cup = CUPS[0],
                selectedTrack = CUPS[0].tracks[0],
                activeYuuName = "Alex",
            ),
            RacePhase.Lobby(
                LobbyState(
                    gameId = "kart",
                    slots =
                        listOf(
                            PlayerSlot("pad-1", "", remote = false),
                            PlayerSlot("phone-1", "Alex", remote = true),
                        ),
                ),
            ),
        )
    }

    @PreviewTest
    @Preview(name = "99b-split-screen-3p", device = TABLET, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bSplitScreen3p() {
        Screen(
            KartUiState(cup = CUPS[0], selectedTrack = CUPS[0].tracks[0]),
            RacePhase.Racing(
                order = listOf("p1", "p2", "p3", "ai-0"),
                lapProgress = mapOf("p1" to 1f, "p2" to 0.7f, "p3" to 0.4f, "ai-0" to 0.3f),
                playerLap = 2,
                totalLaps = 3,
                names = mapOf("p1" to "Alex", "p2" to "Sam", "p3" to "Kai"),
                humanPlayers =
                    listOf(
                        PlayerQuadTelemetry(
                            slotIndex = 0,
                            playerId = "p1",
                            displayName = "Alex",
                            place = 1,
                            lap = 3,
                            totalLaps = 3,
                            coins = 10,
                            heldItem = KartItem.SOLAR_PRISM,
                            finished = true,
                        ),
                        PlayerQuadTelemetry(
                            slotIndex = 1,
                            playerId = "p2",
                            displayName = "Sam",
                            place = 2,
                            lap = 2,
                            totalLaps = 3,
                            coins = 6,
                            heldItem = KartItem.SEEKER_DRONE,
                            secondaryItem = KartItem.TURBO_CELL,
                            driftTier = 3,
                        ),
                        PlayerQuadTelemetry(
                            slotIndex = 2,
                            playerId = "p3",
                            displayName = "Kai",
                            place = 3,
                            lap = 1,
                            totalLaps = 3,
                            coins = 3,
                            heldItem = KartItem.SLIME_POD,
                            wrongWay = true,
                        ),
                    ),
            ),
        )
    }

    @PreviewTest
    @Preview(name = "99c-paused-overlay", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cPausedOverlay() {
        Screen(
            KartUiState(cup = CUPS[0], selectedTrack = CUPS[0].tracks[0]),
            RacePhase.Racing(
                order = listOf("p1", "ai-0"),
                lapProgress = mapOf("p1" to 0.5f, "ai-0" to 0.4f),
                playerLap = 1,
                totalLaps = 3,
                isPaused = true,
            ),
        )
    }

    @Composable
    private fun Screen(
        state: KartUiState,
        phase: RacePhase,
    ) {
        DynamicTheme(darkTheme = true) {
            KartGameScreen(state = state, phase = phase, actions = KartGameActions.Noop)
        }
    }
}
