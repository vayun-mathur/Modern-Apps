package com.vayunmathur.games.logicgate.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for the circuit editor: chip tray sheet cancel/add, direct drag placement,
 * input toggling, valid and rejected wiring, wire/gate SelectionBar clear & delete,
 * trash-zone deletion, undo/redo, fit-to-view, truth table probing/stepping, and solving
 * level 1 (NOT) through LevelCompleteOverlay into level 2 (AND).
 */
@RunWith(AndroidJUnit4::class)
class CircuitEditingAndSolvingE2eTest {
    @Test
    fun chipPlacement_cancelSheetDoesNotPlace_trayDragAndConstantsPlace() {
        val device = LogicGateE2eHarness.launchClean()
        LogicGateE2eHarness.openNotLevel(device, dismissBrief = true)

        // Open ChipInfoSheet and dismiss via scrim (cancel): board stays untouched.
        LogicGateE2eHarness.openChipInfoSheet(device, "NAND")
        LogicGateE2eHarness.waitText(device, NAND_BLURB)
        LogicGateE2eHarness.clickDesc(device, "Close sheet")
        assertTrue(
            "ChipInfoSheet did not dismiss",
            LogicGateE2eHarness.waitGoneFresh(device, By.text(LogicGateE2eHarness.ADD_TO_BOARD)),
        )
        LogicGateE2eHarness.waitCost(device, 0, "dismissing ChipInfoSheet should not place a gate")
        LogicGateE2eHarness.waitBoardDescContains(device, "0 gates")

        // Pull NAND upward out of the tray directly onto the canvas.
        val boardBounds = LogicGateE2eHarness.boardNode(device).visibleBounds
        val nandBounds = LogicGateE2eHarness.findTrayCard(device, "NAND").visibleBounds
        device.drag(
            nandBounds.centerX(),
            nandBounds.centerY(),
            boardBounds.centerX(),
            boardBounds.centerY(),
            LogicGateE2eHarness.DRAG_STEPS,
        )
        device.waitForIdle()
        LogicGateE2eHarness.waitCost(device, 1, "dragging NAND onto the board did not raise cost")
        LogicGateE2eHarness.waitBoardDescContains(device, "1 gate")

        // Place zero-cost constant chips (HIGH and LOW) via ChipInfoSheet.
        LogicGateE2eHarness.placeChipViaSheet(device, "HIGH")
        LogicGateE2eHarness.waitBoardDescContains(device, "2 gates")
        LogicGateE2eHarness.placeChipViaSheet(device, "LOW")
        LogicGateE2eHarness.waitBoardDescContains(device, "3 gates")
        LogicGateE2eHarness.waitCost(device, 1, "HIGH and LOW should cost 0 NAND")
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun canvasInteractions_toggleInput_invalidWire_selectDeleteWireAndGate_trashAndFit() {
        val device = LogicGateE2eHarness.launchClean()
        LogicGateE2eHarness.openNotLevel(device, dismissBrief = true)

        val boardBounds = LogicGateE2eHarness.boardNode(device).visibleBounds
        val geo = LogicGateE2eHarness.NotBoardGeometry(boardBounds, LogicGateE2eHarness.density())

        // Toggle 1-bit input `a` directly on the board.
        LogicGateE2eHarness.waitBoardDescContains(device, "a equals 0")
        device.click(geo.inputBody.x, geo.inputBody.y)
        LogicGateE2eHarness.waitBoardDescContains(device, "a equals 1")
        device.click(geo.inputBody.x, geo.inputBody.y)
        LogicGateE2eHarness.waitBoardDescContains(device, "a equals 0")

        // Place NAND and wire `a.out -> NAND.in0`.
        LogicGateE2eHarness.placeChipViaSheet(device, "NAND")
        LogicGateE2eHarness.waitBoardDescContains(device, "1 gate")
        geo.drag(device, geo.inputOutPin, geo.nandIn0Pin)
        LogicGateE2eHarness.waitBoardDescContains(device, "1 wire")

        // Same-side invalid wire (`a.out -> NAND.out0`) is rejected with a snackbar message.
        geo.drag(device, geo.inputOutPin, geo.nandOutPin)
        LogicGateE2eHarness.waitText(device, WIRE_SAME_SIDE_ERROR)
        LogicGateE2eHarness.waitBoardDescContains(device, "1 wire")

        // Select the wire -> Clear selection keeps it -> re-select & Delete removes it.
        device.click(geo.inputToNandIn0Mid.x, geo.inputToNandIn0Mid.y)
        LogicGateE2eHarness.waitText(device, SELECTED_WIRE_LABEL)
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.CLEAR_SELECTION_DESC)
        assertTrue(
            "SelectionBar did not dismiss on Clear selection",
            device.wait(Until.gone(By.text(SELECTED_WIRE_LABEL)), LogicGateE2eHarness.SHORT_TIMEOUT_MS),
        )
        LogicGateE2eHarness.waitBoardDescContains(device, "1 wire")

        device.click(geo.inputToNandIn0Mid.x, geo.inputToNandIn0Mid.y)
        LogicGateE2eHarness.waitText(device, SELECTED_WIRE_LABEL)
        LogicGateE2eHarness.clickText(device, LogicGateE2eHarness.DELETE)
        LogicGateE2eHarness.waitBoardDescContains(device, "0 wires")

        // Undo restores the wire; another Undo removes it; Redo brings it back.
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.UNDO_DESC)
        LogicGateE2eHarness.waitBoardDescContains(device, "1 wire")
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.UNDO_DESC)
        LogicGateE2eHarness.waitBoardDescContains(device, "0 wires")
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.REDO_DESC)
        LogicGateE2eHarness.waitBoardDescContains(device, "1 wire")

        // Select NAND body -> Delete via SelectionBar removes gate & wire -> Undo restores both.
        device.click(geo.nandBody.x, geo.nandBody.y)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.DELETE)
        LogicGateE2eHarness.clickText(device, LogicGateE2eHarness.DELETE)
        LogicGateE2eHarness.waitBoardDescContains(device, "0 gates")
        LogicGateE2eHarness.waitBoardDescContains(device, "0 wires")
        LogicGateE2eHarness.waitCost(device, 0)

        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.UNDO_DESC)
        LogicGateE2eHarness.waitBoardDescContains(device, "1 gate")
        LogicGateE2eHarness.waitBoardDescContains(device, "1 wire")
        LogicGateE2eHarness.waitCost(device, 1)

        // Drag NAND gate down onto the chip tray (TrashZone) to delete it.
        val trayBounds = LogicGateE2eHarness.findTrayCard(device, "NAND").visibleBounds
        device.drag(
            geo.nandBody.x,
            geo.nandBody.y,
            trayBounds.centerX(),
            trayBounds.centerY(),
            LogicGateE2eHarness.DRAG_STEPS,
        )
        device.waitForIdle()
        LogicGateE2eHarness.waitBoardDescContains(device, "0 gates")
        LogicGateE2eHarness.waitCost(device, 0)

        // Fit circuit to view keeps the editor responsive.
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.FIT_BOARD_DESC)
        LogicGateE2eHarness.waitDesc(device, LogicGateE2eHarness.UNDO_DESC)
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun testPanel_truthTableExpand_probeRows_stepPrevNext_backToLive_collapse() {
        val device = LogicGateE2eHarness.launchClean()
        LogicGateE2eHarness.openNotLevel(device, dismissBrief = true)

        // Collapsed header shows initial failure status and cost.
        LogicGateE2eHarness.waitTextContains(device, NOT_FAIL_HEADER)

        // Expand truth table by tapping the TestPanel header readout.
        val header = device.wait(Until.findObject(LogicGateE2eHarness.cost(0)), LogicGateE2eHarness.TIMEOUT_MS)
        header.click()
        LogicGateE2eHarness.waitText(device, COL_TEST)
        LogicGateE2eHarness.waitText(device, COL_GOT)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.PROBE_HINT)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.LIVE_HINT)

        // Both truth-table rows expose pass/fail descriptions.
        val row0 = LogicGateE2eHarness.waitDesc(device, ROW_NOT_0_FAIL)
        LogicGateE2eHarness.waitDesc(device, ROW_NOT_1_PASS)

        // Tap row 0 to enter probe mode.
        row0.click()
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.BACK_TO_LIVE)
        LogicGateE2eHarness.waitText(device, ROW_NOT_0_TITLE)
        assertFalse(
            "Previous test case should be disabled on row 0",
            LogicGateE2eHarness.isControlEnabled(
                LogicGateE2eHarness.waitDesc(device, LogicGateE2eHarness.PREV_TEST_DESC),
            ),
        )
        assertTrue(
            "Next test case should be enabled on row 0",
            LogicGateE2eHarness.isControlEnabled(
                LogicGateE2eHarness.waitDesc(device, LogicGateE2eHarness.NEXT_TEST_DESC),
            ),
        )
        LogicGateE2eHarness.waitBoardDescContains(device, "a equals 0")

        // Step forward to row 1.
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.NEXT_TEST_DESC)
        LogicGateE2eHarness.waitText(device, ROW_NOT_1_TITLE)
        assertTrue(
            "Previous test case should be enabled on row 1",
            LogicGateE2eHarness.isControlEnabled(
                LogicGateE2eHarness.waitDesc(device, LogicGateE2eHarness.PREV_TEST_DESC),
            ),
        )
        assertFalse(
            "Next test case should be disabled on the last row",
            LogicGateE2eHarness.isControlEnabled(
                LogicGateE2eHarness.waitDesc(device, LogicGateE2eHarness.NEXT_TEST_DESC),
            ),
        )
        LogicGateE2eHarness.waitBoardDescContains(device, "a equals 1")

        // Step back to row 0.
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.PREV_TEST_DESC)
        LogicGateE2eHarness.waitText(device, ROW_NOT_0_TITLE)
        LogicGateE2eHarness.waitBoardDescContains(device, "a equals 0")

        // Exit probe mode via Back to live.
        LogicGateE2eHarness.clickText(device, LogicGateE2eHarness.BACK_TO_LIVE)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.PROBE_HINT)

        // Collapse truth table by tapping the header again.
        device.wait(Until.findObject(LogicGateE2eHarness.cost(0)), LogicGateE2eHarness.TIMEOUT_MS).click()
        assertTrue(
            "truth table did not collapse",
            device.wait(Until.gone(By.text(LogicGateE2eHarness.PROBE_HINT)), LogicGateE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun solveNotLevel_completeOverlayViewBoardKeepEditing_unlocksAndNextLevel() {
        val device = LogicGateE2eHarness.launchClean()
        LogicGateE2eHarness.openNotLevel(device, dismissBrief = true)

        val boardBounds = LogicGateE2eHarness.boardNode(device).visibleBounds
        val geo = LogicGateE2eHarness.NotBoardGeometry(boardBounds, LogicGateE2eHarness.density())

        // Build optimal 1-NAND NOT circuit: a -> NAND.in0, a -> NAND.in1, NAND.out -> o.
        LogicGateE2eHarness.placeChipViaSheet(device, "NAND")
        LogicGateE2eHarness.waitBoardDescContains(device, "1 gate")
        geo.drag(device, geo.inputOutPin, geo.nandIn0Pin)
        LogicGateE2eHarness.waitBoardDescContains(device, "1 wire")
        geo.drag(device, geo.inputOutPin, geo.nandIn1Pin)
        LogicGateE2eHarness.waitBoardDescContains(device, "2 wires")
        geo.drag(device, geo.nandOutPin, geo.outputInPin)

        // LevelCompleteOverlay appears with stars, par score, and unlocked chip.
        LogicGateE2eHarness.waitText(device, SOLVED_TITLE)
        LogicGateE2eHarness.waitText(device, COST_VS_PAR_NOT)
        LogicGateE2eHarness.waitText(device, NEW_CHIPS_NOT)
        LogicGateE2eHarness.waitText(device, NEXT_LEVEL)
        LogicGateE2eHarness.waitText(device, KEEP_EDITING)

        // View Board hides the modal card and shows the bottom bar; Show Result restores it.
        LogicGateE2eHarness.clickText(device, VIEW_BOARD)
        LogicGateE2eHarness.waitText(device, SHOW_RESULT)
        LogicGateE2eHarness.clickText(device, SHOW_RESULT)
        LogicGateE2eHarness.waitText(device, SOLVED_TITLE)

        // Keep editing dismisses the overlay and lets the player verify live behavior.
        LogicGateE2eHarness.clickText(device, KEEP_EDITING)
        assertTrue(
            "LevelCompleteOverlay did not dismiss on Keep editing",
            device.wait(Until.gone(By.text(SOLVED_TITLE)), LogicGateE2eHarness.SHORT_TIMEOUT_MS),
        )
        LogicGateE2eHarness.waitTextContains(device, PASSING_TWO_OF_TWO)
        LogicGateE2eHarness.waitBoardDescContains(device, "a equals 0")
        LogicGateE2eHarness.waitBoardDescContains(device, "o equals 1")

        // Flip input `a` live and confirm output `o` inverts to 0 and back to 1.
        device.click(geo.inputBody.x, geo.inputBody.y)
        LogicGateE2eHarness.waitBoardDescContains(device, "a equals 1")
        LogicGateE2eHarness.waitBoardDescContains(device, "o equals 0")
        device.click(geo.inputBody.x, geo.inputBody.y)
        LogicGateE2eHarness.waitBoardDescContains(device, "a equals 0")
        LogicGateE2eHarness.waitBoardDescContains(device, "o equals 1")

        // Undo then Redo the final wire to re-trigger LevelCompleteOverlay and advance to AND.
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.UNDO_DESC)
        LogicGateE2eHarness.waitTextContains(device, NOT_FAIL_HEADER)
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.REDO_DESC)
        LogicGateE2eHarness.waitText(device, SOLVED_TITLE)
        LogicGateE2eHarness.clickText(device, NEXT_LEVEL)

        // Level 2 ("AND") opens with NOT now unlocked in the chip tray.
        device
            .wait(Until.findObject(By.text(LogicGateE2eHarness.START_BUILDING)), LogicGateE2eHarness.SHORT_TIMEOUT_MS)
            ?.click()
        device.wait(Until.gone(By.text(LogicGateE2eHarness.START_BUILDING)), LogicGateE2eHarness.SHORT_TIMEOUT_MS)
        LogicGateE2eHarness.waitText(device, AND_LEVEL_TITLE)
        LogicGateE2eHarness.findTrayCard(device, "NOT")

        // Return to Progression and confirm solved progress, best cost, and unlocked AND.
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.BACK_DESC)
        LogicGateE2eHarness.waitText(device, SOLVED_ONE)
        LogicGateE2eHarness.waitText(device, BEST_ONE_PAR_ONE)
        assertNull("AND should now be unlocked", device.findObject(By.desc(LOCKED_AND_DESC)))
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    private companion object {
        private const val NAND_BLURB = "o = 0 only when a=1 and b=1; otherwise 1."
        private const val WIRE_SAME_SIDE_ERROR = "Connect an output pin to an input pin."
        private const val SELECTED_WIRE_LABEL = "Wire"
        private const val NOT_FAIL_HEADER = "✗ 1/2"
        private const val PASSING_TWO_OF_TWO = "✓ Passing: 2/2"
        private const val COL_TEST = "test"
        private const val COL_GOT = "got"
        private const val ROW_NOT_0_TITLE = "NOT 0 = 1"
        private const val ROW_NOT_1_TITLE = "NOT 1 = 0"
        private const val ROW_NOT_0_FAIL = "NOT 0 = 1: failed, got 0"
        private const val ROW_NOT_1_PASS = "NOT 1 = 0: passed, got 0"
        private const val SOLVED_TITLE = "Circuit verified!"
        private const val COST_VS_PAR_NOT = "Cost 1 NAND · par 1"
        private const val NEW_CHIPS_NOT = "New chips: NOT"
        private const val NEXT_LEVEL = "Next level"
        private const val VIEW_BOARD = "View Board"
        private const val SHOW_RESULT = "Show Result"
        private const val KEEP_EDITING = "Keep editing"
        private const val AND_LEVEL_TITLE = "2 · AND"
        private const val SOLVED_ONE = "Solved: 1 / 28"
        private const val BEST_ONE_PAR_ONE = "Best 1 · par 1"
        private const val LOCKED_AND_DESC = "AND, Locked"
    }
}
