package com.vayunmathur.games.logicgate.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.logicgate.R
import com.vayunmathur.games.logicgate.domain.levels.ChipGroups
import com.vayunmathur.games.logicgate.domain.levels.LevelRegistry
import com.vayunmathur.games.logicgate.domain.model.Board
import com.vayunmathur.games.logicgate.domain.model.ChipCatalog
import com.vayunmathur.games.logicgate.domain.model.Circuit
import com.vayunmathur.games.logicgate.domain.model.Pin
import com.vayunmathur.games.logicgate.domain.sim.CaseResult
import com.vayunmathur.games.logicgate.domain.sim.VerifyResult
import com.vayunmathur.games.logicgate.platform.ComponentCard
import com.vayunmathur.games.logicgate.platform.EditorMode
import com.vayunmathur.games.logicgate.platform.GameUiState
import com.vayunmathur.games.logicgate.platform.LevelCard
import com.vayunmathur.games.logicgate.platform.LogicActions
import com.vayunmathur.games.logicgate.platform.ProgressionUiState
import com.vayunmathur.games.logicgate.platform.SandboxUiState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class LogicDeepAuditTest {
    @get:Rule val rule = createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun str(
        id: Int,
        vararg args: Any,
    ) = if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args)

    private val trayCard = hasContentDescription("onto the board", substring = true)

    private fun levelStateWithTray(verify: VerifyResult? = null): GameUiState {
        val level = requireNotNull(LevelRegistry["not"])
        val chips = LevelRegistry.allowedChips(level.id).mapNotNull { ChipCatalog.Builtin[it] }
        return GameUiState(
            mode = EditorMode.Level(level),
            board = Board(Circuit.forLevel(level.io), level.io),
            catalog = ChipCatalog.Builtin,
            chips = chips,
            manualInputs = List(level.inputs.size) { 0 },
            tray = ChipGroups.sections(chips, ChipCatalog.Builtin),
            verify = verify,
        )
    }

    @Config(qualifiers = "w700dp-h900dp")
    @Test
    fun `progression renders multi-column level grid on medium width and marks chapter headings`() {
        val cards =
            LevelRegistry.levels.mapIndexed { i, l ->
                LevelCard(l.id, i + 1, l.title, l.chapter, unlocked = true, stars = 0, bestCost = null, par = l.par)
            }
        rule.setContent {
            Box(Modifier.size(700.dp, 900.dp)) {
                ProgressionScreen(
                    ProgressionUiState(cards),
                    onOpenLevel = {},
                    onOpenGameCenter = {},
                )
            }
        }
        val first = rule.onNodeWithText(str(cards[0].title)).getUnclippedBoundsInRoot()
        val second = rule.onNodeWithText(str(cards[1].title)).getUnclippedBoundsInRoot()
        assertTrue(second.left >= first.right, "second level sits in column 2: first=$first second=$second")
        assertEquals(first.top, second.top, "first two levels share the same grid row")
        rule
            .onNodeWithText(str(R.string.lg_chapter_basics))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Config(qualifiers = "w700dp-h900dp")
    @Test
    fun `sandbox renders multi-column component grid on medium width and marks group headings`() {
        val state =
            SandboxUiState(
                listOf(
                    ComponentCard("custom:1", "Half Adder", "Arithmetic", 2, 2, 5),
                    ComponentCard("custom:2", "Full Adder", "Arithmetic", 3, 2, 9),
                ),
            )
        rule.setContent {
            Box(Modifier.size(700.dp, 900.dp)) {
                SandboxScreen(
                    state = state,
                    onOpen = {},
                    onCreate = {},
                    onOpenGameCenter = {},
                )
            }
        }
        val first = rule.onNodeWithText("Half Adder").getUnclippedBoundsInRoot()
        val second = rule.onNodeWithText("Full Adder").getUnclippedBoundsInRoot()
        assertTrue(second.left >= first.right, "second component sits in column 2: first=$first second=$second")
        assertEquals(first.top, second.top, "first two components share the same grid row")
        rule
            .onNodeWithText("Arithmetic")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Config(qualifiers = "w900dp-h700dp")
    @Test
    fun `expanded tablet screen defaults to side-by-side board and controls with contextual labels`() {
        rule.setContent {
            Box(Modifier.size(900.dp, 700.dp)) {
                GameScreen(
                    state = levelStateWithTray(),
                    actions = LogicActions.Noop,
                    onBack = {},
                    onNext = {},
                )
            }
        }
        val board = rule.onNodeWithTag(BOARD_TAG).getUnclippedBoundsInRoot()
        val tray = rule.onAllNodes(trayCard).onFirst().getUnclippedBoundsInRoot()
        assertTrue(tray.left >= board.right, "tray renders beside board on expanded width: $tray vs $board")
        rule.onNodeWithContentDescription(str(R.string.lg_cd_fit_board)).assertExists()
        rule.onNodeWithContentDescription(str(R.string.lg_cd_level_brief)).assertExists()
    }

    @Test
    fun `test panel exposes polite live region and 48dp touch targets`() {
        val cases =
            listOf(
                CaseResult("NOT 0 = 1", listOf(0), listOf(1), listOf(1), ok = true),
                CaseResult("NOT 1 = 0", listOf(1), listOf(0), listOf(1), ok = false),
            )
        rule.setContent {
            TestPanel(levelStateWithTray(VerifyResult(cases)), LogicActions.Noop)
        }
        val statusText = str(R.string.lg_tests_fail, 1, 2, "NOT 1 = 0")
        rule
            .onNodeWithText(statusText, useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val headerBounds = rule.onNodeWithText(str(R.string.lg_cost, 0)).getUnclippedBoundsInRoot()
        assertTrue(headerBounds.bottom - headerBounds.top >= 48.dp, "header touch height >= 48dp: $headerBounds")
        rule.onNodeWithText(str(R.string.lg_cost, 0)).performClick()
        val rowBounds =
            rule
                .onNodeWithContentDescription(str(R.string.lg_cd_case_pass, "NOT 0 = 1", "1"))
                .getUnclippedBoundsInRoot()
        assertTrue(rowBounds.bottom - rowBounds.top >= 48.dp, "test row touch height >= 48dp: $rowBounds")
    }

    @Test
    fun `bus value dialog exposes 48dp bit checkboxes and stepper descriptions`() {
        val updated = mutableListOf<Int>()
        rule.setContent {
            BusValueDialog(
                pin = Pin("a", 8),
                value = 0,
                onValue = { updated += it },
                onDismiss = {},
            )
        }
        rule.onNodeWithContentDescription(str(R.string.lg_cd_decrease_value)).assertExists()
        rule.onNodeWithContentDescription(str(R.string.lg_cd_increase_value)).assertExists()
        val bit0Node = rule.onNodeWithContentDescription(str(R.string.lg_cd_bit, 0, 0))
        val bounds = bit0Node.getUnclippedBoundsInRoot()
        assertTrue(bounds.right - bounds.left >= 48.dp, "bit width >= 48dp: $bounds")
        assertTrue(bounds.bottom - bounds.top >= 48.dp, "bit height >= 48dp: $bounds")
        bit0Node.performClick()
        assertEquals(listOf(1), updated)
    }

    @Test
    fun `level complete overlay exposes polite live region on solved summary`() {
        val level = requireNotNull(LevelRegistry["not"])
        val state = levelStateWithTray().copy(won = true, stars = 3, cost = 1, nextLevelId = "and")
        rule.setContent {
            LevelCompleteOverlay(state = state, level = level, onNext = {}, onDismiss = {})
        }
        rule
            .onNodeWithText(str(R.string.lg_cost_vs_par, 1, level.par))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }
}
