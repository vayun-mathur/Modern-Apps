package com.vayunmathur.files.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Search E2E tests for `:files`:
 * - No-match query shows `No results for “<query>”` (not empty-folder "Nothing here")
 * - Recursive multi-token search finds nested files with parent folder subtitles
 * - Clearing the query and closing search restores the full directory listing & chrome
 */
@RunWith(AndroidJUnit4::class)
class FilesSearchTest {
    private lateinit var harness: FilesE2eHarness

    @Before
    fun setUp() {
        harness = FilesE2eHarness()
        harness.grantAllPermissions()
        harness.resetPrefs(hasPromptedNotifications = true)
        harness.prepareSandbox()
    }

    @After
    fun tearDown() {
        harness.cleanupAll()
    }

    @Test
    fun searchNoMatch_showsNoResultsMessage() {
        harness.writeDeterministicFile(harness.sandboxDir, "existing_doc.txt", "hello")
        harness.openSandbox()
        harness.waitItem("existing_doc.txt")

        harness.waitDesc(FilesE2eHarness.SEARCH_DESC).click()
        harness.waitDesc(FilesE2eHarness.CLOSE_SEARCH_DESC)
        harness.setEditText(NO_MATCH_QUERY)

        harness.waitText(NO_RESULTS_TEXT)
        assertNull(
            "no-match search should show '$NO_RESULTS_TEXT', not '${FilesE2eHarness.EMPTY_FOLDER_STATE}'",
            harness.device.findObject(By.text(FilesE2eHarness.EMPTY_FOLDER_STATE)),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun searchRecursive_tokenizedMatchClearAndClose_restoresListing() {
        val nested = File(harness.sandboxDir, "NestedDocs").apply { mkdirs() }
        harness.writeDeterministicFile(harness.sandboxDir, "top_readme.txt", "top")
        harness.writeDeterministicFile(nested, "quarterly_budget_report.txt", "numbers")

        harness.openSandbox()
        harness.waitItem("top_readme.txt")
        harness.waitItem("NestedDocs")

        // Open search and run a multi-token recursive query matching only the nested file.
        harness.waitDesc(FilesE2eHarness.SEARCH_DESC).click()
        harness.waitDesc(FilesE2eHarness.CLOSE_SEARCH_DESC)
        harness.setEditText("budget report")

        harness.waitItem("quarterly_budget_report.txt")
        harness.waitTextContains("NestedDocs")
        assertNull(
            "non-matching top-level file must be filtered out",
            harness.device.wait(
                Until.findObject(harness.itemSelector("top_readme.txt")),
                FilesE2eHarness.SHORT_WAIT_MS,
            ),
        )

        // Clear the search query via the inline clear icon, then close search.
        harness.waitDesc(FilesE2eHarness.CLOSE_DESC).click()
        harness.waitItem("top_readme.txt")

        harness.waitDesc(FilesE2eHarness.CLOSE_SEARCH_DESC).click()
        harness.waitDescGone(FilesE2eHarness.CLOSE_SEARCH_DESC)
        harness.waitDesc(FilesE2eHarness.MORE_DESC)
        harness.waitItem("top_readme.txt")
        harness.waitItem("NestedDocs")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val NO_MATCH_QUERY = "zzz_no_such_file_123"
        private const val NO_RESULTS_TEXT = "No results for \u201C$NO_MATCH_QUERY\u201D"
    }
}
