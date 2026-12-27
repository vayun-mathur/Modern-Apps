package com.vayunmathur.games.kart

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.kart.data.CUPS
import com.vayunmathur.games.kart.data.KartItem
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.games.kart.platform.KartHudTelemetry
import com.vayunmathur.games.kart.platform.KartUiState
import com.vayunmathur.games.kart.platform.RacePhase
import com.vayunmathur.games.kart.ui.KartGameScreen
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.sdk.controller.LobbyState

/** Phone-shaped, roughly 1080x2340 at xxhdpi — matches [MetadataPreviews]. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Translation-only previews (`group = "translate"`) covering non-store race & HUD states
 * so `git.maproj.org/translate` has red-box context for every UI string without
 * altering the F-Droid phone store listing.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90Loading() {
        Screen(
            state = KartUiState(cup = null),
            phase = RacePhase.Lobby(LobbyState(gameId = "kart")),
        )
    }

    @PreviewTest
    @Preview(name = "91-countdown", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91Countdown() {
        Screen(
            state = KartUiState(cup = CUPS[0]),
            phase = RacePhase.Countdown(secondsLeft = 3),
        )
    }

    @PreviewTest
    @Preview(name = "92-racing-laps", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92RacingLaps() {
        Screen(
            state = KartUiState(cup = CUPS[0]),
            phase =
                RacePhase.Racing(
                    order = listOf("you", "ai-0", "ai-1"),
                    lapProgress = mapOf("you" to 0.65f, "ai-0" to 0.55f, "ai-1" to 0.40f),
                    playerLap = 1,
                    totalLaps = 3,
                    lastLapMs = 24_318L,
                    bestLapMs = 23_904L,
                    telemetry =
                        KartHudTelemetry(
                            speedKmh = 138,
                            heldItem = KartItem.NONE,
                            driftCharge = 0.4f,
                            elapsedRaceMs = 51_200L,
                            trackId = 0,
                            localPlayerId = "you",
                        ),
                ),
        )
    }

    @PreviewTest
    @Preview(name = "93-results", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93Results() {
        Screen(
            state = KartUiState(cup = CUPS[0]),
            phase =
                RacePhase.Results(
                    winner = "you",
                    order = listOf("you", "ai-0", "ai-1"),
                ),
        )
    }

    @PreviewTest
    @Preview(name = "94-hud-boost-warn", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94HudBoostWarn() {
        Screen(
            state = KartUiState(cup = CUPS[1]),
            phase =
                RacePhase.Racing(
                    order = listOf("ai-0", "you", "ai-1", "ai-2"),
                    lapProgress = mapOf("ai-0" to 0.70f, "you" to 0.62f, "ai-1" to 0.50f, "ai-2" to 0.35f),
                    playerLap = 1,
                    totalLaps = 3,
                    telemetry =
                        KartHudTelemetry(
                            speedKmh = 185,
                            heldItem = KartItem.GREEN_SHELL,
                            isBoosting = true,
                            wrongWay = true,
                            elapsedRaceMs = 36_400L,
                            trackId = 4,
                            localPlayerId = "you",
                        ),
                ),
        )
    }

    @PreviewTest
    @Preview(name = "95-hud-star-red", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95HudStarRed() {
        Screen(
            state = KartUiState(cup = CUPS[2]),
            phase =
                RacePhase.Racing(
                    order = listOf("ai-0", "ai-1", "you", "ai-2"),
                    lapProgress = mapOf("ai-0" to 0.80f, "ai-1" to 0.72f, "you" to 0.66f, "ai-2" to 0.50f),
                    playerLap = 2,
                    totalLaps = 3,
                    telemetry =
                        KartHudTelemetry(
                            speedKmh = 192,
                            heldItem = KartItem.RED_SHELL,
                            isStarActive = true,
                            elapsedRaceMs = 68_100L,
                            trackId = 8,
                            localPlayerId = "you",
                        ),
                ),
        )
    }

    @PreviewTest
    @Preview(name = "96-hud-banana-4th", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96HudBananaFourth() {
        Screen(
            state = KartUiState(cup = CUPS[0]),
            phase =
                RacePhase.Racing(
                    order = listOf("ai-0", "ai-1", "ai-2", "you"),
                    lapProgress = mapOf("ai-0" to 0.80f, "ai-1" to 0.72f, "ai-2" to 0.66f, "you" to 0.50f),
                    playerLap = 0,
                    totalLaps = 3,
                    telemetry =
                        KartHudTelemetry(
                            speedKmh = 122,
                            heldItem = KartItem.BANANA,
                            driftCharge = 0.9f,
                            driftTier = 2,
                            elapsedRaceMs = 19_800L,
                            trackId = 2,
                            localPlayerId = "you",
                        ),
                ),
        )
    }

    @PreviewTest
    @Preview(name = "97-hud-star-item", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97HudStarItem() {
        Screen(
            state = KartUiState(cup = CUPS[2]),
            phase =
                RacePhase.Racing(
                    order = listOf("you", "ai-0", "ai-1", "ai-2"),
                    lapProgress = mapOf("you" to 0.45f, "ai-0" to 0.40f, "ai-1" to 0.35f, "ai-2" to 0.30f),
                    playerLap = 0,
                    totalLaps = 3,
                    telemetry =
                        KartHudTelemetry(
                            speedKmh = 140,
                            heldItem = KartItem.STAR,
                            elapsedRaceMs = 15_000L,
                            trackId = 11,
                            localPlayerId = "you",
                        ),
                ),
        )
    }

    @Composable
    private fun Screen(
        state: KartUiState,
        phase: RacePhase,
    ) {
        DynamicTheme(darkTheme = true) {
            KartGameScreen(
                state = state,
                phase = phase,
                actions = KartGameActions.Noop,
            )
        }
    }
}
