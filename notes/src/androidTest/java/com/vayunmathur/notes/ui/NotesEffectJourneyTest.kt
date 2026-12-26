package com.vayunmathur.notes.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect journeys for notes: a body edit persists after reopen, and tags filter,
 * rename, and delete (preserving the underlying notes).
 */
@RunWith(AndroidJUnit4::class)
class NotesEffectJourneyTest {

    @Test
    fun editBody_reopen_persists() {
        val device = launchList()
        createNote(device, BODY_TITLE, body = ORIGINAL_BODY)
        device.findObject(By.text(BODY_TITLE))!!.click()
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("note editor fields never appeared on reopen", fields)
        assertTrue("note editor needs title and body fields", fields!!.size > 1)
        fields[1].click()
        fields[1].setText(EDITED_BODY)
        Thread.sleep(SAVE_SETTLE_MS)
        device.pressBack()
        assertTrue(
            "edited note is not listed after the edit",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(BODY_TITLE)) != null },
        )
        // Reopen: the edited body, not the original, is what was saved.
        device.findObject(By.text(BODY_TITLE))!!.click()
        assertTrue(
            "edited body did not persist after reopening the note",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObjects(By.clazz(EDIT_TEXT_CLASS)).any { (it.text ?: "") == EDITED_BODY }
            },
        )
    }

    @Test
    fun tagFilter_showsOnlyTagged_tagRenameAndDelete_keepNote() {
        val device = launchList()
        createNote(device, TAGGED_TITLE, body = "tagged body", tag = ORIGINAL_TAG)
        createNote(device, UNTAGGED_TITLE, body = "untagged body")

        // Filter by the tag: only the tagged note stays.
        val chip = device.wait(Until.findObject(By.text(ORIGINAL_TAG)), CONTENT_TIMEOUT_MS)
        assertNotNull("tag filter chip never appeared in the notes list", chip)
        chip!!.click()
        assertTrue(
            "tagged note never appeared under its tag filter",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(TAGGED_TITLE)) != null },
        )
        assertTrue(
            "untagged note is still listed; the tag filter did not filter",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(UNTAGGED_TITLE)) == null },
        )

        // Rename the tag via its long-press menu; the filter follows the new name.
        val chipAgain = device.findObject(By.text(ORIGINAL_TAG))
        assertNotNull("tag chip vanished while filtered", chipAgain)
        chipAgain!!.longClick()
        val renameItem = device.wait(Until.findObject(By.text(RENAME_ITEM)), CONTENT_TIMEOUT_MS)
        assertNotNull("tag rename menu item never appeared", renameItem)
        renameItem!!.click()
        assertNotNull(
            "rename-tag dialog never opened",
            device.wait(Until.findObject(By.text(RENAME_TAG_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("rename field never appeared", fields)
        fields!![0].click()
        fields[0].setText(RENAMED_TAG)
        device.wait(Until.findObject(By.text(RENAME_ITEM)), SHORT_TIMEOUT_MS)?.click()
            ?: device.findObjects(By.text(RENAME_ITEM)).firstOrNull()?.click()
        assertTrue(
            "renamed tag chip never appeared in the filter row",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(RENAMED_TAG)) != null },
        )
        assertTrue(
            "tagged note missing under the renamed tag",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(TAGGED_TITLE)) != null },
        )
        assertTrue(
            "untagged note appeared under the renamed tag filter",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(UNTAGGED_TITLE)) == null },
        )

        // Delete the renamed tag via long-press -> Delete -> Cancel keeps tag; Confirm removes tag and keeps note.
        val renamedChip = device.findObject(By.text(RENAMED_TAG))
        assertNotNull("renamed tag chip missing", renamedChip)
        renamedChip!!.longClick()
        val deleteItem = device.wait(Until.findObject(By.text(DELETE_ITEM)), CONTENT_TIMEOUT_MS)
        assertNotNull("tag delete menu item never appeared", deleteItem)
        deleteItem!!.click()
        assertNotNull(
            "delete-tag dialog never opened",
            device.wait(Until.findObject(By.text("Delete tag \"$RENAMED_TAG\"?")), CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.text(CANCEL_ITEM)), SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "cancelling tag delete must keep the tag chip",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(RENAMED_TAG)) != null },
        )

        device.findObject(By.text(RENAMED_TAG))!!.longClick()
        device.wait(Until.findObject(By.text(DELETE_ITEM)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "delete-tag dialog did not reopen",
            device.wait(Until.findObject(By.text("Delete tag \"$RENAMED_TAG\"?")), CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.text(DELETE_ITEM)), SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "deleted tag chip must disappear",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(RENAMED_TAG)) == null },
        )
        assertTrue(
            "note must be kept after deleting its tag",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(TAGGED_TITLE)) != null },
        )
    }

    private fun launchList(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "notes list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(SEARCH_PLACEHOLDER)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
        return device
    }

    private fun createNote(device: UiDevice, title: String, body: String, tag: String? = null) {
        val add = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.desc(ADD_DESCRIPTION))),
            CONTENT_TIMEOUT_MS,
        )
        assertNotNull("add button never appeared", add)
        add!!.click()
        assertNotNull(
            "note editor never opened",
            device.wait(Until.findObject(By.text(EDITOR_TITLE_HINT)), CONTENT_TIMEOUT_MS),
        )
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("editor fields never appeared", fields)
        fields!![0].click()
        fields[0].setText(title)
        if (fields.size > 1) {
            fields[1].click()
            fields[1].setText(body)
        }
        if (tag != null) addTag(device, tag)
        Thread.sleep(SAVE_SETTLE_MS)
        device.pressBack()
        assertTrue(
            "created note is not listed",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(title)) != null },
        )
    }

    /** Types [tag] into the editor's Add-tag field and commits it with the IME Done action. */
    private fun addTag(device: UiDevice, tag: String) {
        val tagField = device.wait(Until.findObject(By.text(ADD_TAG_HINT)), CONTENT_TIMEOUT_MS)
            ?: device.findObjects(By.clazz(EDIT_TEXT_CLASS)).lastOrNull()
        assertNotNull("add-tag field never appeared in the note editor", tagField)
        tagField!!.click()
        tagField.setText(tag)
        device.pressEnter()
        assertTrue(
            "tag $tag was not added to the note",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(tag)) != null },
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

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private const val SAVE_SETTLE_MS = 1_000L
        private const val SEARCH_PLACEHOLDER = "Search"
        private const val EDITOR_TITLE_HINT = "Title"
        private const val ADD_DESCRIPTION = "Add"
        private const val ADD_TAG_HINT = "Add tag"
        private const val RENAME_TAG_TITLE = "Rename tag"
        private const val RENAME_ITEM = "Rename"
        private const val DELETE_ITEM = "Delete"
        private const val CANCEL_ITEM = "Cancel"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val BODY_TITLE = "Journey Body Note"
        private const val ORIGINAL_BODY = "original body text"
        private const val EDITED_BODY = "edited body persists"
        private const val TAGGED_TITLE = "Journey Tagged Note"
        private const val UNTAGGED_TITLE = "Journey Untagged Note"
        private const val ORIGINAL_TAG = "journeytag"
        private const val RENAMED_TAG = "renamedtag"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
