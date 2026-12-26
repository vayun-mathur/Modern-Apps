package com.vayunmathur.games.pipes.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.ABSENT_TIMEOUT_MS
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BACK_DESC
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BADGES_DESC
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BOARD_BACK_TO_PACKS
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BOARD_COMPLETED
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BOARD_FILL_HINT
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BOARD_LEVEL
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BOARD_MOVES
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BOARD_NEXT_LEVEL
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BOARD_RESTART
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BOARD_UNDO
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BRIDGES_L1_CONNECT_ALL_PATHS
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.BRIDGE_MARK
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.CANCEL_LABEL
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.EFFECT_TIMEOUT_MS
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.EMPTY_MARK
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.GAME_CENTER_TITLE
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.LEVEL_SELECT_TITLE
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PACK_5X5
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PACK_5X5_L1_PATH_A
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PACK_5X5_L1_PATH_B
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PACK_5X5_L1_PATH_C
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PACK_6X6
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PACK_BRIDGES
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PACK_PORTALS
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PACK_SELECT_TITLE
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PIPE_MARK
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PORTALS_L1_JUMP_PATH
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.PORTAL_MARK
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.RESTART_DIALOG_MESSAGE
import com.vayunmathur.games.pipes.ui.PipesE2eHarness.RESTART_DIALOG_TITLE
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive gameplay E2E coverage for `:games:pipes`:
 * - Pack size & custom-topology selection (`5×5`, `6×6`, `Bridges`, `Portals`)
 * - Tap no-op, multi-cell pipe drawing, pipe crossing/cutting, and multi-step Undo
 * - Restart confirmation dialog: both Cancel (preserves board) and Confirm (resets board)
 * - Level picker prev/next arrows and unfinished progress persistence across navigation
 * - Bridge crossings & `Fill every cell to finish.` hint when all pairs connect with empty cells
 * - Portal teleports & non-optimal win on a pack's last level (`Back to packs` button)
 * - Optimal level solve -> `Solved in 3 moves!`, `Best 3`, `Completed`, `Next Level`,
 *   pack/level badges, and Game Center achievement unlocks/progress.
 */
@RunWith(AndroidJUnit4::class)
class PipesGameplayActionsE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)

    @Before
    fun setUp() {
        PipesE2eHarness.resetAppState(instrumentation.targetContext)
    }

    @After
    fun tearDown() {
        device.pressHome()
        PipesE2eHarness.resetAppState(instrumentation.targetContext)
    }

    @Test
    fun packSizeAndShapeSelection_loadsExpectedBoardDimensionsAndFeatures() {
        val packageName = PipesE2eHarness.launchFreshApp(device, instrumentation)

        // 5×5 pack -> Level 1 -> 5x5 grid with 3 pairs, 25 cells, par 3, disabled Undo/Restart.
        PipesE2eHarness.openPack(device, PACK_5X5)
        PipesE2eHarness.openLevel(device, 1)
        assertTrue(
            "expected 5x5 board summary, got: ${PipesE2eHarness.boardSummary(device)}",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.boardSummary(device) ==
                    "Board, 5 by 5. Pairs connected: 0 of 3. Cells filled: 0 of 25."
            },
        )
        assertNotNull(
            "missing initial Par 3 description",
            device.wait(Until.findObject(By.desc("No best yet, par 3")), CONTENT_TIMEOUT_MS),
        )
        assertEquals("0", PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES))
        assertEquals("1", PipesE2eHarness.readInfoBoxNumber(device, BOARD_LEVEL))
        assertFalse(
            "Undo should be disabled on fresh board",
            PipesE2eHarness.isControlEnabled(device.findObject(By.text(BOARD_UNDO))),
        )
        assertFalse(
            "Restart should be disabled on fresh board",
            PipesE2eHarness.isControlEnabled(device.findObject(By.text(BOARD_RESTART))),
        )

        // Back to Level Select -> Back to Pack Select.
        PipesE2eHarness.clickTopBarBack(device)
        assertNotNull(PipesE2eHarness.waitObject(device, By.text(LEVEL_SELECT_TITLE), CONTENT_TIMEOUT_MS))
        PipesE2eHarness.clickTopBarBack(device)
        assertNotNull(PipesE2eHarness.waitObject(device, By.text(PACK_SELECT_TITLE), CONTENT_TIMEOUT_MS))

        // 6×6 pack -> Level 1 -> 6x6 grid with 4 pairs, 36 cells.
        PipesE2eHarness.openPack(device, PACK_6X6)
        PipesE2eHarness.openLevel(device, 1)
        val matched6x6 =
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.boardSummary(device) ==
                    "Board, 6 by 6. Pairs connected: 0 of 4. Cells filled: 0 of 36."
            }
        assertTrue(
            "expected 6x6 board summary, got: ${PipesE2eHarness.boardSummary(device)}",
            matched6x6,
        )

        // Back to Pack Select -> scroll to Bridges custom topology pack -> Level 1 exposes bridge cell.
        PipesE2eHarness.clickTopBarBack(device)
        assertNotNull(PipesE2eHarness.waitObject(device, By.text(LEVEL_SELECT_TITLE), CONTENT_TIMEOUT_MS))
        PipesE2eHarness.clickTopBarBack(device)
        assertNotNull(PipesE2eHarness.waitObject(device, By.text(PACK_SELECT_TITLE), CONTENT_TIMEOUT_MS))

        PipesE2eHarness.openPack(device, PACK_BRIDGES)
        PipesE2eHarness.openLevel(device, 1)
        assertTrue(
            "expected Bridges level 1 summary, got: ${PipesE2eHarness.boardSummary(device)}",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.boardSummary(device) ==
                    "Board, 5 by 5. Pairs connected: 0 of 6. Cells filled: 0 of 25."
            },
        )
        val bridgeCell = PipesE2eHarness.cellAt(device, 2, 2)
        assertNotNull("center bridge cell (2, 2) missing", bridgeCell)
        assertTrue(
            "center cell should announce bridge feature: ${bridgeCell!!.contentDescription}",
            bridgeCell.contentDescription!!.contains(BRIDGE_MARK),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun tapAndStrokeMechanics_strayTapNoOp_multiMoveUndoAndPipeCut() {
        val packageName = PipesE2eHarness.launchFreshApp(device, instrumentation)
        PipesE2eHarness.openPack(device, PACK_5X5)
        PipesE2eHarness.openLevel(device, 1)

        // Stray tap on a dot and on an empty cell must not count as moves or enable Undo.
        PipesE2eHarness.tapCell(device, 0, 1)
        PipesE2eHarness.tapCell(device, 0, 0)
        assertEquals("0", PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES))
        assertFalse(PipesE2eHarness.isControlEnabled(device.findObject(By.text(BOARD_UNDO))))
        assertTrue(PipesE2eHarness.cellAt(device, 0, 0)!!.contentDescription!!.contains(EMPTY_MARK))

        // Move 1: draw pipe A along the left edge.
        PipesE2eHarness.drawStroke(
            device,
            instrumentation.uiAutomation,
            listOf(0 to 1, 0 to 0, 1 to 0, 2 to 0),
        )
        assertTrue(
            "pipe A did not land on (0,0)/(2,0)",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "1" &&
                    PipesE2eHarness.cellAt(device, 0, 0)?.contentDescription?.contains("${PIPE_MARK}A") == true &&
                    PipesE2eHarness.cellAt(device, 2, 0)?.contentDescription?.contains("${PIPE_MARK}A") == true
            },
        )
        assertTrue(PipesE2eHarness.isControlEnabled(device.findObject(By.text(BOARD_UNDO))))
        assertTrue(PipesE2eHarness.isControlEnabled(device.findObject(By.text(BOARD_RESTART))))

        // Move 2: draw pipe B into (0,3) -> (1,3).
        PipesE2eHarness.drawStroke(
            device,
            instrumentation.uiAutomation,
            listOf(0 to 2, 0 to 3, 1 to 3),
        )
        assertTrue(
            "pipe B did not claim (0,3)",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "2" &&
                    PipesE2eHarness.cellAt(device, 0, 3)?.contentDescription?.contains("${PIPE_MARK}B") == true
            },
        )

        // Move 3: draw pipe C across (0,3) -> cuts pipe B and takes ownership of (0,3).
        PipesE2eHarness.drawStroke(
            device,
            instrumentation.uiAutomation,
            listOf(0 to 4, 0 to 3, 1 to 3),
        )
        assertTrue(
            "pipe C did not cut pipe B at (0,3)",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "3" &&
                    PipesE2eHarness.cellAt(device, 0, 3)?.contentDescription?.contains("${PIPE_MARK}C") == true
            },
        )

        // Undo once: restores pipe B on (0,3) and drops Moves to 2.
        device.findObject(By.text(BOARD_UNDO))!!.click()
        assertTrue(
            "first undo did not restore pipe B on (0,3)",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "2" &&
                    PipesE2eHarness.cellAt(device, 0, 3)?.contentDescription?.contains("${PIPE_MARK}B") == true
            },
        )

        // Undo twice more: clears pipe B then pipe A, returning to Moves = 0 and disabled Undo.
        device.findObject(By.text(BOARD_UNDO))!!.click()
        assertTrue(
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "1" &&
                    PipesE2eHarness.cellAt(device, 0, 3)?.contentDescription?.contains(EMPTY_MARK) == true &&
                    PipesE2eHarness.cellAt(device, 0, 0)?.contentDescription?.contains("${PIPE_MARK}A") == true
            },
        )
        device.findObject(By.text(BOARD_UNDO))!!.click()
        assertTrue(
            "final undo did not reset board to 0 moves",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                val undoBtn = device.findObject(By.text(BOARD_UNDO))
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "0" &&
                    PipesE2eHarness.cellAt(device, 0, 0)?.contentDescription?.contains(EMPTY_MARK) == true &&
                    undoBtn != null &&
                    !PipesE2eHarness.isControlEnabled(undoBtn)
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun restartDialog_cancelPreservesBoard_confirmClearsProgress() {
        val packageName = PipesE2eHarness.launchFreshApp(device, instrumentation)
        PipesE2eHarness.openPack(device, PACK_5X5)
        PipesE2eHarness.openLevel(device, 1)

        // Make one move so Restart becomes enabled.
        PipesE2eHarness.drawStroke(
            device,
            instrumentation.uiAutomation,
            listOf(0 to 1, 0 to 0, 1 to 0),
        )
        assertTrue(
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "1" &&
                    PipesE2eHarness.isControlEnabled(device.findObject(By.text(BOARD_RESTART)))
            },
        )

        // Open Restart dialog -> verify title + message -> tap Cancel.
        device.findObject(By.text(BOARD_RESTART))!!.click()
        assertNotNull(
            "Restart confirmation title did not appear",
            device.wait(Until.findObject(By.text(RESTART_DIALOG_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Restart confirmation message did not appear",
            device.wait(Until.findObject(By.text(RESTART_DIALOG_MESSAGE)), CONTENT_TIMEOUT_MS),
        )
        val cancelButton = device.wait(Until.findObject(By.text(CANCEL_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("Cancel button missing in Restart dialog", cancelButton)
        cancelButton!!.click()

        // Dialog dismissed and drawn pipe + Moves = 1 remain intact.
        assertTrue(
            "Restart dialog did not dismiss on Cancel",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(RESTART_DIALOG_TITLE)) == null
            },
        )
        assertEquals("1", PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES))
        assertTrue(
            "Cancel must preserve drawn pipe",
            PipesE2eHarness.cellAt(device, 0, 0)!!.contentDescription!!.contains("${PIPE_MARK}A"),
        )

        // Re-open Restart dialog -> tap Confirm ("Restart").
        device.findObject(By.text(BOARD_RESTART))!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(RESTART_DIALOG_TITLE)), CONTENT_TIMEOUT_MS))
        val confirmRestart = PipesE2eHarness.findDialogConfirmRestart(device)
        assertNotNull("Confirm Restart button missing in dialog", confirmRestart)
        confirmRestart!!.click()

        // Dialog dismissed, board cleared, Moves = 0, Undo & Restart disabled.
        assertTrue(
            "Confirm Restart did not clear the board",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                val undoBtn = device.findObject(By.text(BOARD_UNDO))
                val restartBtn = device.findObject(By.text(BOARD_RESTART))
                device.findObject(By.text(RESTART_DIALOG_TITLE)) == null &&
                    PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "0" &&
                    PipesE2eHarness.cellAt(device, 0, 0)?.contentDescription?.contains(EMPTY_MARK) == true &&
                    undoBtn != null &&
                    !PipesE2eHarness.isControlEnabled(undoBtn) &&
                    restartBtn != null &&
                    !PipesE2eHarness.isControlEnabled(restartBtn)
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun levelNavigationAndProgressPersistence_arrowsAndBackRestoreUnfinishedBoard() {
        val packageName = PipesE2eHarness.launchFreshApp(device, instrumentation)
        PipesE2eHarness.openPack(device, PACK_5X5)
        PipesE2eHarness.openLevel(device, 1)

        // Level 1: previous arrow disabled, forward arrow enabled.
        val prevOnLevel1 = PipesE2eHarness.findPrevLevelButton(device)
        val nextOnLevel1 = PipesE2eHarness.findNextLevelButton(device)
        assertNotNull("prev arrow missing", prevOnLevel1)
        assertNotNull("next arrow missing", nextOnLevel1)
        assertFalse("prev arrow must be disabled on level 1", PipesE2eHarness.isControlEnabled(prevOnLevel1))
        assertTrue("next arrow must be enabled on level 1", PipesE2eHarness.isControlEnabled(nextOnLevel1))

        // Draw a stroke on Level 1.
        PipesE2eHarness.drawStroke(
            device,
            instrumentation.uiAutomation,
            listOf(0 to 1, 0 to 0, 1 to 0),
        )
        assertTrue(
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "1"
            },
        )

        // Step forward to Level 2 -> fresh 0-move board, prev arrow enabled.
        nextOnLevel1!!.click()
        assertTrue(
            "Forward arrow did not open level 2",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_LEVEL) == "2" &&
                    PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "0"
            },
        )
        val prevOnLevel2 = PipesE2eHarness.findPrevLevelButton(device)
        assertNotNull(prevOnLevel2)
        assertTrue("prev arrow must be enabled on level 2", PipesE2eHarness.isControlEnabled(prevOnLevel2))

        // Step back to Level 1 -> saved progress is restored automatically.
        prevOnLevel2!!.click()
        assertTrue(
            "returning via prev arrow did not restore Level 1 progress",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_LEVEL) == "1" &&
                    PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "1" &&
                    PipesE2eHarness.cellAt(device, 0, 0)?.contentDescription?.contains("${PIPE_MARK}A") == true
            },
        )

        // Navigate back to Level Select and reopen Level 1 -> progress still restored.
        PipesE2eHarness.findTopBarBackButton(device)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(LEVEL_SELECT_TITLE)), CONTENT_TIMEOUT_MS))
        PipesE2eHarness.openLevel(device, 1)
        assertTrue(
            "re-opening Level 1 from grid did not restore saved progress",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "1" &&
                    PipesE2eHarness.cellAt(device, 1, 0)?.contentDescription?.contains("${PIPE_MARK}A") == true
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun bridgesAndFillHint_crossingOverBridgeAndConnectingAllPairsWithEmptyCellsShowsHint() {
        val packageName = PipesE2eHarness.launchFreshApp(device, instrumentation)
        PipesE2eHarness.openPack(device, PACK_BRIDGES)
        PipesE2eHarness.openLevel(device, 1)

        // Draw all 6 straight paths (first two cross at bridge (2, 2); 8 cells remain empty).
        for (path in BRIDGES_L1_CONNECT_ALL_PATHS) {
            PipesE2eHarness.drawStroke(device, instrumentation.uiAutomation, path)
        }

        // All 6 pairs connected (proving the bridge overpass did not cut pipe A), 17/25 filled -> hint shown.
        assertTrue(
            "expected 6 of 6 pairs connected with 17 of 25 cells filled, got: ${PipesE2eHarness.boardSummary(device)}",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.boardSummary(device) ==
                    "Board, 5 by 5. Pairs connected: 6 of 6. Cells filled: 17 of 25."
            },
        )
        assertNotNull(
            "fill-every-cell hint did not appear when all pairs connected with empty cells",
            device.wait(Until.findObject(By.text(BOARD_FILL_HINT)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull("Undo should remain visible while board is not full", device.findObject(By.text(BOARD_UNDO)))

        // Undo one pair -> hint disappears cleanly.
        device.findObject(By.text(BOARD_UNDO))!!.click()
        assertTrue(
            "fill-every-cell hint did not disappear after Undo",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(BOARD_FILL_HINT)) == null &&
                    PipesE2eHarness.boardSummary(device)?.contains("Pairs connected: 5 of 6.") == true
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun portalsTopology_portalJumpConnectsAcrossGapAndLastLevelWinReturnsToPacks() {
        val packageName = PipesE2eHarness.launchFreshApp(device, instrumentation)
        PipesE2eHarness.openPack(device, PACK_PORTALS)
        PipesE2eHarness.openLevel(device, 1)

        // Level 1 exposes portal cells and lets a stroke jump the empty column 2 gap.
        val portalCell = PipesE2eHarness.cellAt(device, 0, 1)
        assertNotNull("portal cell (0, 1) missing", portalCell)
        assertTrue(
            "cell (0, 1) should announce portal feature: ${portalCell!!.contentDescription}",
            portalCell.contentDescription!!.contains(PORTAL_MARK),
        )
        PipesE2eHarness.drawStroke(device, instrumentation.uiAutomation, PORTALS_L1_JUMP_PATH)
        assertTrue(
            "portal jump did not connect pair 1 of 1: ${PipesE2eHarness.boardSummary(device)}",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.boardSummary(device)?.contains("Pairs connected: 1 of 1.") == true &&
                    device.findObject(By.text(BOARD_FILL_HINT)) != null
            },
        )

        // Step to Level 3 (the last level of the 3-level Portals pack; Forward disables there).
        PipesE2eHarness.findNextLevelButton(device)!!.click()
        assertTrue(
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_LEVEL) == "2"
            },
        )
        PipesE2eHarness.findNextLevelButton(device)!!.click()
        assertTrue(
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                val nextBtn = PipesE2eHarness.findNextLevelButton(device)
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_LEVEL) == "3" &&
                    nextBtn != null &&
                    !PipesE2eHarness.isControlEnabled(nextBtn)
            },
        )

        // Make 1 extra partial move before solving in 4 total moves (non-optimal vs par 3).
        PipesE2eHarness.drawStroke(device, instrumentation.uiAutomation, listOf(0 to 2, 0 to 3))
        PipesE2eHarness.drawStroke(device, instrumentation.uiAutomation, PACK_5X5_L1_PATH_A)
        PipesE2eHarness.drawStroke(device, instrumentation.uiAutomation, PACK_5X5_L1_PATH_B)
        PipesE2eHarness.drawStroke(device, instrumentation.uiAutomation, PACK_5X5_L1_PATH_C)

        // Last-level win shows Solved banner + "Back to packs" (and no Next Level / Undo / Restart).
        assertNotNull(
            "non-optimal solved banner did not appear",
            device.wait(Until.findObject(By.text("Solved in 4 moves!")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Best 4 moves, par 3 readout missing",
            PipesE2eHarness.waitObject(device, By.desc("Best 4 moves, par 3"), CONTENT_TIMEOUT_MS),
        )
        val backToPacks = PipesE2eHarness.waitObject(device, By.text(BOARD_BACK_TO_PACKS), CONTENT_TIMEOUT_MS)
        assertNotNull("Back to packs button missing on last level win", backToPacks)
        assertNull("Next Level must not appear on pack's last level", device.findObject(By.text(BOARD_NEXT_LEVEL)))
        assertNull("Undo must disappear after win", device.findObject(By.text(BOARD_UNDO)))
        assertNull("Restart must disappear after win", device.findObject(By.text(BOARD_RESTART)))

        // Tapping "Back to packs" returns straight to Pack Select with Portals updated to 1/3.
        PipesE2eHarness.waitObject(device, By.text(BOARD_BACK_TO_PACKS), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Back to packs did not return to Pack Select",
            PipesE2eHarness.waitObject(device, By.text(PACK_SELECT_TITLE), CONTENT_TIMEOUT_MS),
        )
        PipesE2eHarness.scrollToText(device, PACK_PORTALS)
        assertNotNull(
            "Portals completion counter did not update to 1 of 3",
            device.wait(Until.findObject(By.desc("1 of 3 levels completed")), CONTENT_TIMEOUT_MS),
        )
        PipesE2eHarness.openPack(device, PACK_PORTALS)
        assertNotNull(
            "Level 3 non-optimal completion badge missing",
            device.wait(Until.findObject(By.desc("Level 3, completed")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun solveLevelOptimal_updatesStatsBadgesNextLevelAndGameCenterAchievements() {
        val packageName = PipesE2eHarness.launchFreshApp(device, instrumentation)
        PipesE2eHarness.openPack(device, PACK_5X5)
        PipesE2eHarness.openLevel(device, 1)

        // Solve 5×5 Level 1 in the exact 3 optimal moves.
        PipesE2eHarness.drawStroke(device, instrumentation.uiAutomation, PACK_5X5_L1_PATH_A)
        PipesE2eHarness.drawStroke(device, instrumentation.uiAutomation, PACK_5X5_L1_PATH_B)
        PipesE2eHarness.drawStroke(device, instrumentation.uiAutomation, PACK_5X5_L1_PATH_C)

        // Verify win UI: Solved banner, Completed badge, Best 3 / Par 3, Next Level, no Undo/Restart.
        assertNotNull(
            "Solved in 3 moves! banner never appeared",
            device.wait(Until.findObject(By.text("Solved in 3 moves!")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Completed badge never appeared in LevelPickerBox",
            device.wait(Until.findObject(By.text(BOARD_COMPLETED)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Best 3 moves, par 3 readout never appeared",
            PipesE2eHarness.waitObject(device, By.desc("Best 3 moves, par 3"), CONTENT_TIMEOUT_MS),
        )
        val nextLevel = device.wait(Until.findObject(By.text(BOARD_NEXT_LEVEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("Next Level button missing after solving Level 1", nextLevel)
        assertNull(
            "Undo should not appear after solving",
            device.wait(Until.findObject(By.text(BOARD_UNDO)), ABSENT_TIMEOUT_MS),
        )

        // Touching a won board is ignored and leaves the win state intact.
        PipesE2eHarness.tapCell(device, 0, 1)
        assertNotNull(device.findObject(By.text(BOARD_NEXT_LEVEL)))

        // Tapping Next Level advances directly to Level 2 with a fresh 0-move board.
        nextLevel!!.click()
        assertTrue(
            "Next Level did not open Level 2",
            PipesE2eHarness.waitUntil(EFFECT_TIMEOUT_MS) {
                PipesE2eHarness.readInfoBoxNumber(device, BOARD_LEVEL) == "2" &&
                    PipesE2eHarness.readInfoBoxNumber(device, BOARD_MOVES) == "0" &&
                    device.findObject(By.text(BOARD_UNDO)) != null
            },
        )

        // Back to Level Select: Level 1 carries the optimal-score accessibility badge.
        PipesE2eHarness.clickTopBarBack(device)
        assertNotNull(PipesE2eHarness.waitObject(device, By.text(LEVEL_SELECT_TITLE), CONTENT_TIMEOUT_MS))
        assertNotNull(
            "Level 1 optimal score badge missing on Level Select",
            PipesE2eHarness.waitObject(device, By.desc("Level 1, optimal score"), CONTENT_TIMEOUT_MS),
        )

        // Back to Pack Select: 5×5 shows 1 of 30 completed.
        PipesE2eHarness.clickTopBarBack(device)
        assertNotNull(PipesE2eHarness.waitObject(device, By.text(PACK_SELECT_TITLE), CONTENT_TIMEOUT_MS))
        assertNotNull(
            "5×5 pack progress did not update to 1 of 30",
            PipesE2eHarness.waitObject(device, By.desc("1 of 30 levels completed"), CONTENT_TIMEOUT_MS),
        )

        // Open Game Center -> verify unlocked achievements and updated Pipe Master progress.
        PipesE2eHarness.dismissAchievementToasts(device)
        val badgesButton = PipesE2eHarness.waitObject(device, By.desc(BADGES_DESC), CONTENT_TIMEOUT_MS)
        assertNotNull("Game Center badges action missing from Pack Select top bar", badgesButton)
        badgesButton!!.click()
        assertNotNull(
            "Game Center screen never appeared",
            device.wait(Until.findObject(By.text(GAME_CENTER_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(device.wait(Until.findObject(By.text("Plumber")), CONTENT_TIMEOUT_MS))
        assertNotNull(device.wait(Until.findObject(By.text("Connected")), CONTENT_TIMEOUT_MS))
        assertNotNull(device.wait(Until.findObject(By.text("Perfectionist")), CONTENT_TIMEOUT_MS))
        assertNotNull(
            "Pipe Master progress did not advance to 1 / 50",
            PipesE2eHarness.scrollToText(device, "1 / 50", maxSwipes = 4),
        )

        // Back from Game Center returns to Pack Select.
        device.wait(Until.findObject(By.pkg(packageName).desc(BACK_DESC)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS))
        assertEquals(packageName, device.currentPackageName)
    }
}
