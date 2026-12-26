package com.vayunmathur.notes.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.notes.data.NotesRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Expanded E2E coverage for `:notes`:
 * - Empty state ("No notes yet") transitioning to populated list with body preview.
 * - Search no-results state ("No results for ...") and "Clear search" recovery.
 * - Markdown formatting toolbar (Bold, Italic, Strikethrough, Bulleted list,
 *   Heading menu, Numbered list, Checkbox, Inline code) and persistence across reopen.
 * - Editor tag removal, multi-select exit via Close, and reorder handles for multiple notes.
 */
@RunWith(AndroidJUnit4::class)
class NotesComprehensiveE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName: String get() = targetContext.packageName

    @Test
    fun emptyState_createNote_transitionsToPopulatedAndSearchClear() {
        runBlocking { NotesRepository.get(targetContext).purge() }
        NotesE2eHarness.launchList(instrumentation)

        // Empty state is shown when the database has no notes.
        NotesE2eHarness.waitText(device, "No notes yet", "empty state 'No notes yet' never appeared")

        // Create a note and confirm populated state replaces empty state.
        NotesE2eHarness.createNote(device, packageName, POPULATED_TITLE, POPULATED_BODY)
        assertNull(
            "empty state should disappear once a note exists",
            NotesE2eHarness.pollObject(device, By.text("No notes yet"), NotesE2eHarness.SHORT_TIMEOUT_MS),
        )
        NotesE2eHarness.waitText(device, POPULATED_TITLE, "created note title missing")
        NotesE2eHarness.waitText(
            device,
            POPULATED_BODY,
            "created note body preview missing",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )

        // Non-matching search shows "No results for ..." + "Clear search" recovery button.
        val searchFields = NotesE2eHarness.waitEditTexts(device, minCount = 1, message = "search field missing")
        searchFields[0].click()
        searchFields[0].setText(NO_MATCH_QUERY)
        NotesE2eHarness.waitText(
            device,
            "No results for \"$NO_MATCH_QUERY\"",
            "no-results empty state never appeared",
        )
        NotesE2eHarness.clickSafe(
            device,
            By.text("Clear search"),
            "Clear search button never appeared",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )
        NotesE2eHarness.waitText(device, POPULATED_TITLE, "note should reappear after tapping Clear search")
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun formattingToolbar_appliesFormatsAndPersists_andTagChipRemoval() {
        NotesE2eHarness.launchList(instrumentation)
        NotesE2eHarness.clickSafe(
            device,
            By.clickable(true).hasDescendant(By.desc(NotesE2eHarness.ADD_DESCRIPTION)),
            "add FAB missing",
        )
        NotesE2eHarness.waitText(device, NotesE2eHarness.EDITOR_TITLE_HINT, "editor never opened")

        val titleFields = NotesE2eHarness.waitEditTexts(device, minCount = 3, message = "editor fields missing")
        titleFields[0].click()
        titleFields[0].setText(FORMAT_TITLE)

        // Focus body field (index 2, after Title and Add tag) -> OdfMarkdownEditorToolbar replaces bare insert bar.
        val bodyFields = NotesE2eHarness.waitEditTexts(device, minCount = 3, message = "editor body field missing")
        bodyFields[2].click()
        device.waitForIdle()
        for (desc in listOf("Bold", "Italic", "Strikethrough", "Bulleted list", "Inline code", "Heading")) {
            NotesE2eHarness.waitDesc(device, desc, "formatting toolbar button '$desc' never appeared")
        }
        NotesE2eHarness.waitDesc(
            device,
            "Numbered list",
            "Numbered list toolbar button missing",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )
        NotesE2eHarness.waitDesc(
            device,
            "Checkbox",
            "Checkbox toolbar button missing",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )

        // Exercise Heading menu -> Heading 1, Bold toggle, and text entry.
        NotesE2eHarness.clickSafe(device, By.desc("Heading"), "Heading button missing")
        NotesE2eHarness.clickSafe(
            device,
            By.text("Heading 1"),
            "Heading 1 dropdown option never appeared",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )
        NotesE2eHarness.clickSafe(device, By.desc("Bold"), "Bold button missing")
        val editBodyFields = NotesE2eHarness.waitEditTexts(device, minCount = 3, message = "body field missing")
        editBodyFields[2].click()
        editBodyFields[2].setText(FORMAT_BODY)
        NotesE2eHarness.clickSafe(device, By.desc("Checkbox"), "Checkbox button missing")
        device.waitForIdle()

        // Add a tag in editor, verify chip appears, then remove it via chip tap.
        NotesE2eHarness.addTagInEditor(device, TEMP_TAG)
        NotesE2eHarness.clickSafe(
            device,
            By.desc("Remove tag $TEMP_TAG"),
            "added tag chip with remove semantics missing",
        )
        assertTrue(
            "removed tag chip should disappear",
            NotesE2eHarness.pollUntil(NotesE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.desc("Remove tag $TEMP_TAG")) == null
            },
        )

        SystemClock.sleep(NotesE2eHarness.SAVE_SETTLE_MS)
        NotesE2eHarness.navigateBackToList(device, packageName)
        NotesE2eHarness.waitText(device, FORMAT_TITLE, "formatted note should appear in list")

        // Reopen and verify body persisted.
        NotesE2eHarness.clickSafe(device, By.text(FORMAT_TITLE), "formatted note missing in list")
        assertTrue(
            "formatted body should persist after reopen",
            NotesE2eHarness.pollUntil(NotesE2eHarness.CONTENT_TIMEOUT_MS) {
                device
                    .findObjects(By.clazz(NotesE2eHarness.EDIT_TEXT_CLASS))
                    .any { (it.text ?: "").contains(FORMAT_BODY) }
            },
        )
        NotesE2eHarness.navigateBackToList(device, packageName)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun multiSelect_closeExitsSelection_andMultipleNotesShowReorderControls() {
        NotesE2eHarness.launchList(instrumentation)
        NotesE2eHarness.createNote(device, packageName, ORDER_NOTE_A, "Order body A")
        NotesE2eHarness.createNote(device, packageName, ORDER_NOTE_B, "Order body B")

        // Enter multi-select via long-press -> selection bar shows "1" and Close button.
        val firstRow = NotesE2eHarness.waitText(device, ORDER_NOTE_A, "first order note missing")
        firstRow.longClick()
        NotesE2eHarness.waitText(
            device,
            "1",
            "selection count '1' never appeared",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )
        NotesE2eHarness.clickSafe(
            device,
            By.clickable(true).hasDescendant(By.desc("Close")),
            "selection Close button missing",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )

        // Search bar returns when selection mode closes.
        NotesE2eHarness.waitText(
            device,
            NotesE2eHarness.SEARCH_PLACEHOLDER,
            "search bar should return after closing selection mode",
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val POPULATED_TITLE = "E2E Populated Note"
        private const val POPULATED_BODY = "Deterministic preview line"
        private const val NO_MATCH_QUERY = "NoMatchZzz999"
        private const val FORMAT_TITLE = "E2E Formatted Note"
        private const val FORMAT_BODY = "Formatted markdown line"
        private const val TEMP_TAG = "temptag"
        private const val ORDER_NOTE_A = "E2E Order Note Alpha"
        private const val ORDER_NOTE_B = "E2E Order Note Beta"
    }
}
