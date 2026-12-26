package com.vayunmathur.code.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Code browse and external-intent entry journeys: verifies all-files permission grant clears
 * `AppPermissionsGate`, `Route.Loading` resolves cleanly to `Route.Editor`, and `ACTION_VIEW`
 * file intents open directly into a tab.
 */
@RunWith(AndroidJUnit4::class)
class CodeBrowseTest {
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
    fun launch_grantsAllFiles_showsEditorEmptyStateAndChrome() {
        harness.launch(expectedReadyText = "No file open")

        harness.waitText("Open a folder or file.")
        harness.waitText("Open folder")
        harness.waitText("Open file")
        harness.waitDesc("Menu")
        harness.waitDesc("Search")
        harness.waitDesc("Settings")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun launch_externalViewIntent_opensFileInEditorTab() {
        val dir =
            harness.seedWorkspace(
                files = mapOf("External.kt" to "fun externalEntry() = 42\n"),
                openFolderInPrefs = false,
            )
        val externalFile = File(dir, "External.kt")

        harness.launchViewIntent(externalFile, expectedReadyText = "External.kt")

        val editor = harness.editorField()
        assertTrue(
            "expected external file content in editor, got '${editor.text}'",
            editor.text.orEmpty().contains("externalEntry"),
        )
        harness.waitText("Kotlin")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
