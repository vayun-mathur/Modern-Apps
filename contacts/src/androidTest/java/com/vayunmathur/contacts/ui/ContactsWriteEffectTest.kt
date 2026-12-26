package com.vayunmathur.contacts.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Write-path effect tests for Contacts:
 * - Cancel-create discards draft without touching the ContactsProvider.
 * - Create a contact with name, company, multiple phones, multiple emails, and
 *   a note through the UI, verify all fields on detail and in the provider,
 *   edit the phone number and verify persistence, then delete and verify gone.
 */
@RunWith(AndroidJUnit4::class)
class ContactsWriteEffectTest {
    private val harness = ContactsE2eHarness()

    @Before
    fun setup() {
        harness.grantAllPermissions()
        cleanup()
    }

    @After
    fun cleanup() {
        harness.deleteProviderContactsNamed(FIRST_NAME)
        harness.deleteProviderContactsNamed(CANCEL_FIRST_NAME)
    }

    @Test
    fun cancelCreate_discardsDraftAndWritesNothing() {
        harness.launchList()

        harness.clickDesc(ContactsE2eHarness.ADD_DESC)
        harness.waitText(ADD_CONTACT_TITLE)
        harness.fillFieldByLabel(FIRST_NAME_LABEL, CANCEL_FIRST_NAME)
        harness.clickDesc("Close")

        harness.waitText(ContactsE2eHarness.CONTACTS_TAB)
        assertTrue(
            "cancelled contact must not be written to ContactsProvider",
            harness.providerContactIds(CANCEL_FIRST_NAME).isEmpty(),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun createMultiFieldOpenEditDelete_contactLifecycleThroughUi() {
        harness.launchList()

        // Create: FAB -> Add contact form -> name + company + 2 phones + 2 emails + note -> Save.
        harness.clickDesc(ContactsE2eHarness.ADD_DESC)
        harness.waitText(ADD_CONTACT_TITLE)

        harness.fillFieldByLabel(FIRST_NAME_LABEL, FIRST_NAME)
        harness.fillFieldByLabel(LAST_NAME_LABEL, LAST_NAME)
        harness.fillFieldByLabel(COMPANY_LABEL, COMPANY_NAME)

        // First phone + add second phone.
        harness.fillFieldByLabel(PHONE_LABEL, ORIGINAL_PHONE)
        harness.scrollToText(ADD_PHONE_BUTTON).click()
        SystemClock.sleep(ContactsE2eHarness.SETTLE_MS)
        harness.fillLastFieldByLabel(PHONE_LABEL, SECOND_PHONE)

        // First email + add second email.
        harness.fillFieldByLabel(EMAIL_LABEL, FIRST_EMAIL)
        harness.scrollToText(ADD_EMAIL_BUTTON).click()
        SystemClock.sleep(ContactsE2eHarness.SETTLE_MS)
        harness.fillLastFieldByLabel(EMAIL_LABEL, SECOND_EMAIL)

        // Note field sits directly below the "Note" label.
        fillNoteField(NOTE_BODY)

        // Save sits in the top bar (always visible without scrolling back up).
        harness.clickText(SAVE_BUTTON)

        // Effect 1: created contact appears in the list and all fields persist in ContactsProvider.
        harness.waitText(FIRST_NAME, ContactsE2eHarness.ROW_TIMEOUT_MS)
        assertTrue(
            "first phone missing from ContactsProvider",
            harness.providerHasContactPhone(FIRST_NAME, ORIGINAL_PHONE),
        )
        assertTrue(
            "second phone missing from ContactsProvider",
            harness.providerHasContactPhone(FIRST_NAME, SECOND_PHONE),
        )
        assertTrue(
            "first email missing from ContactsProvider",
            harness.providerHasContactEmail(FIRST_NAME, FIRST_EMAIL),
        )
        assertTrue(
            "second email missing from ContactsProvider",
            harness.providerHasContactEmail(FIRST_NAME, SECOND_EMAIL),
        )
        assertTrue(
            "note missing from ContactsProvider",
            harness.providerHasContactNote(FIRST_NAME, NOTE_BODY),
        )

        // Open detail: both phones, both emails, company, and note render.
        harness.clickContactRow(FIRST_NAME)
        harness.waitText(COMPANY_NAME)
        harness.waitTextContains(harness.numberTail(ORIGINAL_PHONE))
        harness.waitTextContains(harness.numberTail(SECOND_PHONE))
        harness.scrollToText(FIRST_EMAIL)
        harness.scrollToText(SECOND_EMAIL)
        harness.scrollToText(NOTE_BODY)

        // Edit the first phone number using the top-bar Edit action.
        harness.clickDesc(EDIT_DESC)
        harness.waitText(EDIT_CONTACT_TITLE)
        harness.fillFieldByLabel(PHONE_LABEL, EDITED_PHONE)
        harness.clickText(SAVE_BUTTON)

        // Effect 2: edited number renders on detail and persists in provider.
        harness.waitTextContains(harness.numberTail(EDITED_PHONE))
        assertTrue(
            "edited phone did not persist in ContactsProvider",
            harness.providerHasContactPhone(FIRST_NAME, EDITED_PHONE),
        )

        // Delete: top-bar Delete -> confirm -> removed from list and provider.
        harness.clickDesc(DELETE_DESC)
        harness.waitText(DELETE_CONTACT_TITLE)
        harness.clickText(DELETE_BUTTON)

        assertNull(
            "deleted contact still shows in the list",
            harness.device.wait(Until.findObject(By.text(FIRST_NAME)), ContactsE2eHarness.GATE_TIMEOUT_MS),
        )
        assertFalse(
            "deleted contact phone still in ContactsProvider",
            harness.providerHasContactPhone(FIRST_NAME, EDITED_PHONE),
        )
        assertTrue(
            "deleted contact id still in ContactsProvider",
            harness.providerContactIds(FIRST_NAME).isEmpty(),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private fun fillNoteField(noteText: String) {
        val noteLabel = harness.scrollToText(NOTE_LABEL)
        // Ensure the bordered OdfMarkdownEditorField below the label is in view.
        harness.scrollDown()
        val labelNow = harness.device.findObject(By.text(NOTE_LABEL)) ?: noteLabel
        val noteBox =
            harness.device
                .findObjects(By.clazz(ContactsE2eHarness.EDIT_TEXT_CLASS))
                .firstOrNull { it.visibleBounds.top >= labelNow.visibleBounds.bottom - 8 }
        if (noteBox != null) {
            noteBox.click()
            SystemClock.sleep(250L)
            noteBox.text = noteText
        } else {
            val tapY = (labelNow.visibleBounds.bottom + 48).coerceAtMost(harness.device.displayHeight - 80)
            harness.device.click(harness.device.displayWidth / 2, tapY)
            SystemClock.sleep(250L)
            val focused =
                harness.device.wait(
                    Until.findObject(By.focused(true)),
                    ContactsE2eHarness.SHORT_TIMEOUT_MS,
                )
            assertNotNull("note field never took focus", focused)
            focused!!.text = noteText
        }
        SystemClock.sleep(250L)
    }

    private companion object {
        const val FIRST_NAME = "E2EFxCreate"
        const val LAST_NAME = "Lifecycle"
        const val CANCEL_FIRST_NAME = "E2EFxCancelled"
        const val COMPANY_NAME = "Signal Works"
        const val ORIGINAL_PHONE = "5550104400"
        const val SECOND_PHONE = "5550104499"
        const val EDITED_PHONE = "5550199400"
        const val FIRST_EMAIL = "fx.primary@example.test"
        const val SECOND_EMAIL = "fx.work@example.test"
        const val NOTE_BODY = "Deterministic multi-field E2E note"

        const val ADD_CONTACT_TITLE = "Add contact"
        const val EDIT_CONTACT_TITLE = "Edit contact"
        const val DELETE_CONTACT_TITLE = "Delete contact"
        const val FIRST_NAME_LABEL = "First name"
        const val LAST_NAME_LABEL = "Last name"
        const val COMPANY_LABEL = "Company"
        const val PHONE_LABEL = "Phone"
        const val EMAIL_LABEL = "Email"
        const val NOTE_LABEL = "Note"
        const val ADD_PHONE_BUTTON = "Add phone"
        const val ADD_EMAIL_BUTTON = "Add email"
        const val SAVE_BUTTON = "Save"
        const val DELETE_BUTTON = "Delete"
        const val EDIT_DESC = "Edit"
        const val DELETE_DESC = "Delete"
    }
}
