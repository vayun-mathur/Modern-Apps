package com.vayunmathur.games.nonogram

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.nonogram.data.GameMode
import com.vayunmathur.games.nonogram.data.MarkMode
import com.vayunmathur.games.nonogram.data.NonogramGameState
import com.vayunmathur.games.nonogram.data.NonogramPuzzle
import com.vayunmathur.games.nonogram.data.STARTING_HEARTS
import com.vayunmathur.games.nonogram.data.nonogramCorruptionHandler
import com.vayunmathur.games.nonogram.platform.NonogramGameActions
import com.vayunmathur.games.nonogram.platform.NonogramUiState
import com.vayunmathur.games.nonogram.platform.NonogramViewModel
import com.vayunmathur.games.nonogram.ui.NonogramGameScreen
import com.vayunmathur.games.nonogram.ui.NonogramScreensTest
import com.vayunmathur.games.nonogram.ui.components.BoardZoom
import com.vayunmathur.games.nonogram.ui.components.BoardZoomSaver
import com.vayunmathur.games.nonogram.ui.components.GridViewport
import com.vayunmathur.games.nonogram.ui.components.NonogramBoard
import com.vayunmathur.games.nonogram.ui.components.PinchFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.vayunmathur.library.ui.R as UiR

@RunWith(RobolectricTestRunner::class)
class NonogramDeepAuditTest {
    @get:Rule
    val rule = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    private fun str(
        id: Int,
        vararg args: Any,
    ) = if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args)

    private fun crossPuzzle(): NonogramPuzzle =
        NonogramPuzzle.from(3, listOf(false, true, false, true, true, true, false, true, false))

    private fun crossGame(
        filled: Set<Int> = emptySet(),
        hearts: Int = STARTING_HEARTS,
    ) = NonogramGameState(
        puzzle = crossPuzzle(),
        filled = filled,
        crossed = emptySet(),
        revealedBlanks = emptySet(),
        hearts = hearts,
        mode = GameMode.CASUAL,
        level = 2,
    )

    @Test
    fun corruptionHandlerRecoversFromCorruptedPreferencesFile() =
        runBlocking {
            val tempDir = File(ctx.cacheDir, "nonogram_corrupt_test").apply { mkdirs() }
            val corruptFile = File(tempDir, "corrupt_settings.preferences_pb")
            corruptFile.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x01, 0x7F))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val store =
                    PreferenceDataStoreFactory.create(
                        corruptionHandler = nonogramCorruptionHandler(),
                        scope = scope,
                        produceFile = { corruptFile },
                    )
                val prefs = store.data.first()
                assertEquals(null, prefs[intPreferencesKey("current_level")])
            } finally {
                scope.cancel()
                corruptFile.delete()
                tempDir.delete()
            }
        }

    @Test
    fun boardGeometryGuardsNonFiniteAndZeroInputs() {
        val nanFrame = PinchFrame(Float.NaN, 0.5f, 0f, 0f, Float.POSITIVE_INFINITY)
        val zoomed = BoardZoom(2f, -0.25f, -0.25f)
        assertEquals(zoomed, zoomed.transformed(nanFrame, 4f))
        assertEquals(
            BoardZoom.Identity,
            BoardZoom(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).clamped(4f),
        )
        assertEquals(0, GridViewport(sidePx = 0f, n = 5, rtl = false).cellAt(10f, 10f))
        assertEquals(0, GridViewport(sidePx = 100f, n = 0, rtl = false).cellAt(10f, 10f))
        assertEquals(0, GridViewport(sidePx = 100f, n = 5, rtl = false).cellAt(Float.NaN, Float.NaN))
        assertEquals(BoardZoom.Identity, BoardZoomSaver.restore(emptyList<Float>()))
        assertEquals(BoardZoom.Identity, BoardZoomSaver.restore(listOf(Float.NaN, 0f, 0f)))
    }

    @Test
    fun savedStateHandlePreservesGenerationAttemptAcrossViewModelLifecycle() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val handle = SavedStateHandle()
        val store = ViewModelStore()
        val vm = NonogramViewModel(app, handle)
        store.put("vm", vm)
        vm.retryGeneration()
        assertEquals(1, handle.get<Int>(NonogramViewModel.KEY_GENERATION_ATTEMPT))
        vm.retryGeneration()
        assertEquals(2, handle.get<Int>(NonogramViewModel.KEY_GENERATION_ATTEMPT))
        store.clear()
    }

    @Test
    fun confirmRestartDialogSurvivesStateRestoration() {
        val restoration = StateRestorationTester(rule)
        val state = NonogramUiState(game = crossGame(filled = setOf(1)), level = 2)
        restoration.setContent {
            NonogramGameScreen(state, NonogramGameActions.Noop, {}, {})
        }
        rule.onNodeWithText(str(UiR.string.restart)).performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText(str(R.string.confirm_restart_title)).assertExists()

        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithText(str(R.string.confirm_restart_title)).assertExists()
    }

    @Test
    fun winLoseAndHeartsExposeLiveRegionsAndHeadings() {
        val answer =
            crossPuzzle()
                .solution.indices
                .filter { crossPuzzle().solution[it] }
                .toSet()
        rule.setContent {
            NonogramGameScreen(
                NonogramUiState(game = crossGame(filled = answer), level = 2),
                NonogramGameActions.Noop,
                {},
                {},
            )
        }
        rule
            .onNodeWithText(str(R.string.solved))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val heartsLabel =
            ctx.resources.getQuantityString(
                UiR.plurals.game_hearts_left,
                STARTING_HEARTS,
                STARTING_HEARTS,
            )
        rule
            .onNodeWithContentDescription(heartsLabel)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun outOfHeartsExposesLiveRegionHeadingAndTouchTarget() {
        rule.setContent {
            NonogramGameScreen(
                NonogramUiState(game = crossGame(hearts = 0), level = 2),
                NonogramGameActions.Noop,
                {},
                {},
            )
        }
        rule
            .onNodeWithText(str(R.string.out_of_hearts))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val tryAgainBounds = rule.onNodeWithText(str(R.string.try_again)).fetchSemanticsNode().boundsInRoot
        val minPx = with(rule.density) { 48.dp.toPx() }
        assertTrue(tryAgainBounds.height >= minPx - 1f, "Try again height ${tryAgainBounds.height} < $minPx")
    }

    @Test
    fun cluesExposeRowColumnDescriptionsCompletedStateAndZoomResetAction() {
        val puzzle = NonogramPuzzle.from(3, listOf(true, true, false, false, false, false, true, true, false))
        val game =
            NonogramGameState(
                puzzle = puzzle,
                filled = setOf(0, 1),
                crossed = emptySet(),
                revealedBlanks = emptySet(),
                hearts = STARTING_HEARTS,
                mode = GameMode.CASUAL,
                level = 1,
            )
        rule.setContent {
            Box(Modifier.size(200.dp)) {
                NonogramBoard(game = game, actions = NonogramGameActions.Noop)
            }
        }
        // Row 1 has clue 2 and is completely filled -> Completed state.
        rule
            .onNodeWithContentDescription(str(R.string.cd_row_clue, 1, 2))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, str(R.string.cd_clue_completed)))
        // Row 2 has clue 0 -> Completed state.
        rule
            .onNodeWithContentDescription(str(R.string.cd_row_clue, 2, 0))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, str(R.string.cd_clue_completed)))
        // Column 1 has clue 1, 1 -> partially filled so first clue is present.
        rule.onNodeWithContentDescription(str(R.string.cd_col_clue, 3, 0)).assertExists()

        // Pinch zoom exposes the TalkBack reset-zoom action on the corner.
        val centre =
            rule
                .onNodeWithContentDescription(str(R.string.cd_cell_position, 2, 2))
                .fetchSemanticsNode()
                .boundsInRoot.center
        rule.onRoot().performTouchInput {
            pinch(
                start0 = centre - Offset(10f, 0f),
                end0 = centre - Offset(40f, 0f),
                start1 = centre + Offset(10f, 0f),
                end1 = centre + Offset(40f, 0f),
            )
        }
        rule
            .onNodeWithContentDescription(str(R.string.cd_reset_zoom))
            .assertExists()
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithContentDescription(str(R.string.cd_reset_zoom)).assertDoesNotExist()
    }

    @Test
    fun controlsMeetMinimumTouchTargetHeight() {
        rule.setContent {
            NonogramGameScreen(
                state = NonogramUiState(game = crossGame(filled = setOf(1)), level = 2, canUndo = true),
                actions = NonogramGameActions.Noop,
                onOpenSettings = {},
                onOpenGameCenter = {},
            )
        }
        val minPx = with(rule.density) { 48.dp.toPx() }
        for (label in listOf(
            str(R.string.mode_fill),
            str(R.string.mode_cross),
            str(UiR.string.undo),
            str(UiR.string.restart),
        )) {
            val bounds = rule.onNodeWithText(label).fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.height >= minPx - 1f, "$label height ${bounds.height}px < ${minPx}px")
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h540dp-land")
    fun mediumLandscapeFoldableUsesSideBySideLayout() {
        val a = NonogramScreensTest.Recording()
        rule.setContent {
            NonogramGameScreen(
                state = NonogramUiState(game = crossGame(), level = 2, markMode = MarkMode.FILL),
                actions = a,
                onOpenSettings = {},
                onOpenGameCenter = {},
            )
        }
        val lastCell =
            rule
                .onNodeWithContentDescription(str(R.string.cd_cell_position, 3, 3))
                .fetchSemanticsNode()
                .boundsInRoot
        val toggle = rule.onNodeWithText(str(R.string.mode_fill)).fetchSemanticsNode().boundsInRoot
        assertTrue(toggle.left >= lastCell.right, "medium landscape should place controls beside the board")
    }

    @Test
    @Config(qualifiers = "w700dp-h1000dp-port")
    fun mediumPortraitTabletCapsControlButtonWidth() {
        val answer =
            crossPuzzle()
                .solution.indices
                .filter { crossPuzzle().solution[it] }
                .toSet()
        rule.setContent {
            NonogramGameScreen(
                state = NonogramUiState(game = crossGame(filled = answer), level = 2),
                actions = NonogramGameActions.Noop,
                onOpenSettings = {},
                onOpenGameCenter = {},
            )
        }
        val nextButton = rule.onNodeWithText(str(UiR.string.next_level)).fetchSemanticsNode().boundsInRoot
        val maxPx = with(rule.density) { 460.dp.toPx() }
        assertTrue(nextButton.width <= maxPx + 2f, "Next Level width ${nextButton.width}px exceeds 460dp ($maxPx)")
    }
}
