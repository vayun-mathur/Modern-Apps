package com.vayunmathur.games.logicgate.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey test: open the first level from the map, place a NAND via its ChipInfoSheet,
 * see the circuit cost and board gate count rise by one, undo it back down, and redo it.
 */
@RunWith(AndroidJUnit4::class)
class GamePlayTest {
    @Test
    fun play_openNot_placeNand_undoRemovesAndRedoRestoresIt() {
        val device = LogicGateE2eHarness.launchClean()
        LogicGateE2eHarness.openNotLevel(device, dismissBrief = true)

        val before = LogicGateE2eHarness.costShown(device)
        assertEquals(0, before)
        LogicGateE2eHarness.waitBoardDescContains(device, "0 gates")

        LogicGateE2eHarness.placeChipViaSheet(device, "NAND")
        LogicGateE2eHarness.waitCost(device, before + 1, "placing a NAND did not raise the cost")
        LogicGateE2eHarness.waitBoardDescContains(device, "1 gate")

        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.UNDO_DESC)
        LogicGateE2eHarness.waitCost(device, before, "undo did not remove the NAND")
        LogicGateE2eHarness.waitBoardDescContains(device, "0 gates")

        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.REDO_DESC)
        LogicGateE2eHarness.waitCost(device, before + 1, "redo did not restore the NAND")
        LogicGateE2eHarness.waitBoardDescContains(device, "1 gate")
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }
}
