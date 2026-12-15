package com.vayunmathur.games.solitaire

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.solitaire.data.Card
import com.vayunmathur.games.solitaire.data.CardColorScheme
import com.vayunmathur.games.solitaire.data.DrawMode
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.data.GameStats
import com.vayunmathur.games.solitaire.data.KlondikeDifficulty
import com.vayunmathur.games.solitaire.data.KlondikeState
import com.vayunmathur.games.solitaire.data.PyramidState
import com.vayunmathur.games.solitaire.data.Rank
import com.vayunmathur.games.solitaire.data.SolitaireUiState
import com.vayunmathur.games.solitaire.data.Suit
import com.vayunmathur.games.solitaire.data.TableauPile
import com.vayunmathur.games.solitaire.platform.SolitaireActions
import com.vayunmathur.games.solitaire.ui.GameBoardScreen
import com.vayunmathur.games.solitaire.ui.HomeScreenContent
import com.vayunmathur.games.solitaire.ui.ModePickerDialog
import com.vayunmathur.games.solitaire.ui.SettingsScreen
import com.vayunmathur.games.solitaire.ui.dialogs.GameConfigDialog
import com.vayunmathur.library.ui.DynamicTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Translation-context screenshot previews (`group = "translate"`) covering every
 * non-store screen, dialog, setting, and board state in `:games:solitaire`.
 */
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-home", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90Home() {
        DynamicTheme(darkTheme = true) {
            HomeBackdrop()
        }
    }

    @PreviewTest
    @Preview(name = "91-mode-picker", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91ModePicker() {
        DynamicTheme(darkTheme = true) {
            HomeBackdrop()
            ModePickerDialog(
                wideLayout = false,
                onPickMode = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-config-klondike", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ConfigKlondike() {
        DynamicTheme(darkTheme = true) {
            HomeBackdrop()
            GameConfigDialog(
                mode = GameMode.KLONDIKE,
                onStart = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-config-spider", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93ConfigSpider() {
        DynamicTheme(darkTheme = true) {
            HomeBackdrop()
            GameConfigDialog(
                mode = GameMode.SPIDER,
                onStart = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-config-pyramid", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94ConfigPyramid() {
        DynamicTheme(darkTheme = true) {
            HomeBackdrop()
            GameConfigDialog(
                mode = GameMode.PYRAMID,
                onStart = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-pyramid", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95Pyramid() {
        val pyramid = PyramidState(
            pyramid = listOf(
                listOf(card("8H")),
                listOf(card("5S"), card("9D")),
                listOf(card("3C"), card("JH"), card("4S")),
                listOf(card("QD"), card("2H"), card("7C"), card("6D")),
                listOf(card("10S"), card("AC"), card("8D"), card("3H"), card("9C")),
                listOf(card("4D"), card("6S"), card("JS"), card("5H"), card("2C"), card("7S")),
                listOf(card("KH"), card("AS"), card("10H"), card("4C"), card("9S"), card("QH"), null),
            ),
            stock = emptyList(),
            waste = cards("2D 7H"),
            relaxed = true,
            moveCount = 14,
            elapsedSeconds = 95,
        )
        DynamicTheme(darkTheme = true) {
            GameBoardScreen(
                state = SolitaireUiState(
                    gameMode = GameMode.PYRAMID,
                    pyramid = pyramid,
                    history = listOf(pyramid),
                ),
                mode = GameMode.PYRAMID,
                actions = SolitaireActions.Noop,
                onExit = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-auto-complete", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96AutoComplete() {
        val klondike = autoCompletableKlondike()
        DynamicTheme(darkTheme = true) {
            GameBoardScreen(
                state = SolitaireUiState(
                    gameMode = GameMode.KLONDIKE,
                    klondike = klondike,
                    history = listOf(klondike),
                ),
                mode = GameMode.KLONDIKE,
                actions = SolitaireActions.Noop,
                onExit = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-auto-complete-skip", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97AutoCompleteSkip() {
        val klondike = autoCompletableKlondike()
        val runningActions =
            object : SolitaireActions {
                override val autoCompleteRunning: StateFlow<Boolean> = MutableStateFlow(true)
            }
        DynamicTheme(darkTheme = true) {
            GameBoardScreen(
                state = SolitaireUiState(
                    gameMode = GameMode.KLONDIKE,
                    klondike = klondike,
                    history = listOf(klondike),
                ),
                mode = GameMode.KLONDIKE,
                actions = runningActions,
                onExit = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-give-up-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98GiveUpDialog() {
        val klondike = autoCompletableKlondike()
        DynamicTheme(darkTheme = true) {
            GameBoardScreen(
                state = SolitaireUiState(
                    gameMode = GameMode.KLONDIKE,
                    klondike = klondike,
                    history = listOf(klondike),
                ),
                mode = GameMode.KLONDIKE,
                actions = SolitaireActions.Noop,
                onExit = {},
                initialConfirmGiveUp = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99a-settings-two", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aSettingsTwo() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                cardColorScheme = CardColorScheme.TWO_COLOUR,
                onCardColorSchemeChange = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99b-settings-four", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bSettingsFour() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                cardColorScheme = CardColorScheme.FOUR_COLOUR,
                onCardColorSchemeChange = {},
                onBack = {},
            )
        }
    }

    @Composable
    private fun HomeBackdrop() {
        HomeScreenContent(
            continueMode = GameMode.KLONDIKE,
            statsForMode = { mode -> SAMPLE_STATS[mode] ?: GameStats() },
            onOpenGameCenter = {},
            onOpenSettings = {},
            onContinue = {},
            onNewGame = {},
        )
    }

    private fun autoCompletableKlondike(): KlondikeState =
        KlondikeState(
            stock = emptyList(),
            waste = listOf(Card(Suit.entries[3], Rank.KING)),
            tableauPiles = listOf(
                TableauPile(faceUp = listOf(Card(Suit.entries[0], Rank.KING))),
                TableauPile(faceUp = listOf(Card(Suit.entries[1], Rank.KING))),
                TableauPile(faceUp = listOf(Card(Suit.entries[2], Rank.KING))),
                TableauPile(),
                TableauPile(),
                TableauPile(),
                TableauPile(),
            ),
            foundations = Suit.entries.map { suit ->
                Rank.entries.dropLast(1).map { rank -> Card(suit, rank) }
            },
            drawMode = DrawMode.DRAW_ONE,
            difficulty = KlondikeDifficulty.REGULAR,
            redealsRemaining = 2,
            moveCount = 96,
            elapsedSeconds = 212,
        )

    private fun cards(spec: String): List<Card> =
        spec.split(' ').map { token ->
            val suit = when (token.last()) {
                'H' -> Suit.HEARTS
                'D' -> Suit.DIAMONDS
                'S' -> Suit.SPADES
                else -> Suit.CLUBS
            }
            Card(suit, Rank.entries.first { it.display == token.dropLast(1) })
        }

    private fun card(spec: String): Card = cards(spec).single()

    private companion object {
        val SAMPLE_STATS: Map<GameMode, GameStats> = mapOf(
            GameMode.KLONDIKE to GameStats(gamesPlayed = 18, gamesWon = 12, bestTimeSeconds = 184),
            GameMode.SPIDER to GameStats(gamesPlayed = 9, gamesWon = 5, bestTimeSeconds = 412),
            GameMode.FREECELL to GameStats(gamesPlayed = 14, gamesWon = 11, bestTimeSeconds = 165),
            GameMode.PYRAMID to GameStats(gamesPlayed = 7, gamesWon = 4, bestTimeSeconds = 139),
        )
    }
}
