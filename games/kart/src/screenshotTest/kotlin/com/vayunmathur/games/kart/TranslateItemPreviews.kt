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
    fun Preview72Golden() = Hud(listOf("you", "ai-0"), KartItem.GOLDEN_MUSHROOM, KartItem.NONE)

    @PreviewTest
    @Preview(name = "73-item-triple-green", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview73TripleGreen() = Hud(listOf("you", "ai-0"), KartItem.TRIPLE_GREEN, KartItem.NONE)

    @PreviewTest
    @Preview(name = "74-item-red-shell", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview74RedShell() = Hud(listOf("you", "ai-0"), KartItem.RED_SHELL, KartItem.NONE)

    @PreviewTest
    @Preview(name = "75-item-triple-red", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview75TripleRed() = Hud(listOf("you", "ai-0"), KartItem.TRIPLE_RED, KartItem.NONE)

    @PreviewTest
    @Preview(name = "76-item-triple-banana", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview76TripleBanana() = Hud(listOf("you", "ai-0"), KartItem.TRIPLE_BANANA, KartItem.NONE)

    @PreviewTest
    @Preview(name = "77-item-sonic-horn", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview77SonicHorn() = Hud(listOf("you", "ai-0"), KartItem.SONIC_HORN, KartItem.NONE)

    @PreviewTest
    @Preview(name = "78-item-lightning", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview78Lightning() = Hud(listOf("you", "ai-0"), KartItem.LIGHTNING, KartItem.NONE)

    @PreviewTest
    @Preview(name = "79-item-phantom", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview79Phantom() = Hud(listOf("you", "ai-0"), KartItem.PHANTOM, KartItem.NONE)

    @PreviewTest
    @Preview(name = "80-item-boost-warn", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview80BoostWarn() =
        Hud(
            order = listOf("ai-0", "you", "ai-1", "ai-2"),
            primary = KartItem.GREEN_SHELL,
            secondary = KartItem.TRIPLE_GREEN,
            isBoosting = true,
            wrongWay = true,
        )

    @PreviewTest
    @Preview(name = "81-item-star", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview81Star() =
        Hud(
            order = listOf("ai-0", "ai-1", "you", "ai-2"),
            primary = KartItem.STAR,
            secondary = KartItem.TRIPLE_RED,
            isStarActive = true,
        )

    @PreviewTest
    @Preview(name = "82-item-blue", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview82Blue() =
        Hud(
            order = listOf("ai-0", "ai-1", "ai-2", "you"),
            primary = KartItem.BLUE_SHELL,
            secondary = KartItem.SONIC_HORN,
        )

    @PreviewTest
    @Preview(name = "83-item-banana", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview83Banana() = Hud(listOf("you", "ai-0"), KartItem.BANANA, KartItem.NONE)

    @PreviewTest
    @Preview(name = "84-item-bomb", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview84Bomb() = Hud(listOf("you", "ai-0"), KartItem.BOMB, KartItem.NONE)

    @PreviewTest
    @Preview(name = "85-item-triple-turbo", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview85TripleTurbo() = Hud(listOf("you", "ai-0"), KartItem.TRIPLE_MUSHROOM, KartItem.NONE)

    @PreviewTest
    @Preview(name = "86-item-coin-pack", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview86CoinPack() = Hud(listOf("you", "ai-0"), KartItem.COIN_PACK, KartItem.NONE)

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
