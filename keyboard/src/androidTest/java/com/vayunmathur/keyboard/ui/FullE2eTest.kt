package com.vayunmathur.keyboard.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full E2E smoke test: grants requested permissions, launches onto the setup screen,
 * verifies no permission gate blocks entry, and confirms the core setup/settings chrome
 * renders without crashing.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {

    @Before
    fun setUp() {
        KeyboardE2eHarness.resetDefaults()
    }

    @Test
    fun launch_grantsPermissions_showsSetupScreen() {
        val device = KeyboardE2eHarness.device()
        val packageName = KeyboardE2eHarness.packageName()

        KeyboardE2eHarness.launch(device)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(
                Until.findObject(By.text(KeyboardE2eHarness.PERMISSION_GATE_TITLE)),
                KeyboardE2eHarness.GATE_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "app bar title missing",
            KeyboardE2eHarness.waitFor(device, By.text("Keyboard")),
        )
        assertNotNull(
            "enabled status row missing",
            KeyboardE2eHarness.waitFor(device, By.text("Enabled in system settings")),
        )
        assertNotNull(
            "selected status row missing",
            KeyboardE2eHarness.waitFor(device, By.text("Selected as active keyboard")),
        )
        assertNotNull(
            "Enable keyboard button missing",
            KeyboardE2eHarness.waitFor(device, By.text("Enable keyboard")),
        )
        assertNotNull(
            "Choose keyboard button missing",
            KeyboardE2eHarness.waitFor(device, By.text("Choose keyboard")),
        )
        assertNotNull(
            "Keyboard languages button missing",
            KeyboardE2eHarness.waitFor(device, By.text("Keyboard languages")),
        )
        assertNotNull(
            "Settings section heading missing",
            KeyboardE2eHarness.scrollToText(device, "Settings"),
        )
        assertEquals(packageName, device.currentPackageName)
    }
}
