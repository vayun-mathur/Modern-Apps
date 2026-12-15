package com.vayunmathur.games.kart

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.kart.data.CUPS
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.games.kart.platform.KartUiState
import com.vayunmathur.games.kart.platform.RacePhase
import com.vayunmathur.games.kart.ui.KartGameScreen
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.sdk.controller.LobbyState

/** Phone-shaped, roughly 1080x2340 at xxhdpi — matches [MetadataPreviews]. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Translation-only previews (`group = "translate"`) covering non-store race states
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
