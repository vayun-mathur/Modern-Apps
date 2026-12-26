package com.vayunmathur.notes.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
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
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val packageName = instrumentation.targetContext.packageName
        val device = NotesE2eHarness.launchList(instrumentation)
        NotesE2eHarness.createNote(device, packageName, BODY_TITLE, body = ORIGINAL_BODY)

        NotesE2eHarness.clickSafe(device, By.text(BODY_TITLE), "created note missing in list")
        val fields =
            NotesE2eHarness.waitEditTexts(
                device,
                minCount = 3,
                message = "note editor fields never appeared on reopen",
            )
        fields[2].click()
        fields[2].setText(EDITED_BODY)
        SystemClock.sleep(NotesE2eHarness.SAVE_SETTLE_MS)
        NotesE2eHarness.navigateBackToList(device, packageName)
        NotesE2eHarness.waitText(device, BODY_TITLE, "edited note is not listed after the edit")

        // Reopen: the edited body, not the original, is what was saved.
        NotesE2eHarness.clickSafe(device, By.text(BODY_TITLE), "edited note missing on reopen")
        assertTrue(
            "edited body did not persist after reopening the note",
            NotesE2eHarness.pollUntil {
                device
                    .findObjects(By.clazz(NotesE2eHarness.EDIT_TEXT_CLASS))
                    .any { (it.text ?: "") == EDITED_BODY }
            },
        )
    }

    @Test
    fun tagFilter_showsOnlyTagged_tagRenameAndDelete_keepNote() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val packageName = instrumentation.targetContext.packageName
        val device = NotesE2eHarness.launchList(instrumentation)
        NotesE2eHarness.createNote(device, packageName, TAGGED_TITLE, body = "tagged body", tag = ORIGINAL_TAG)
        NotesE2eHarness.createNote(device, packageName, UNTAGGED_TITLE, body = "untagged body")

        // Filter by the tag: only the tagged note stays.
        NotesE2eHarness.clickSafe(
            device,
            By.text(ORIGINAL_TAG),
            "tag filter chip never appeared in the notes list",
        )
        assertTrue(
            "tagged note never appeared under its tag filter",
            NotesE2eHarness.pollUntil { device.findObject(By.text(TAGGED_TITLE)) != null },
        )
        assertTrue(
            "untagged note is still listed; the tag filter did not filter",
            NotesE2eHarness.pollUntil(NotesE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(UNTAGGED_TITLE)) == null
            },
        )

        // Rename the tag via its long-press menu; the filter follows the new name.
        val chipAgain = NotesE2eHarness.waitText(device, ORIGINAL_TAG, "tag chip vanished while filtered")
        chipAgain.longClick()
        NotesE2eHarness.clickSafe(device, By.text(RENAME_ITEM), "tag rename menu item never appeared")
        NotesE2eHarness.waitText(device, RENAME_TAG_TITLE, "rename-tag dialog never opened")
        val fields = NotesE2eHarness.waitEditTexts(device, minCount = 1, message = "rename field never appeared")
        fields[0].click()
        fields[0].setText(RENAMED_TAG)
        NotesE2eHarness.clickSafe(
            device,
            By.text(RENAME_ITEM),
            "rename confirm button never appeared",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )
        assertTrue(
            "renamed tag chip never appeared in the filter row",
            NotesE2eHarness.pollUntil { device.findObject(By.text(RENAMED_TAG)) != null },
        )
        assertTrue(
            "tagged note missing under the renamed tag",
            NotesE2eHarness.pollUntil { device.findObject(By.text(TAGGED_TITLE)) != null },
        )
        assertTrue(
            "untagged note appeared under the renamed tag filter",
            NotesE2eHarness.pollUntil(NotesE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(UNTAGGED_TITLE)) == null
            },
        )

        // Delete the renamed tag via long-press -> Delete -> Cancel keeps tag; Confirm removes tag and keeps note.
        val renamedChip = NotesE2eHarness.waitText(device, RENAMED_TAG, "renamed tag chip missing")
        renamedChip.longClick()
        NotesE2eHarness.clickSafe(device, By.text(DELETE_ITEM), "tag delete menu item never appeared")
        NotesE2eHarness.waitText(device, "Delete tag \"$RENAMED_TAG\"?", "delete-tag dialog never opened")
        NotesE2eHarness.clickSafe(
            device,
            By.text(CANCEL_ITEM),
            "tag delete cancel button missing",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )
        assertTrue(
            "cancelling tag delete must keep the tag chip",
            NotesE2eHarness.pollUntil(NotesE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(RENAMED_TAG)) != null
            },
        )

        NotesE2eHarness.waitText(device, RENAMED_TAG, "renamed tag chip missing for confirm").longClick()
        NotesE2eHarness.clickSafe(device, By.text(DELETE_ITEM), "tag delete menu item missing on retry")
        NotesE2eHarness.waitText(device, "Delete tag \"$RENAMED_TAG\"?", "delete-tag dialog did not reopen")
        NotesE2eHarness.clickSafe(
            device,
            By.text(DELETE_ITEM),
            "tag delete confirm button missing",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )
        assertTrue(
            "deleted tag chip must disappear",
            NotesE2eHarness.pollUntil { device.findObject(By.text(RENAMED_TAG)) == null },
        )
        assertTrue(
            "note must be kept after deleting its tag",
            NotesE2eHarness.pollUntil { device.findObject(By.text(TAGGED_TITLE)) != null },
        )
    }

    private companion object {
        private const val RENAME_TAG_TITLE = "Rename tag"
        private const val RENAME_ITEM = "Rename"
        private const val DELETE_ITEM = "Delete"
        private const val CANCEL_ITEM = "Cancel"
        private const val BODY_TITLE = "Journey Body Note"
        private const val ORIGINAL_BODY = "original body text"
        private const val EDITED_BODY = "edited body persists"
        private const val TAGGED_TITLE = "Journey Tagged Note"
        private const val UNTAGGED_TITLE = "Journey Untagged Note"
        private const val ORIGINAL_TAG = "journeytag"
        private const val RENAMED_TAG = "renamedtag"
    }
}
