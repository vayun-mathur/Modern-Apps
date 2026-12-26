package com.vayunmathur.code.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full E2E startup and `FolderBrowserPage` drill-down journey: grants permissions, clears
 * `AppPermissionsGate` and `Route.Loading`, browses into a deterministic workspace and nested
 * subdirectory, navigates back via the `..` (`Parent folder`) row, opens the workspace folder,
 * and confirms the Explorer tree populates.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    private lateinit var harness: CodeE2eHarness

    @Before
    fun setUp() {
        harness = CodeE2eHarness()
        harness.resetState()
    }

    @After
    fun tearDown() {
        harness.cleanup()
    }

    @Test
    fun launch_grantsPermissions_showsEditor() {
        harness.launch(expectedReadyText = "No file open")
        harness.waitText("Open folder")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun folderBrowser_drillDownParentAndOpenFolder_populatesExplorer() {
        harness.seedWorkspace(
            files =
                mapOf(
                    "Main.kt" to "fun main() = Unit\n",
                    "sub/Nested.kt" to "val nested = 1\n",
                ),
            openFolderInPrefs = false,
        )

        harness.launch(expectedReadyText = "No file open")
        harness.clickText("Open folder")
        harness.waitText("Open this folder")

        // Drill into deterministic workspace folder and nested child, then back up via Parent folder.
        harness.scrollToText(CodeE2eHarness.WORKSPACE_NAME).click()
        harness.waitTextContains(CodeE2eHarness.WORKSPACE_NAME)
        harness.waitText("sub").click()
        harness.waitTextContains("${CodeE2eHarness.WORKSPACE_NAME}/sub")

        // Navigate up one level using the Parent folder ("..") row.
        harness.clickDesc("Parent folder")
        harness.waitText("sub")

        // Open the workspace folder and verify FileTreePane populates.
        harness.clickText("Open this folder")
        harness.waitText("No file open")

        harness.openDrawer()
        harness.waitText(CodeE2eHarness.WORKSPACE_NAME)
        harness.waitText("sub")
        harness.waitText("Main.kt")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
