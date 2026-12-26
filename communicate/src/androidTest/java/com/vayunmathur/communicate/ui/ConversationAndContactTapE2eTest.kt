package com.vayunmathur.communicate.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E journeys for `Route.Conversation` launched via `sms:` deep links (works
 * deterministically without requiring physical SIM hardware or default-SMS role):
 * - Saved contact name resolution in `ConversationTopBar` + tapping the contact name.
 * - Composer Send disabled/enabled gate and attachment overflow menu.
 * - Thread overflow menu -> `DeleteConversationDialog` Cancel.
 * - Unsaved number thread showing `"Create new contact"` and `"Add to existing contact"`.
 */
@RunWith(AndroidJUnit4::class)
class ConversationAndContactTapE2eTest {
    private val harness = CommunicateE2eHarness()

    @Before
    fun setup() {
        harness.grantAllPermissions()
        cleanup()
        harness.seedContact(SAVED_CONTACT_NAME, SAVED_CONTACT_PHONE)
    }

    @After
    fun cleanup() {
        harness.deleteContactsNamed(SAVED_CONTACT_NAME)
    }

    @Test
    fun savedContactThread_composerAttachmentsDeleteCancelAndContactTap() {
        harness.launchSmsConversation(SAVED_CONTACT_PHONE)

        // ConversationTopBar resolves the seeded contact name and shows address subtitle.
        harness.waitText(SAVED_CONTACT_NAME)
        harness.waitTextContains("5550182222")

        // ComposeSmsRow: Send is disabled while draft is empty, enabled once text is typed.
        val sendDisabled = harness.waitButtonByDesc("Send message")
        assertFalse("Send must be disabled with an empty draft", sendDisabled.isEnabled)
        harness.fillField(0, "Deterministic E2E draft")
        assertTrue(
            "Send must be enabled with non-blank draft",
            harness.waitForCondition(CommunicateE2eHarness.SHORT_TIMEOUT_MS) {
                harness.waitButtonByDesc("Send message", CommunicateE2eHarness.SHORT_TIMEOUT_MS).isEnabled
            },
        )

        // Attachment overflow menu shows Photo or video + File options.
        harness.clickDesc("Attachment")
        harness.waitText("Photo or video")
        harness.waitText("File")
        harness.device.pressBack()

        // Overflow menu -> Delete opens DeleteConversationDialog -> Cancel keeps thread open.
        harness.clickDesc("More")
        harness.clickText("Delete")
        harness.waitText("Delete conversation?")
        harness.waitText("Deletes this conversation and its messages.")
        harness.clickText("Cancel")
        assertNull(
            "DeleteConversationDialog did not dismiss on Cancel",
            harness.device.wait(
                Until.findObject(By.text("Delete conversation?")),
                CommunicateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        harness.waitText(SAVED_CONTACT_NAME)

        // Tapping the 1:1 contact name in ConversationTopBar fires ContactIntents.openContact
        // without crashing Communicate (either hands off to a contacts app or stays in Communicate).
        harness.clickText(SAVED_CONTACT_NAME)
        // Return to Communicate if an external Contacts app opened, then confirm process health.
        if (harness.device.currentPackageName != harness.packageName) {
            harness.device.pressBack()
        }
        harness.waitText(SAVED_CONTACT_NAME)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun unsavedNumberThread_overflowOffersAddContactActions() {
        harness.launchSmsConversation(UNSAVED_PHONE, body = "Prefilled hello")

        harness.waitTextContains("5550183333")
        // Prefilled body enables Send immediately.
        val send = harness.waitButtonByDesc("Send message")
        assertTrue("Send must be enabled when prefilled draft is non-blank", send.isEnabled)

        // Overflow menu for an unknown number exposes Create new contact + Add to existing contact.
        harness.clickDesc("More")
        harness.waitText("Create new contact")
        harness.waitText("Add to existing contact")
        harness.waitText("Delete")
        harness.device.pressBack()

        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        const val SAVED_CONTACT_NAME = "E2ECommThreadPeer"
        const val SAVED_CONTACT_PHONE = "+15550182222"
        const val UNSAVED_PHONE = "+15550183333"
    }
}
