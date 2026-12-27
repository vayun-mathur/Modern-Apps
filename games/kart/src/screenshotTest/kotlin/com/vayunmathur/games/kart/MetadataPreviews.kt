package com.vayunmathur.games.kart

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.kart.data.CUPS
import com.vayunmathur.games.kart.data.KartItem
import com.vayunmathur.games.kart.data.KartProgress
import com.vayunmathur.games.kart.data.SpeedClass
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.games.kart.platform.KartHudTelemetry
import com.vayunmathur.games.kart.platform.KartUiState
import com.vayunmathur.games.kart.platform.RacePhase
import com.vayunmathur.games.kart.ui.KartGameScreen
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.sdk.controller.LobbyState
import com.vayunmathur.sdk.controller.PlayerSlot

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * The store listing images.
 *
 * Previews must be members of a class and carry both `@PreviewTest` and `@Preview`, or the screenshot
 * engine discovers no tests. The `PreviewN` names set the order they appear in the listing, because
 * the collector sorts by filename. Run `./gradlew :games:kart:metadata`.
 */
class MetadataPreviews {
    @PreviewTest
    @Preview(name = "1-garage", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Garage() {
        Garage(
            KartUiState(
                cup = CUPS[0],
                progress = KartProgress(currentCup = 0, racesWon = 6, selectedTrack = 1),
                selectedTrack = CUPS[0].tracks[1],
                speedClass = SpeedClass.CC_100,
            ),
            RacePhase.Lobby(LobbyState(gameId = "kart")),
        )
    }

    @PreviewTest
    @Preview(name = "2-racing", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Racing() {
        Garage(
            KartUiState(cup = CUPS[0], selectedTrack = CUPS[0].tracks[1]),
            RacePhase.Racing(
                order = listOf("you", "ai-0", "ai-1", "ai-2"),
                lapProgress = mapOf("you" to 0.65f, "ai-0" to 0.55f, "ai-1" to 0.42f, "ai-2" to 0.30f),
                playerLap = 1,
                totalLaps = 3,
                telemetry =
                    KartHudTelemetry(
                        speedKmh = 144,
                        heldItem = KartItem.MUSHROOM,
                        driftCharge = 0.6f,
                        driftTier = 1,
                        elapsedRaceMs = 42_500L,
                        trackId = 1,
                        localPlayerId = "you",
                    ),
            ),
        )
    }

    @PreviewTest
    @Preview(name = "3-late-cup", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3LateCup() {
        Garage(
            KartUiState(
                cup = CUPS[2],
                progress =
                    KartProgress(
                        currentCup = 2,
                        racesWon = 11,
                        selectedTrack = 3,
                        speedClass = SpeedClass.CC_150,
                    ),
                selectedTrack = CUPS[2].tracks[3],
                speedClass = SpeedClass.CC_150,
            ),
            RacePhase.Lobby(
                LobbyState(
                    slots = listOf(PlayerSlot("p1", "You", remote = false)),
                    gameId = "kart",
                ),
            ),
        )
    }

    @Composable
    private fun Garage(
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
