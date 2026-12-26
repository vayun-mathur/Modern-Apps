package com.vayunmathur.games.logicgate.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for games/logicgate: the Sandbox component editor — open a
 * new component, dismiss its initial ComponentSheet, and place a chip in it.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun componentEditor_openFromSandbox_showsEditorChrome() {
        val device = LogicGateE2eHarness.launchClean()

        LogicGateE2eHarness.switchToTab(device, LogicGateE2eHarness.SANDBOX_TAB)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.SANDBOX_TAGLINE)
        LogicGateE2eHarness.createSandboxComponent(device, dismissSettingsSheet = true)

        LogicGateE2eHarness.waitTextContains(device, COMPONENT_TITLE_PREFIX)
        LogicGateE2eHarness.waitTextContains(device, LogicGateE2eHarness.SANDBOX_STATUS)
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun componentEditor_placeNand_costRisesByOne() {
        val device = LogicGateE2eHarness.launchClean()

        LogicGateE2eHarness.switchToTab(device, LogicGateE2eHarness.SANDBOX_TAB)
        LogicGateE2eHarness.createSandboxComponent(device, dismissSettingsSheet = true)

        val before = LogicGateE2eHarness.costShown(device)
        LogicGateE2eHarness.placeChipViaSheet(device, "NAND")
        LogicGateE2eHarness.waitCost(
            device,
            before + 1,
            "placing a NAND did not raise the panel cost from $before NAND",
        )
        LogicGateE2eHarness.waitBoardDescContains(device, "1 gate")
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    private companion object {
        private const val COMPONENT_TITLE_PREFIX = "Component"
    }
}
