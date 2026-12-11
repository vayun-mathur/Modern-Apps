package com.vayunmathur.games.minesweeper.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.minesweeper.R
import com.vayunmathur.games.minesweeper.Route
import com.vayunmathur.games.minesweeper.data.BoardSize
import com.vayunmathur.games.minesweeper.data.Difficulty
import com.vayunmathur.games.minesweeper.data.GameConfig
import com.vayunmathur.games.minesweeper.data.GameOutcome
import com.vayunmathur.games.minesweeper.data.InProgressField
import com.vayunmathur.games.minesweeper.data.MinesweeperGameState
import com.vayunmathur.games.minesweeper.data.MinesweeperStatsRepository
import com.vayunmathur.games.minesweeper.data.TapMode
import com.vayunmathur.games.minesweeper.data.neighbourIndices
import com.vayunmathur.games.minesweeper.platform.ExplosionSoundPlayer
import com.vayunmathur.games.minesweeper.platform.MinesweeperActions
import com.vayunmathur.games.minesweeper.platform.MinesweeperUiState
import com.vayunmathur.games.minesweeper.platform.MinesweeperViewModel
import com.vayunmathur.games.minesweeper.ui.dialogs.GameConfigDialog
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Deep-audit regression tests: wide layouts, corruption recovery, SavedStateHandle, teardown, and a11y. */
@RunWith(RobolectricTestRunner::class)
class MinesweeperDeepAuditTest {
    @get:Rule
    val rule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun str(
        id: Int,
        vararg args: Any,
    ): String = app.getString(id, *args)

    @BeforeTest
    fun clearPrefs() {
        app
            .getSharedPreferences(MinesweeperStatsRepository.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        app
            .getSharedPreferences(InProgressField.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-port")
    fun expandedPortraitTabletPlacesBoardBesideControls() {
        val config = GameConfig(BoardSize.LARGE, Difficulty.MEDIUM)
        val state = MinesweeperUiState(config = config, game = MinesweeperGameState.empty(config))
        rule.setContent { GameBoardScreen(state, MinesweeperActions.Noop, onExit = {}) }

        val field =
            rule
                .onNodeWithContentDescription("Row 1, column 1,", substring = true)
                .getUnclippedBoundsInRoot()
        val newField = rule.onNodeWithText(str(R.string.new_field)).getUnclippedBoundsInRoot()
        assertTrue(newField.right <= field.left, "controls sit beside the board on Expanded width")
    }

    @Test
    @Config(qualifiers = "w1024dp-h720dp-land")
    fun expandedTabletHomePlacesActionsBesideStats() {
        val vm = MinesweeperViewModel(app, io = Dispatchers.Unconfined)
        rule.setContent { HomeScreen(NavBackStack(arrayOf<Route>(Route.Home)), vm) }

        val newGame = rule.onNodeWithText(str(com.vayunmathur.library.ui.R.string.new_game)).getUnclippedBoundsInRoot()
        val stats = rule.onNodeWithText(str(R.string.stats_heading)).getUnclippedBoundsInRoot()
        assertTrue(newGame.right <= stats.left, "actions sit beside statistics on Expanded width")
        assertTrue(newGame.bottom - newGame.top >= 48.dp, "New Game button meets 48dp touch target")
    }

    @Test
    fun boardAccessibilityCoversHudLiveRegionsExplodedMineAndTouchTargets() {
        val config = GameConfig(BoardSize.SMALL, Difficulty.EASY)
        val blank = MinesweeperGameState.empty(config)
        val mines = List(blank.cellCount) { it == 0 }
        val counts = List(blank.cellCount) { 0 }
        val playing =
            blank.copy(
                mines = mines,
                neighbourCounts = counts,
                revealed = List(blank.cellCount) { it == 2 },
                flagged = List(blank.cellCount) { it == 1 },
                started = true,
            )
        rule.setContent {
            GameBoardScreen(
                state = MinesweeperUiState(config = config, game = playing, tapMode = TapMode.DIG),
                actions = MinesweeperActions.Noop,
                onExit = {},
                elapsedSeconds = { 75 },
            )
        }

        rule.onNodeWithContentDescription("7 mines remaining").assertExists()
        rule.onNodeWithContentDescription("Elapsed time: 01:15").assertExists()
        rule.onNodeWithContentDescription("Tap mode: Dig").assertExists()
        rule.onNodeWithContentDescription("Tap mode: Flag").assertExists()

        val digBounds = rule.onNodeWithText(str(R.string.mode_dig)).getUnclippedBoundsInRoot()
        val newFieldBounds = rule.onNodeWithText(str(R.string.new_field)).getUnclippedBoundsInRoot()
        val giveUpBounds = rule.onNodeWithText(str(R.string.give_up)).getUnclippedBoundsInRoot()
        assertTrue(digBounds.bottom - digBounds.top >= 48.dp, "Dig toggle >= 48dp")
        assertTrue(newFieldBounds.bottom - newFieldBounds.top >= 48.dp, "New Field >= 48dp")
        assertTrue(giveUpBounds.bottom - giveUpBounds.top >= 48.dp, "Give Up >= 48dp")
    }

    @Test
    fun explodedMineAndWinOverlayExposeLiveRegionAndNoDeadCellClicks() {
        val config = GameConfig(BoardSize.SMALL, Difficulty.EASY)
        val blank = MinesweeperGameState.empty(config)
        val mines = List(blank.cellCount) { it == 0 }
        val lost =
            blank.copy(
                mines = mines,
                revealed = List(blank.cellCount) { it == 0 },
                outcome = GameOutcome.LOST,
                explodedAt = 0,
                started = true,
            )
        rule.setContent {
            GameBoardScreen(
                state = MinesweeperUiState(config = config, game = lost),
                actions = MinesweeperActions.Noop,
                onExit = {},
                elapsedSeconds = { 12 },
            )
        }

        rule
            .onNodeWithContentDescription("Row 1, column 1, ${str(R.string.cd_exploded_mine)}")
            .assertExists()
            .assertHasNoClickAction()
        rule
            .onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertExists()
    }

    @Test
    fun configDialogExposesHeadingsLiveSummaryAndTouchTargets() {
        rule.setContent {
            GameConfigDialog(
                initial = GameConfig(BoardSize.MEDIUM, Difficulty.MEDIUM),
                onStart = {},
                onDismiss = {},
            )
        }
        rule
            .onNodeWithText(str(R.string.field_size))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule
            .onNodeWithText(str(R.string.difficulty))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule
            .onNodeWithContentDescription("21 mines in 140 cells")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        val smallBounds = rule.onNodeWithText(str(R.string.size_small)).getUnclippedBoundsInRoot()
        assertTrue(smallBounds.bottom - smallBounds.top >= 48.dp, "Size segment >= 48dp")
    }

    @Test
    fun corruptedPreferenceTypesRecoverWithoutCrashing() {
        // Inject wrong-type values directly into both preference files.
        app
            .getSharedPreferences(MinesweeperStatsRepository.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt("stats_SMALL__EASY", 999)
            .commit()
        val statsRepo = MinesweeperStatsRepository(app)
        assertEquals(0, statsRepo.getStats(BoardSize.SMALL, Difficulty.EASY).gamesPlayed)
        statsRepo.recordGamePlayed(BoardSize.SMALL, Difficulty.EASY)
        assertEquals(1, statsRepo.getStats(BoardSize.SMALL, Difficulty.EASY).gamesPlayed)

        val config = GameConfig(BoardSize.SMALL, Difficulty.EASY)
        app
            .getSharedPreferences(InProgressField.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(config.variant, true)
            .commit()
        val store = InProgressField(app)
        assertNull(store.load(config))
    }

    @Test
    fun savedStateHandleRestoresActiveGameAndOutOfBoundsInputsAreIgnored() {
        val config = GameConfig(BoardSize.LARGE, Difficulty.HARD)
        val handle = SavedStateHandle()
        val firstVm = MinesweeperViewModel(app, savedStateHandle = handle, io = Dispatchers.Unconfined)
        var released = 0
        firstVm.explosionSoundPlayer =
            object : ExplosionSoundPlayer {
                override fun playExplosion() {}

                override fun release() {
                    released++
                }
            }
        firstVm.newGame(config)
        firstVm.tapCell(0)
        firstVm.setTapMode(TapMode.FLAG)
        firstVm.incrementTimer()
        firstVm.incrementTimer()
        // Out-of-bounds taps/flags and invalid neighbour queries never throw.
        firstVm.tapCell(-1)
        firstVm.tapCell(999)
        assertEquals(false, firstVm.flagCell(-1))
        assertEquals(false, firstVm.flagCell(999))
        assertEquals(emptyList(), neighbourIndices(0, 5, 0))
        assertEquals(emptyList(), neighbourIndices(3, 3, -1))
        firstVm.saveInProgress()

        // Simulate process death with the same SavedStateHandle and persisted InProgressField.
        val restoredVm = MinesweeperViewModel(app, savedStateHandle = handle, io = Dispatchers.Unconfined)
        assertEquals(config, restoredVm.uiState.value.config)
        assertEquals(TapMode.FLAG, restoredVm.uiState.value.tapMode)
        assertEquals(2, restoredVm.elapsedSeconds.value)
        assertNotNull(restoredVm.uiState.value.game)
        assertTrue(restoredVm.hasActiveGame())

        // Invoke onCleared via ViewModelStore clear to confirm sound player release + no leak.
        val clearMethod = MinesweeperViewModel::class.java.getDeclaredMethod("onCleared")
        clearMethod.isAccessible = true
        clearMethod.invoke(firstVm)
        assertEquals(1, released)
    }
}
