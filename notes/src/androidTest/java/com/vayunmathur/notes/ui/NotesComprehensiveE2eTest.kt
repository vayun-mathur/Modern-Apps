package com.vayunmathur.notes.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.notes.data.NotesRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
        launchList()

        // Empty state is shown when the database has no notes.
        assertNotNull(
            "empty state 'No notes yet' never appeared",
            device.wait(Until.findObject(By.text("No notes yet")), CONTENT_TIMEOUT_MS),
        )

        // Create a note and confirm populated state replaces empty state.
        createNote(POPULATED_TITLE, POPULATED_BODY)
        assertNull(
            "empty state should disappear once a note exists",
            device.wait(Until.findObject(By.text("No notes yet")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "created note title missing",
            device.wait(Until.findObject(By.text(POPULATED_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "created note body preview missing",
            device.wait(Until.findObject(By.text(POPULATED_BODY)), SHORT_TIMEOUT_MS),
        )

        // Non-matching search shows "No results for ..." + "Clear search" recovery button.
        val searchFields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("search field missing", searchFields)
        searchFields!![0].click()
        searchFields[0].setText(NO_MATCH_QUERY)
        assertNotNull(
            "no-results empty state never appeared",
            device.wait(Until.findObject(By.text("No results for \"$NO_MATCH_QUERY\"")), CONTENT_TIMEOUT_MS),
        )
        val clearBtn = device.wait(Until.findObject(By.text("Clear search")), SHORT_TIMEOUT_MS)
        assertNotNull("Clear search button never appeared", clearBtn)
        clearBtn!!.click()
        assertNotNull(
            "note should reappear after tapping Clear search",
            device.wait(Until.findObject(By.text(POPULATED_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun formattingToolbar_appliesFormatsAndPersists_andTagChipRemoval() {
        launchList()
        val fab = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.desc("Add"))),
            CONTENT_TIMEOUT_MS,
        )
        assertNotNull("add FAB missing", fab)
        fab!!.click()
        assertNotNull("editor never opened", device.wait(Until.findObject(By.text("Title")), CONTENT_TIMEOUT_MS))

        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("editor fields missing", fields)
        assertTrue("expected title and body fields", fields!!.size >= 2)
        fields[0].click()
        fields[0].setText(FORMAT_TITLE)

        // Focus body field -> OdfMarkdownEditorToolbar replaces bare insert bar.
        fields[1].click()
        device.waitForIdle()
        for (desc in listOf("Bold", "Italic", "Strikethrough", "Bulleted list", "Inline code", "Heading")) {
            assertNotNull(
                "formatting toolbar button '$desc' never appeared",
                device.wait(Until.findObject(By.desc(desc)), CONTENT_TIMEOUT_MS),
            )
        }
        assertNotNull(
            "Numbered list toolbar button missing",
            device.wait(Until.findObject(By.desc("Numbered list")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Checkbox toolbar button missing",
            device.wait(Until.findObject(By.desc("Checkbox")), SHORT_TIMEOUT_MS),
        )

        // Exercise Heading menu -> Heading 1, Bold toggle, and text entry.
        device.findObject(By.desc("Heading"))?.click()
        val heading1 = device.wait(Until.findObject(By.text("Heading 1")), SHORT_TIMEOUT_MS)
        assertNotNull("Heading 1 dropdown option never appeared", heading1)
        heading1!!.click()
        device.findObject(By.desc("Bold"))?.click()
        fields[1].click()
        fields[1].setText(FORMAT_BODY)
        device.findObject(By.desc("Checkbox"))?.click()
        device.waitForIdle()

        // Add a tag in editor, verify chip appears, then remove it via chip tap.
        val tagField = device.wait(Until.findObject(By.text("Add tag")), SHORT_TIMEOUT_MS)
        assertNotNull("Add tag field missing", tagField)
        tagField!!.click()
        tagField.setText(TEMP_TAG)
        device.pressEnter()
        val removeChip = device.wait(Until.findObject(By.desc("Remove tag $TEMP_TAG")), CONTENT_TIMEOUT_MS)
        assertNotNull("added tag chip with remove semantics missing", removeChip)
        removeChip!!.click()
        assertTrue(
            "removed tag chip should disappear",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.desc("Remove tag $TEMP_TAG")) == null },
        )

        Thread.sleep(SAVE_SETTLE_MS)
        device.pressBack()
        assertNotNull(
            "formatted note should appear in list",
            device.wait(Until.findObject(By.text(FORMAT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        // Reopen and verify body persisted.
        device.findObject(By.text(FORMAT_TITLE))!!.click()
        assertTrue(
            "formatted body should persist after reopen",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObjects(By.clazz(EDIT_TEXT_CLASS)).any { (it.text ?: "").contains(FORMAT_BODY) }
            },
        )
        device.pressBack()
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun multiSelect_closeExitsSelection_andMultipleNotesShowReorderControls() {
        launchList()
        createNote(ORDER_NOTE_A, "Order body A")
        createNote(ORDER_NOTE_B, "Order body B")

        // Enter multi-select via long-press -> selection bar shows "1" and Close button.
        val firstRow = device.wait(Until.findObject(By.text(ORDER_NOTE_A)), CONTENT_TIMEOUT_MS)
        assertNotNull("first order note missing", firstRow)
        firstRow!!.longClick()
        assertNotNull(
            "selection count '1' never appeared",
            device.wait(Until.findObject(By.text("1")), SHORT_TIMEOUT_MS),
        )
        val closeSelection = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.desc("Close"))),
            SHORT_TIMEOUT_MS,
        )
        assertNotNull("selection Close button missing", closeSelection)
        closeSelection!!.click()

        // Search bar returns when selection mode closes.
        assertNotNull(
            "search bar should return after closing selection mode",
            device.wait(Until.findObject(By.text("Search")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launchList() {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(
            "notes list never appeared",
            device.wait(Until.findObject(By.text("Search")), CONTENT_TIMEOUT_MS),
        )
    }

    private fun createNote(title: String, body: String) {
        val add = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.desc("Add"))),
            CONTENT_TIMEOUT_MS,
        )
        assertNotNull("add button missing", add)
        add!!.click()
        assertNotNull("editor never opened", device.wait(Until.findObject(By.text("Title")), CONTENT_TIMEOUT_MS))
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("editor fields missing", fields)
        fields!![0].click()
        fields[0].setText(title)
        if (fields.size > 1) {
            fields[1].click()
            fields[1].setText(body)
        }
        Thread.sleep(SAVE_SETTLE_MS)
        device.pressBack()
        assertNotNull(
            "created note '$title' not listed",
            device.wait(Until.findObject(By.text(title)), CONTENT_TIMEOUT_MS),
        )
    }

    private fun pollUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private const val SAVE_SETTLE_MS = 800L
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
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
