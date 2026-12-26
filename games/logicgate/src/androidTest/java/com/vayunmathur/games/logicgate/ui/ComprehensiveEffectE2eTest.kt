package com.vayunmathur.games.logicgate.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect tests for Logic Gate: placing components must move the circuit cost and the
 * board's gate count, and a component created in the Sandbox must persist in the list.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Test
    fun level_placeTwoNands_costBoardAndVerifierTrackState() {
        val device = LogicGateE2eHarness.launchClean()
        LogicGateE2eHarness.openNotLevel(device, dismissBrief = true)

        val costBefore = LogicGateE2eHarness.costShown(device)
        val boardBefore = LogicGateE2eHarness.boardDescription(device)

        LogicGateE2eHarness.placeChipViaSheet(device, "NAND")
        LogicGateE2eHarness.waitCost(device, costBefore + 1, "placing the first NAND did not raise the cost")
        LogicGateE2eHarness.waitBoardDescContains(device, "1 gate")

        LogicGateE2eHarness.placeChipViaSheet(device, "NAND")
        LogicGateE2eHarness.waitCost(device, costBefore + 2, "placing the second NAND did not raise the cost")
        LogicGateE2eHarness.waitBoardDescContains(device, "2 gates")

        val boardAfter = LogicGateE2eHarness.boardDescription(device)
        assertTrue(
            "board gate count never moved after placing two NANDs: before=$boardBefore after=$boardAfter",
            boardAfter != null && boardAfter != boardBefore,
        )
        assertTrue(
            "verifier status readout missing after circuit edits",
            verifierStatus(device) != null,
        )
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun sandbox_createComponent_placeNand_componentListed() {
        val device = LogicGateE2eHarness.launchClean()

        LogicGateE2eHarness.switchToTab(device, LogicGateE2eHarness.SANDBOX_TAB)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.SANDBOX_TAGLINE)
        val listBefore = LogicGateE2eHarness.visibleTexts(device)

        LogicGateE2eHarness.createSandboxComponent(device, dismissSettingsSheet = true)
        val costBefore = LogicGateE2eHarness.costShown(device)
        LogicGateE2eHarness.placeChipViaSheet(device, "NAND")
        LogicGateE2eHarness.waitCost(device, costBefore + 1, "placing a NAND in the sandbox did not raise the cost")

        device.pressBack()
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.SANDBOX_TAGLINE)
        val listed =
            LogicGateE2eHarness.waitUntil(LogicGateE2eHarness.EFFECT_TIMEOUT_MS) {
                val texts = LogicGateE2eHarness.visibleTexts(device)
                texts.any { it.startsWith(COMPONENT_PREFIX) } && texts != listBefore
            }
        assertTrue(
            "the created component never appeared in the sandbox list; " +
                "before=$listBefore after=${LogicGateE2eHarness.visibleTexts(device)}",
            listed,
        )
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    private fun verifierStatus(device: UiDevice): String? =
        device
            .findObjects(By.pkg(LogicGateE2eHarness.packageName()))
            .mapNotNull { it.text }
            .firstOrNull { it.contains(PASSING_MARK) || it.startsWith(FAILING_MARK) || it == CHECKING }

    private companion object {
        private const val PASSING_MARK = "Passing:"
        private const val FAILING_MARK = "✗"
        private const val CHECKING = "Checking…"
        private const val COMPONENT_PREFIX = "Component"
    }
}
