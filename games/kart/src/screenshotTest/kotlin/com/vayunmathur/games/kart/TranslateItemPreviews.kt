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

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Translation-only previews ensuring every held item string gets a standalone red-box capture. */
class TranslateItemPreviews {
    @PreviewTest
    @Preview(name = "72-item-golden", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview72Golden() = Hud(listOf("you", "ai-0"), KartItem.OVERDRIVE_CORE, KartItem.NONE)

    @PreviewTest
    @Preview(name = "73-item-triple-green", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview73TripleGreen() = Hud(listOf("you", "ai-0"), KartItem.TRIPLE_DISCS, KartItem.NONE)

    @PreviewTest
    @Preview(name = "74-item-red-shell", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview74RedShell() = Hud(listOf("you", "ai-0"), KartItem.SEEKER_DRONE, KartItem.NONE)

    @PreviewTest
    @Preview(name = "75-item-triple-red", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview75TripleRed() = Hud(listOf("you", "ai-0"), KartItem.TRIPLE_SEEKERS, KartItem.NONE)

    @PreviewTest
    @Preview(name = "76-item-triple-banana", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview76TripleBanana() = Hud(listOf("you", "ai-0"), KartItem.TRIPLE_SLIME, KartItem.NONE)

    @PreviewTest
    @Preview(name = "77-item-sonic-horn", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview77SonicHorn() = Hud(listOf("you", "ai-0"), KartItem.SHOCK_RING, KartItem.NONE)

    @PreviewTest
    @Preview(name = "78-item-lightning", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview78Lightning() = Hud(listOf("you", "ai-0"), KartItem.EMP_PULSE, KartItem.NONE)

    @PreviewTest
    @Preview(name = "79-item-phantom", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview79Phantom() = Hud(listOf("you", "ai-0"), KartItem.SOOT_CLOUD, KartItem.NONE)

    @PreviewTest
    @Preview(name = "80-item-boost-warn", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview80BoostWarn() =
        Hud(
            order = listOf("ai-0", "you", "ai-1", "ai-2"),
            primary = KartItem.BUMPER_DISC,
            secondary = KartItem.TRIPLE_DISCS,
            isBoosting = true,
            wrongWay = true,
        )

    @PreviewTest
    @Preview(name = "81-item-star", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview81Star() =
        Hud(
            order = listOf("ai-0", "ai-1", "you", "ai-2"),
            primary = KartItem.SOLAR_PRISM,
            secondary = KartItem.TRIPLE_SEEKERS,
            isStarActive = true,
        )

    @PreviewTest
    @Preview(name = "82-item-blue", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview82Blue() =
        Hud(
            order = listOf("ai-0", "ai-1", "ai-2", "you"),
            primary = KartItem.SKY_STRIKER,
            secondary = KartItem.SHOCK_RING,
        )

    @PreviewTest
    @Preview(name = "83-item-banana", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview83Banana() = Hud(listOf("you", "ai-0"), KartItem.SLIME_POD, KartItem.NONE)

    @PreviewTest
    @Preview(name = "84-item-bomb", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview84Bomb() = Hud(listOf("you", "ai-0"), KartItem.SPARK_MINE, KartItem.NONE)

    @PreviewTest
    @Preview(name = "85-item-triple-turbo", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview85TripleTurbo() = Hud(listOf("you", "ai-0"), KartItem.TRIPLE_TURBO, KartItem.NONE)

    @PreviewTest
    @Preview(name = "86-item-coin-pack", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview86CoinPack() = Hud(listOf("you", "ai-0"), KartItem.KADO_TOKEN, KartItem.NONE)

    @Composable
    private fun Hud(
        order: List<String>,
        primary: KartItem,
        secondary: KartItem,
        isBoosting: Boolean = false,
        isStarActive: Boolean = false,
        wrongWay: Boolean = false,
    ) {
        DynamicTheme(darkTheme = true) {
            KartGameScreen(
                state = KartUiState(cup = CUPS[0]),
                phase =
                    RacePhase.Racing(
                        order = order,
                        lapProgress = order.associateWith { 0.5f },
                        playerLap = 1,
                        totalLaps = 3,
                        telemetry =
                            KartHudTelemetry(
                                speedKmh = 152,
                                heldItem = primary,
                                secondaryItem = secondary,
                                isBoosting = isBoosting,
                                isStarActive = isStarActive,
                                wrongWay = wrongWay,
                                elapsedRaceMs = 31_400L,
                                trackId = 0,
                                localPlayerId = "you",
                            ),
                    ),
                actions = KartGameActions.Noop,
            )
        }
    }
}
