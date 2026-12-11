package com.vayunmathur.games.solitaire

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.solitaire.data.Card
import com.vayunmathur.games.solitaire.data.CardColorScheme
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.data.InProgressGame
import com.vayunmathur.games.solitaire.data.KlondikeState
import com.vayunmathur.games.solitaire.data.PyramidState
import com.vayunmathur.games.solitaire.data.Rank
import com.vayunmathur.games.solitaire.data.SolitairePrefs
import com.vayunmathur.games.solitaire.data.SolitaireStatsRepository
import com.vayunmathur.games.solitaire.data.SolitaireUiState
import com.vayunmathur.games.solitaire.data.SpiderState
import com.vayunmathur.games.solitaire.data.Suit
import com.vayunmathur.games.solitaire.data.TableauPile
import com.vayunmathur.games.solitaire.domain.SolitaireDeals
import com.vayunmathur.games.solitaire.domain.SolvableDealTables
import com.vayunmathur.games.solitaire.platform.SolitaireActions
import com.vayunmathur.games.solitaire.platform.SolitaireViewModel
import com.vayunmathur.games.solitaire.platform.applyDrop
import com.vayunmathur.games.solitaire.platform.freeCellMoveFreeCellToFoundation
import com.vayunmathur.games.solitaire.platform.freeCellMoveFromFreeCell
import com.vayunmathur.games.solitaire.platform.freeCellMoveTableauToFoundation
import com.vayunmathur.games.solitaire.platform.freeCellMoveToFreeCell
import com.vayunmathur.games.solitaire.platform.klondikeMoveTableauToFoundation
import com.vayunmathur.games.solitaire.platform.klondikeMoveWasteToFoundation
import com.vayunmathur.games.solitaire.platform.klondikeMoveWasteToTableau
import com.vayunmathur.games.solitaire.ui.FoundationSlot
import com.vayunmathur.games.solitaire.ui.FreeCellSlot
import com.vayunmathur.games.solitaire.ui.FreeCellTableauColumn
import com.vayunmathur.games.solitaire.ui.HomeScreen
import com.vayunmathur.games.solitaire.ui.KlondikeBoard
import com.vayunmathur.games.solitaire.ui.PyramidBoard
import com.vayunmathur.games.solitaire.ui.RecordingActions
import com.vayunmathur.games.solitaire.ui.SpiderBoard
import com.vayunmathur.games.solitaire.ui.TableauColumn
import com.vayunmathur.games.solitaire.ui.WinOverlay
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Deep-audit regression tests: corruption recovery, bounds guards, async VM lifecycle, and a11y. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SolitaireDeepAuditTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun solitairePrefsRecoversFromWrongTypesAndCorruptValues() {
        val settings = app.getSharedPreferences(SolitairePrefs.SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
        val progress = app.getSharedPreferences(SolitairePrefs.PROGRESS_PREFS_NAME, Context.MODE_PRIVATE)
        settings
            .edit()
            .clear()
            .putInt(SolitairePrefs.CARD_COLORS_KEY, 42)
            .commit()
        progress
            .edit()
            .clear()
            .putInt(GameMode.KLONDIKE.name, 99)
            .putBoolean(SolitairePrefs.LAST_ACTIVE_MODE_KEY, true)
            .commit()

        val prefs = SolitairePrefs(app)
        assertEquals(CardColorScheme.TWO_COLOUR, prefs.getCardColorScheme())
        assertNull(prefs.getInProgressJson(GameMode.KLONDIKE))
        assertNull(prefs.getLastActiveMode())

        // Corrupt JSON under a valid String key is discarded and cleared by InProgressGame.
        progress
            .edit()
            .putString(GameMode.FREECELL.name, "{corrupt")
            .putString(SolitairePrefs.LAST_ACTIVE_MODE_KEY, GameMode.FREECELL.name)
            .commit()
        val store = InProgressGame(prefs)
        assertNull(store.load(GameMode.FREECELL))
        assertNull(store.lastActiveMode())
    }

    @Test
    fun statsRepositoryRecoversFromCorruptPrefTypes() {
        val statsPrefs = app.getSharedPreferences("solitaire_stats", Context.MODE_PRIVATE)
        statsPrefs
            .edit()
            .clear()
            .putInt("stats_KLONDIKE__DRAW_ONE_REGULAR", 777)
            .commit()
        val repo = SolitaireStatsRepository(app)
        assertEquals(0, repo.getStats(GameMode.KLONDIKE, "DRAW_ONE_REGULAR").gamesWon)
        assertEquals(0, repo.getModeStats(GameMode.KLONDIKE).gamesPlayed)
        assertEquals(0, repo.getTotalGamesWon())
        assertEquals(0, repo.getBestWinStreak())
    }

    @Test
    fun solvableDealTablesDecodeRejectsTruncatedInput() {
        assertFailsWith<IllegalArgumentException> {
            SolvableDealTables.decode(byteArrayOf('S'.code.toByte(), 'O'.code.toByte()))
        }
        assertFailsWith<IllegalArgumentException> {
            SolvableDealTables.decode(
                byteArrayOf('S'.code.toByte(), 'O'.code.toByte(), 'L'.code.toByte(), '1'.code.toByte(), 1),
            )
        }
    }

    @Test
    fun malformedDropIdsAndOutOfBoundsIndicesDoNotCrash() {
        val vm = SolitaireViewModel(app, UnconfinedTestDispatcher())
        vm.selectMode(GameMode.KLONDIKE)
        vm.klondikeMoveWasteToTableau(-1)
        vm.klondikeMoveWasteToTableau(99)
        vm.klondikeMoveWasteToFoundation(-1)
        vm.klondikeMoveWasteToFoundation(99)
        vm.klondikeMoveTableauToFoundation(99, 0)
        vm.applyDrop("tableau_bad_0", "foundation_bad")
        vm.applyDrop("waste", "tableau_notanint")

        vm.selectMode(GameMode.FREECELL)
        vm.freeCellMoveToFreeCell(99, 0)
        vm.freeCellMoveToFreeCell(0, 99)
        vm.freeCellMoveFromFreeCell(99, 0)
        vm.freeCellMoveFreeCellToFoundation(99, 0)
        vm.freeCellMoveTableauToFoundation(99, 0)
        vm.applyDrop("freecell_bad", "tableau_bad")
        vm.applyDrop("tableau_bad", "freecell_bad")

        vm.selectMode(GameMode.SPIDER)
        vm.applyDrop("tableau_bad_0", "tableau_xyz")

        vm.selectMode(GameMode.PYRAMID)
        vm.pyramidTapCard("pyr_bad")
        vm.pyramidTapCard("pyr_99_99")
    }

    @Test
    fun viewModelHydratesAsyncRestoresContinueAfterProcessDeathAndClosesOnClear() {
        val prefs = SolitairePrefs(app)
        val store = InProgressGame(prefs)
        GameMode.entries.forEach { store.clear(it) }
        val dealt = SolitaireDeals.freeCell(777L)
        store.save(SolitaireUiState(gameMode = GameMode.FREECELL, freeCell = dealt))

        val vm = SolitaireViewModel(app, UnconfinedTestDispatcher())
        assertEquals(GameMode.FREECELL, vm.resumableMode.value)
        assertNotNull(vm.achievementsManager.value)

        val backStack = NavBackStack<Route>(arrayOf(Route.Home))
        composeRule.setContent { HomeScreen(backStack, vm) }
        composeRule.onNodeWithText("Continue").assertIsDisplayed()
        composeRule.onNodeWithText("Klondike").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        // Clearing ViewModel closes AchievementsManager without throwing.
        val clearMethod = SolitaireViewModel::class.java.getDeclaredMethod("onCleared")
        clearMethod.isAccessible = true
        clearMethod.invoke(vm)
    }

    @Test
    fun klondikeSpiderAndPyramidExposeStockAndCardAccessibility() {
        val actions = RecordingActions()
        composeRule.setContent {
            KlondikeBoard(
                state =
                    KlondikeState(
                        stock = listOf(Card(Suit.HEARTS, Rank.ACE)),
                        waste = emptyList(),
                        tableauPiles = List(7) { TableauPile() },
                    ),
                actions = actions,
            )
        }
        composeRule.onNodeWithContentDescription("Stock, 1 card left").performClick()
        assertTrue(actions.calls.contains("drawFromStock"))
        composeRule.onNodeWithContentDescription("Empty waste pile").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Empty Hearts foundation").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Empty column 1").assertIsDisplayed()
    }

    @Test
    fun spiderStockMergedControlAndLiveRegionCompletedCount() {
        val actions = RecordingActions()
        val piles = List(10) { TableauPile(faceUp = listOf(Card(Suit.SPADES, Rank.KING))) }
        val stockGroups =
            listOf(
                listOf(Card(Suit.SPADES, Rank.TWO)),
                listOf(Card(Suit.SPADES, Rank.THREE)),
            )
        composeRule.setContent {
            SpiderBoard(
                state =
                    SpiderState(
                        tableauPiles = piles,
                        stockGroups = stockGroups,
                        completedSuits = 2,
                    ),
                actions = actions,
            )
        }
        composeRule
            .onNodeWithText("Completed: 2/8")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        composeRule.onNodeWithContentDescription("Deal from stock, 2 deals left").performClick()
        assertTrue(actions.calls.contains("dealSpiderStock"))
    }

    @Test
    fun pyramidCardsExposeRankSuitSelectedStateAndStockLabel() {
        val actions = RecordingActions()
        composeRule.setContent {
            PyramidBoard(
                state =
                    PyramidState(
                        pyramid = listOf(listOf(Card(Suit.HEARTS, Rank.QUEEN))),
                        stock = listOf(Card(Suit.CLUBS, Rank.FIVE)),
                        waste = emptyList(),
                        selectedId = "pyr_0_0",
                    ),
                actions = actions,
            )
        }
        composeRule
            .onNodeWithContentDescription("Queen of Hearts, face up")
            .assertIsSelected()
            .performClick()
        assertTrue(actions.calls.contains("pyramidTapCard:pyr_0_0"))
        composeRule.onNodeWithContentDescription("Stock, 1 card left").performClick()
        assertTrue(actions.calls.contains("pyramidDealStock"))
        composeRule.onNodeWithContentDescription("Empty waste pile").assertIsDisplayed()
    }

    @Test
    fun emptyFoundationFreeCellAndTableauAcceptTalkBackMoveWhenCardSelected() {
        val movedTo = mutableListOf<String>()
        val actions =
            object : SolitaireActions {
                override val selectedSourceId: StateFlow<String?> = MutableStateFlow("waste")

                override fun moveSelectedCardTo(targetId: String): Boolean {
                    movedTo += targetId
                    return true
                }
            }
        composeRule.setContent {
            Row {
                FoundationSlot(cards = emptyList(), index = 0, actions = actions)
                FreeCellSlot(card = null, index = 0, actions = actions)
                TableauColumn(pile = TableauPile(), columnIndex = 0, actions = actions)
                FreeCellTableauColumn(pile = emptyList(), columnIndex = 1, actions = actions)
            }
        }
        composeRule
            .onNodeWithContentDescription("Empty Hearts foundation")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule
            .onNodeWithContentDescription("Empty free cell 1")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule
            .onNodeWithContentDescription("Empty column 1")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule
            .onNodeWithContentDescription("Empty column 2")
            .performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("foundation_0", "freecell_0", "tableau_0", "tableau_1"), movedTo)
    }

    @Test
    fun winOverlayMarksStatsAsPoliteLiveRegion() {
        composeRule.setContent {
            WinOverlay(elapsedSeconds = 65, moveCount = 12, onNewGame = {}, onBack = {})
        }
        composeRule
            .onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertIsDisplayed()
    }
}
