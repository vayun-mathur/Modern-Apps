package com.vayunmathur.launcher

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.launcher.ui.LauncherE2eHarness
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device journey into the settings page: long-press the workspace, open
 * "Home settings", verify real sections and grid controls, and navigate back.
 */
@RunWith(AndroidJUnit4::class)
class SettingsJourneyDeviceTest {
    @Before
    fun setUp() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = true)
        val apps = LauncherE2eHarness.discoverInstalledApps()
        val first = LauncherE2eHarness.pickSystemApp(apps)
        runBlocking {
            LauncherE2eHarness.repo().upsert(first.toDesktopEntity(screen = 0, cellX = 0, cellY = 0))
        }
    }

    @After
    fun tearDown() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = false)
    }

    @Test
    fun longPressOpensSettingsAndGridRowIsThere() {
        val device = LauncherE2eHarness.device()
        val first = LauncherE2eHarness.pickSystemApp(LauncherE2eHarness.discoverInstalledApps())
        LauncherE2eHarness.launchHome(device, waitForLabel = first.label)

        assertTrue(
            "workspace options never appeared",
            LauncherE2eHarness.openWorkspaceOptions(device),
        )
        val settingsEntry = LauncherE2eHarness.waitText(device, "Home settings")
        assertNotNull("Home settings option missing from workspace popup", settingsEntry)
        settingsEntry!!.click()

        assertNotNull(
            "Home settings top bar title never appeared",
            LauncherE2eHarness.waitText(device, "Home settings"),
        )
        assertNotNull(
            "Grid section never appeared",
            LauncherE2eHarness.waitText(device, "Grid"),
        )
        assertNotNull(
            "Columns choice row never appeared",
            LauncherE2eHarness.waitText(device, "Columns"),
        )
        assertNotNull(
            "Rows choice row never appeared",
            LauncherE2eHarness.waitText(device, "Rows"),
        )
        assertNotNull(
            "Favorites row choice never appeared",
            LauncherE2eHarness.waitText(device, "Favorites row"),
        )
        assertNotNull(
            "Icons section never appeared",
            LauncherE2eHarness.scrollToText(device, "Icons"),
        )
        assertNotNull(
            "Apps list settings section never appeared",
            LauncherE2eHarness.scrollToText(device, "Apps list settings"),
        )

        // Back returns to the workspace.
        device.pressBack()
        assertNotNull(
            "workspace never returned after leaving Home settings",
            LauncherE2eHarness.waitText(device, first.label),
        )
        assertEquals(LauncherE2eHarness.pkg(), device.currentPackageName)
        assertTrue(device.findObject(By.text("Columns")) == null)
    }
}
