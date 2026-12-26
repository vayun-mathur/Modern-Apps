package com.vayunmathur.games.logicgate.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for the Sandbox workflow: component settings (rename, group, group chip reuse),
 * pin placement/renaming/deletion, BusValueDialog stepper and bit toggles, delete confirmation
 * dialog Cancel & Confirm paths, and reusing custom components inside a level's chip tray.
 */
@RunWith(AndroidJUnit4::class)
class SandboxComponentE2eTest {
    @Test
    fun componentSettings_renameGroupAndAssistChipReuse() {
        val device = LogicGateE2eHarness.launchClean()
        LogicGateE2eHarness.switchToTab(device, LogicGateE2eHarness.SANDBOX_TAB)

        // Create first component, rename it and assign a custom group.
        LogicGateE2eHarness.createSandboxComponent(device, dismissSettingsSheet = false)
        val fields1 = LogicGateE2eHarness.sortedEditTexts(device)
        assertTrue("expected Name and Group fields in ComponentSheet", fields1.size >= 2)
        fields1[0].setText(COMP_INVERTER)
        LogicGateE2eHarness.sortedEditTexts(device)[1].setText(GROUP_CUSTOM)
        LogicGateE2eHarness.scrollSheetToText(device, LogicGateE2eHarness.DONE).click()
        assertTrue(
            "ComponentSheet did not close on Done",
            LogicGateE2eHarness.waitGoneFresh(device, By.text(LogicGateE2eHarness.DONE)),
        )

        LogicGateE2eHarness.waitText(device, COMP_INVERTER)
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.BACK_DESC)
        LogicGateE2eHarness.waitText(device, GROUP_CUSTOM)
        LogicGateE2eHarness.waitText(device, COMP_INVERTER)

        // Create second component and reuse the custom group via its AssistChip.
        LogicGateE2eHarness.createSandboxComponent(device, dismissSettingsSheet = false)
        LogicGateE2eHarness.sortedEditTexts(device)[0].setText(COMP_BUFFER)
        LogicGateE2eHarness.clickText(device, GROUP_CUSTOM)
        LogicGateE2eHarness.scrollSheetToText(device, LogicGateE2eHarness.DONE).click()
        assertTrue(
            "ComponentSheet did not close on Done",
            LogicGateE2eHarness.waitGoneFresh(device, By.text(LogicGateE2eHarness.DONE)),
        )

        LogicGateE2eHarness.waitText(device, COMP_BUFFER)
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.BACK_DESC)
        LogicGateE2eHarness.waitText(device, GROUP_CUSTOM)
        LogicGateE2eHarness.waitText(device, COMP_INVERTER)
        LogicGateE2eHarness.waitText(device, COMP_BUFFER)
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun sandboxPins_addRenameDelete_andBusValueDialogControls() {
        val device = LogicGateE2eHarness.launchClean()
        LogicGateE2eHarness.switchToTab(device, LogicGateE2eHarness.SANDBOX_TAB)
        LogicGateE2eHarness.createSandboxComponent(device, dismissSettingsSheet = true)

        // Place a 4-bit input pin from the Pins tab.
        LogicGateE2eHarness.selectTrayTab(device, TRAY_PINS)
        LogicGateE2eHarness.placeChipViaSheet(device, "IN", busBadge = "4-bit")
        LogicGateE2eHarness.waitBoardDescContains(device, "a equals 0")

        // Center the single 4-bit input node with Fit and tap it to open BusValueDialog.
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.FIT_BOARD_DESC)
        val boardBounds = LogicGateE2eHarness.boardNode(device).visibleBounds
        device.click(boardBounds.centerX(), boardBounds.centerY())

        LogicGateE2eHarness.waitText(device, BUS_DIALOG_TITLE)
        LogicGateE2eHarness.waitText(device, "0  ·  0")

        // Exercise Increase stepper, bit toggle (bit 3 -> +8 = 9), Decrease stepper (-> 8), and bit 1 (-> 10 / A).
        LogicGateE2eHarness.clickDesc(device, INCREASE_VALUE_DESC)
        LogicGateE2eHarness.waitText(device, "1  ·  1")

        LogicGateE2eHarness.clickDesc(device, "Bit 3, 0")
        LogicGateE2eHarness.waitText(device, "9  ·  9")
        LogicGateE2eHarness.waitDesc(device, "Bit 3, 1")

        LogicGateE2eHarness.clickDesc(device, DECREASE_VALUE_DESC)
        LogicGateE2eHarness.waitText(device, "8  ·  8")

        LogicGateE2eHarness.clickDesc(device, "Bit 1, 0")
        LogicGateE2eHarness.waitText(device, "A  ·  10")

        LogicGateE2eHarness.clickText(device, LogicGateE2eHarness.DONE)
        assertTrue(
            "BusValueDialog did not close on Done",
            device.wait(Until.gone(By.text(BUS_DIALOG_TITLE)), LogicGateE2eHarness.SHORT_TIMEOUT_MS),
        )
        LogicGateE2eHarness.waitBoardDescContains(device, "a equals A")

        // Add a 1-bit output pin, then rename input and delete output via ComponentSheet.
        LogicGateE2eHarness.placeChipViaSheet(device, "OUT")
        LogicGateE2eHarness.waitBoardDescContains(device, "Outputs: o equals 0.")

        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.COMPONENT_SETTINGS_DESC)
        LogicGateE2eHarness.waitText(device, PINS_HEADING)
        val inputPinField =
            device.wait(
                Until.findObject(By.clazz(LogicGateE2eHarness.EDIT_TEXT_CLASS).text("a")),
                LogicGateE2eHarness.TIMEOUT_MS,
            )
        assertNotNull("input pin field 'a' never appeared in ComponentSheet", inputPinField)
        inputPinField!!.setText(RENAMED_PIN)

        LogicGateE2eHarness.clickDesc(device, DELETE_PIN_O_DESC)
        LogicGateE2eHarness.scrollSheetToText(device, LogicGateE2eHarness.DONE).click()
        device.wait(Until.gone(By.text(LogicGateE2eHarness.DONE)), LogicGateE2eHarness.SHORT_TIMEOUT_MS)

        LogicGateE2eHarness.waitBoardDescContains(device, "$RENAMED_PIN equals A")
        val finalDesc = LogicGateE2eHarness.boardDescription(device).orEmpty()
        assertFalse("deleted output pin 'o' still present in board semantics: $finalDesc", "Outputs:" in finalDesc)
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun deleteComponent_confirmDialogCancelAndConfirm() {
        val device = LogicGateE2eHarness.launchClean()
        LogicGateE2eHarness.switchToTab(device, LogicGateE2eHarness.SANDBOX_TAB)

        LogicGateE2eHarness.createSandboxComponent(device, dismissSettingsSheet = false)
        LogicGateE2eHarness.sortedEditTexts(device)[0].setText(COMP_TEMP)
        LogicGateE2eHarness.scrollSheetToText(device, LogicGateE2eHarness.DONE).click()
        device.wait(Until.gone(By.text(LogicGateE2eHarness.DONE)), LogicGateE2eHarness.SHORT_TIMEOUT_MS)
        device.pressBack()
        LogicGateE2eHarness.waitText(device, COMP_TEMP)

        // Re-opening an existing component opens the editor directly without auto-opening ComponentSheet.
        LogicGateE2eHarness.clickText(device, COMP_TEMP)
        LogicGateE2eHarness.waitTextContains(device, LogicGateE2eHarness.SANDBOX_STATUS)
        assertNull(
            "ComponentSheet should not auto-open when re-opening an existing component",
            device.findObject(By.text(LogicGateE2eHarness.DELETE_COMPONENT)),
        )

        // Cancel path: open delete dialog, dismiss via Back, confirm component is preserved.
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.COMPONENT_SETTINGS_DESC)
        LogicGateE2eHarness.scrollSheetToText(device, LogicGateE2eHarness.DELETE_COMPONENT).click()
        LogicGateE2eHarness.waitText(device, DELETE_TEMP_TITLE)
        LogicGateE2eHarness.waitText(device, DELETE_MESSAGE)

        device.pressBack()
        assertTrue(
            "delete confirmation dialog did not dismiss on Back (Cancel)",
            device.wait(Until.gone(By.text(DELETE_TEMP_TITLE)), LogicGateE2eHarness.SHORT_TIMEOUT_MS),
        )
        LogicGateE2eHarness.scrollSheetToText(device, LogicGateE2eHarness.DONE).click()
        device.wait(Until.gone(By.text(LogicGateE2eHarness.DONE)), LogicGateE2eHarness.SHORT_TIMEOUT_MS)
        LogicGateE2eHarness.waitText(device, COMP_TEMP)

        device.pressBack()
        LogicGateE2eHarness.waitText(device, COMP_TEMP)

        // Confirm path: re-open, open delete dialog, tap Delete -> removed from Sandbox list.
        LogicGateE2eHarness.clickText(device, COMP_TEMP)
        LogicGateE2eHarness.waitTextContains(device, LogicGateE2eHarness.SANDBOX_STATUS)
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.COMPONENT_SETTINGS_DESC)
        LogicGateE2eHarness.scrollSheetToText(device, LogicGateE2eHarness.DELETE_COMPONENT).click()
        LogicGateE2eHarness.waitText(device, DELETE_TEMP_TITLE)
        LogicGateE2eHarness.clickText(device, LogicGateE2eHarness.DELETE)

        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.SANDBOX_EMPTY)
        assertNull("deleted component still shown in Sandbox", device.findObject(By.text(COMP_TEMP)))
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun customComponent_appearsInLevelTrayAndCanBePlaced() {
        val device = LogicGateE2eHarness.launchClean()
        LogicGateE2eHarness.switchToTab(device, LogicGateE2eHarness.SANDBOX_TAB)

        LogicGateE2eHarness.createSandboxComponent(device, dismissSettingsSheet = false)
        LogicGateE2eHarness.sortedEditTexts(device)[0].setText(COMP_MINI_NAND)
        LogicGateE2eHarness.sortedEditTexts(device)[1].setText(GROUP_MY_PACK)
        LogicGateE2eHarness.scrollSheetToText(device, LogicGateE2eHarness.DONE).click()
        assertTrue(
            "ComponentSheet did not close on Done",
            LogicGateE2eHarness.waitGoneFresh(device, By.text(LogicGateE2eHarness.DONE)),
        )
        LogicGateE2eHarness.waitTextContains(device, LogicGateE2eHarness.SANDBOX_STATUS)

        // Add 1 input, 1 output, and 1 NAND gate so the component has 1 in · 1 out · 1 NAND.
        LogicGateE2eHarness.selectTrayTab(device, TRAY_PINS)
        LogicGateE2eHarness.placeChipViaSheet(device, "IN")
        LogicGateE2eHarness.placeChipViaSheet(device, "OUT")
        LogicGateE2eHarness.selectTrayTab(device, TRAY_BASICS)
        LogicGateE2eHarness.placeChipViaSheet(device, "NAND")
        LogicGateE2eHarness.waitCost(device, 1)

        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.BACK_DESC)
        LogicGateE2eHarness.waitText(device, COMP_MINI_NAND)
        LogicGateE2eHarness.waitText(device, MINI_NAND_SUMMARY)

        // Switch to Computer tab, open NOT, select custom group tab, inspect and place custom chip.
        LogicGateE2eHarness.switchToTab(device, LogicGateE2eHarness.COMPUTER_TAB)
        LogicGateE2eHarness.openNotLevel(device, dismissBrief = true)
        LogicGateE2eHarness.selectTrayTab(device, GROUP_MY_PACK)
        LogicGateE2eHarness.openChipInfoSheet(device, COMP_MINI_NAND)
        LogicGateE2eHarness.waitText(device, MINI_NAND_INFO)
        LogicGateE2eHarness.clickText(device, LogicGateE2eHarness.ADD_TO_BOARD)
        device.wait(Until.gone(By.text(LogicGateE2eHarness.ADD_TO_BOARD)), LogicGateE2eHarness.SHORT_TIMEOUT_MS)

        LogicGateE2eHarness.waitCost(device, 1, "placing custom 1-NAND component did not raise cost to 1")
        LogicGateE2eHarness.waitBoardDescContains(device, "1 gate")
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    private companion object {
        private const val COMP_INVERTER = "Inverter"
        private const val COMP_BUFFER = "Buffer"
        private const val COMP_TEMP = "Temp Chip"
        private const val COMP_MINI_NAND = "MiniNand"
        private const val GROUP_CUSTOM = "Custom Gates"
        private const val GROUP_MY_PACK = "My Pack"
        private const val TRAY_PINS = "Pins"
        private const val TRAY_BASICS = "Basics"
        private const val BUS_DIALOG_TITLE = "Set a"
        private const val INCREASE_VALUE_DESC = "Increase value"
        private const val DECREASE_VALUE_DESC = "Decrease value"
        private const val PINS_HEADING = "Pins"
        private const val RENAMED_PIN = "bus"
        private const val DELETE_PIN_O_DESC = "Delete pin o"
        private const val DELETE_TEMP_TITLE = "Delete Temp Chip?"
        private const val DELETE_MESSAGE = "Also removes copies in other components and levels."
        private const val MINI_NAND_SUMMARY = "1 in · 1 out · 1 NAND"
        private const val MINI_NAND_INFO = "Custom component in My Pack."
    }
}
