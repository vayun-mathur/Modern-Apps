package com.vayunmathur.games.sudoku.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.sudoku.R
import com.vayunmathur.games.sudoku.Route
import com.vayunmathur.games.sudoku.data.BoardSize
import com.vayunmathur.games.sudoku.data.Difficulty
import com.vayunmathur.games.sudoku.data.GameConfig
import com.vayunmathur.games.sudoku.data.SavedSudokuGame
import com.vayunmathur.games.sudoku.data.SudokuGameState
import com.vayunmathur.games.sudoku.data.SudokuProgressCodec
import com.vayunmathur.games.sudoku.data.sudokuSymbol
import com.vayunmathur.games.sudoku.domain.AnswerMode
import com.vayunmathur.games.sudoku.domain.DigitAttempt
import com.vayunmathur.games.sudoku.domain.SudokuGenerator
import com.vayunmathur.games.sudoku.platform.SudokuActions
import com.vayunmathur.games.sudoku.platform.SudokuUiState
import com.vayunmathur.games.sudoku.platform.SudokuViewModel
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.vayunmathur.library.ui.R as UiR

/**
 * Deep-audit regression tests covering expanded tablet/foldable layouts, TalkBack accessibility
 * semantics, 48dp touch targets, out-of-range guards, codec validation, and ViewModel teardown.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class SudokuDeepAuditTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val ctx: Context get() = app

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        app
            .getSharedPreferences("sudoku_stats", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun cellDesc(
        game: SudokuGameState,
        index: Int,
    ): String {
        val side = game.size.side
        val value = game.valueAt(index)
        val spoken = if (value == 0) ctx.getString(R.string.cd_empty) else sudokuSymbol(value)
        return ctx.getString(R.string.cd_cell, index / side + 1, index % side + 1, spoken)
    }

    @Test
    fun expandedTabletBoardPlacesControlsBesideGridAndCapsBoardSize() {
        val game = SudokuGameState.from(SudokuGenerator.generate(BoardSize.NINE, Difficulty.MEDIUM, Random(7)))
        rule.setContent {
            GameBoardScreen(
                state = SudokuUiState(game = game, canUndo = true),
                actions = SudokuActions.Noop,
                onExit = {},
            )
        }
        val root = rule.onRoot().getUnclippedBoundsInRoot()
        val padKey =
            rule
                .onNodeWithContentDescription(ctx.getString(R.string.cd_digit_key, "1"))
                .getUnclippedBoundsInRoot()
        val firstCell = rule.onNodeWithContentDescription(cellDesc(game, 0)).getUnclippedBoundsInRoot()
        val lastCell =
            rule
                .onNodeWithContentDescription(cellDesc(game, game.size.cellCount - 1))
                .getUnclippedBoundsInRoot()

        assertTrue(padKey.right <= firstCell.left, "number pad sits beside the board on Expanded tablet")
        assertTrue(lastCell.bottom <= root.bottom, "board fits vertically without clipping")
        val boardWidth = lastCell.right - firstCell.left
        assertTrue(boardWidth <= 602.dp, "side-by-side board is capped at 600dp (was $boardWidth)")
    }

    @Test
    fun expandedTabletHomeUsesTwoColumnsAndHeadingSemantics() {
        val vm = SudokuViewModel(app, compute = Dispatchers.Unconfined, io = Dispatchers.Unconfined)
        val stack = NavBackStack(arrayOf<Route>(Route.Home))
        rule.setContent { HomeScreen(stack, vm) }

        val boardSizeNode = rule.onNodeWithText(ctx.getString(R.string.board_size))
        val difficultyNode = rule.onNodeWithText(ctx.getString(R.string.difficulty))
        val statsNode = rule.onNodeWithText(ctx.getString(R.string.statistics))

        assertTrue(SemanticsProperties.Heading in boardSizeNode.fetchSemanticsNode().config)
        assertTrue(SemanticsProperties.Heading in difficultyNode.fetchSemanticsNode().config)
        assertTrue(SemanticsProperties.Heading in statsNode.fetchSemanticsNode().config)

        val setupBounds = boardSizeNode.getUnclippedBoundsInRoot()
        val statsBounds = statsNode.getUnclippedBoundsInRoot()
        assertTrue(
            statsBounds.left > setupBounds.right,
            "statistics column sits to the right of setup controls on Expanded width",
        )
    }

    @Test
    fun actionButtonsEnforceTouchTargetsClearIconNoiseAndExposeNotesToggle() {
        val game =
            SudokuGameState
                .from(SudokuGenerator.generate(BoardSize.SIX, Difficulty.EASY, Random(9)), answerMode = true)
                .copy(notesMode = true, hintsUsed = 1, livesRemaining = 2)
        rule.setContent {
            GameBoardScreen(
                state = SudokuUiState(game = game, canUndo = true),
                actions = SudokuActions.Noop,
                onExit = {},
            )
        }

        val notesNode = rule.onNodeWithText(ctx.getString(R.string.notes))
        assertEquals(
            ToggleableState.On,
            notesNode.fetchSemanticsNode().config[SemanticsProperties.ToggleableState],
        )

        val actionLabels =
            listOf(
                ctx.getString(R.string.notes),
                ctx.getString(R.string.erase),
                ctx.getString(UiR.string.undo),
                ctx.getString(R.string.hint),
                ctx.getString(R.string.give_up),
            )
        for (label in actionLabels) {
            val bounds = rule.onNodeWithText(label).getUnclippedBoundsInRoot()
            assertTrue(bounds.bottom - bounds.top >= 48.dp, "$label must be at least 48dp tall")
        }

        // IconLightbulb's default "Warmth" description must not leak onto the Hint button.
        val hintDesc =
            rule
                .onNodeWithText(ctx.getString(R.string.hint))
                .fetchSemanticsNode()
                .config
                .getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
        assertFalse(hintDesc.any { it.contains("Warmth", ignoreCase = true) }, "icon noise leaked: $hintDesc")
    }

    @Test
    fun liveRegionsAnnounceLivesHintsAndSelectedMistakes() {
        val base = SudokuGameState.from(SudokuGenerator.generate(BoardSize.SIX, Difficulty.EASY, Random(11)))
        val blank = base.blankIndices().first()
        val wrong = (1..base.size.side).first { it != base.solution[blank] }
        val entries = base.entries.toMutableList().also { it[blank] = wrong }
        val game = base.copy(entries = entries, selected = blank, answerMode = true, hintsUsed = 1, livesRemaining = 2)
        rule.setContent {
            GameBoardScreen(
                state = SudokuUiState(game = game),
                actions = SudokuActions.Noop,
                onExit = {},
                highlightMistakes = true,
            )
        }

        val wrongCellConfig = rule.onNodeWithContentDescription(cellDesc(game, blank)).fetchSemanticsNode().config
        assertEquals(LiveRegionMode.Polite, wrongCellConfig[SemanticsProperties.LiveRegion])

        val heartsDesc = ctx.resources.getQuantityString(UiR.plurals.game_hearts_left, 2, 2)
        val heartsConfig = rule.onNodeWithContentDescription(heartsDesc).fetchSemanticsNode().config
        assertEquals(LiveRegionMode.Polite, heartsConfig[SemanticsProperties.LiveRegion])

        val keyConfig =
            rule
                .onNodeWithContentDescription(ctx.getString(R.string.cd_digit_key, "1"))
                .fetchSemanticsNode()
                .config
        assertEquals(Role.Button, keyConfig[SemanticsProperties.Role])
        assertTrue(
            keyConfig.getOrElse(SemanticsProperties.StateDescription) { "" }.contains("remaining"),
            "digit key announces remaining count in stateDescription",
        )
    }

    @Test
    fun outOfRangeDigitsSelectionsAndNegativeCodecCountsAreGuarded() {
        val vm = SudokuViewModel(app, compute = Dispatchers.Unconfined, io = Dispatchers.Unconfined)
        val config = GameConfig(BoardSize.SIX, Difficulty.EASY)
        vm.newGame(config)
        val game = assertNotNull(vm.uiState.value.game)
        val blank = game.blankIndices().first()

        // Out-of-bounds cell selection is ignored safely.
        vm.selectCell(999)
        assertEquals(
            -1,
            vm.uiState.value.game
                ?.selected,
        )
        vm.selectCell(-5)
        assertEquals(
            -1,
            vm.uiState.value.game
                ?.selected,
        )

        // Out-of-range digits are ignored by AnswerMode.decide.
        val selected = game.copy(selected = blank)
        assertEquals(DigitAttempt.Ignore, AnswerMode.decide(selected, 0))
        assertEquals(DigitAttempt.Ignore, AnswerMode.decide(selected, game.size.side + 1))

        // Negative moveCount or hintsUsed in persisted JSON is rejected cleanly.
        val badMoves = SavedSudokuGame(game.copy(moveCount = -1), emptyList(), elapsedSeconds = 5)
        assertNull(SudokuProgressCodec.decode(SudokuProgressCodec.encode(badMoves), config))
        val badHints = SavedSudokuGame(game.copy(hintsUsed = -2), emptyList(), elapsedSeconds = 5)
        assertNull(SudokuProgressCodec.decode(SudokuProgressCodec.encode(badHints), config))

        // Async achievements loaded and ViewModel teardown runs cleanly.
        assertNotNull(vm.achievementsManager.value)
        val onCleared = SudokuViewModel::class.java.getDeclaredMethod("onCleared")
        onCleared.isAccessible = true
        onCleared.invoke(vm)
    }
}
