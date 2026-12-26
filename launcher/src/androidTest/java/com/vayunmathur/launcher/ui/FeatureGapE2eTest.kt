package com.vayunmathur.launcher.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E (UiAutomator polling).
 *
 * Verifies real end-to-end interactions across the app drawer, widget picker,
 * and workspace item long-press menu (App info + Uninstall dialog Cancel).
 * Note: in `:launcher`, long-pressing a drawer tile initiates drag-to-home
 * (`itemId = null`), whereas `ItemMenuContent` (App info / Uninstall) belongs
 * to workspace items (`itemId != null`).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    private lateinit var systemApp: InstalledLaunchableApp
    private lateinit var removableApp: InstalledLaunchableApp

    @Before
    fun setUp() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = true)
        val apps = LauncherE2eHarness.discoverInstalledApps()
        systemApp = LauncherE2eHarness.pickSystemApp(apps)
        removableApp = LauncherE2eHarness.pickRemovableApp(apps)
        runBlocking {
            val r = LauncherE2eHarness.repo()
            r.upsert(systemApp.toDesktopEntity(screen = 0, cellX = 0, cellY = 0))
            r.upsert(removableApp.toDesktopEntity(screen = 0, cellX = 1, cellY = 0))
        }
    }

    @After
    fun tearDown() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = false)
    }

    @Test
    fun launchAppFromDrawer_widgetPicker_workspaceItemLongPressMenu() {
        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = systemApp.label)

        // 1. Open drawer, filter to the discovered system app, and launch it.
        assertTrue("app drawer did not open", LauncherE2eHarness.openDrawerBySwipe(device))
        val prefix =
            if (systemApp.label.length >= 4) {
                systemApp.label.substring(0, 3)
            } else {
                systemApp.label
            }
        assertTrue(LauncherE2eHarness.setSearchQuery(device, prefix))
        val appTile = LauncherE2eHarness.waitText(device, systemApp.label)
        assertNotNull("expected '${systemApp.label}' in drawer", appTile)
        appTile!!.click()
        assertTrue(
            "expected '${systemApp.label}' (${systemApp.componentName.packageName}) to launch",
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                device.currentPackageName == systemApp.componentName.packageName ||
                    device.currentPackageName != LauncherE2eHarness.pkg()
            },
        )
        device.pressBack()
        SystemClock.sleep(500L)

        // Return deterministically to :launcher (never rely on HOME key when not default home).
        LauncherE2eHarness.launchHome(device, waitForLabel = systemApp.label)

        // 2. Widget picker: long-press empty workspace -> Widgets, verify heading + search + empty state.
        assertTrue("workspace options did not open", LauncherE2eHarness.openWorkspaceOptions(device))
        val widgetsEntry = LauncherE2eHarness.waitText(device, "Widgets")
        assertNotNull("Widgets option missing from workspace popup", widgetsEntry)
        widgetsEntry!!.click()
        assertNotNull(
            "Widgets sheet heading never appeared",
            LauncherE2eHarness.waitText(device, "Widgets"),
        )
        assertNotNull(
            "Widgets search pill never appeared",
            LauncherE2eHarness.findSearchEditText(device),
        )
        assertTrue(
            "failed to query widget picker",
            LauncherE2eHarness.setSearchQuery(device, "zzz-no-such-widget"),
        )
        assertNotNull(
            "widget picker empty state did not appear",
            LauncherE2eHarness.waitText(device, "No matching widgets"),
        )
        device.pressBack()
        assertTrue(
            "widget picker did not close on Back",
            LauncherE2eHarness.waitTextGone(device, "No matching widgets"),
        )

        // 3. Workspace item long-press menu on removable app -> Uninstall -> Cancel dialog.
        val removableIcon = LauncherE2eHarness.waitText(device, removableApp.label)
        assertNotNull("removable workspace icon '${removableApp.label}' missing", removableIcon)
        LauncherE2eHarness.longPressObject(device, removableIcon!!)
        assertNotNull("App info row missing from item menu", LauncherE2eHarness.waitText(device, "App info"))
        val uninstallRow = LauncherE2eHarness.waitText(device, "Uninstall")
        assertNotNull("Uninstall row missing for removable app", uninstallRow)
        uninstallRow!!.click()

        assertNotNull(
            "Uninstall confirmation dialog title missing",
            LauncherE2eHarness.waitText(device, "Uninstall ${removableApp.label}?"),
        )
        assertNotNull(
            "Uninstall confirmation dialog message missing",
            LauncherE2eHarness.waitText(device, "Remove this app and its data."),
        )
        val cancelButton = LauncherE2eHarness.waitText(device, "Cancel")
        assertNotNull("Cancel button missing from Uninstall dialog", cancelButton)
        cancelButton!!.click()
        assertTrue(
            "Uninstall dialog did not dismiss on Cancel",
            LauncherE2eHarness.waitTextGone(device, "Remove this app and its data."),
        )

        // 4. Workspace item long-press menu on system app -> App info opens system details.
        val systemIcon = LauncherE2eHarness.waitText(device, systemApp.label)
        assertNotNull("system workspace icon '${systemApp.label}' missing", systemIcon)
        LauncherE2eHarness.longPressObject(device, systemIcon!!)
        val appInfoRow = LauncherE2eHarness.waitText(device, "App info")
        assertNotNull("App info row missing for system app", appInfoRow)
        assertTrue("system app must not offer Uninstall", !device.hasObject(By.text("Uninstall")))
        appInfoRow!!.click()
        assertTrue(
            "App info did not open system app details",
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                device.currentPackageName != LauncherE2eHarness.pkg()
            },
        )
        device.pressBack()
        SystemClock.sleep(500L)
        LauncherE2eHarness.launchHome(device, waitForLabel = systemApp.label)
        assertEquals(LauncherE2eHarness.pkg(), device.currentPackageName)
    }
}
