package com.vayunmathur.securemail.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey E2E tests covering both primary entry flows end to end:
 * 1) First-run onboarding validation and valid-form readiness (offline-safe).
 * 2) Seeded Inbox -> Reader (marks read) -> Reply -> Draft save -> Out -> Reopen -> Discard.
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    private val harness = SecureMailE2eHarness()

    @Test
    fun onboarding_validationAndValidForm_coreJourney() {
        harness.resetAllState()
        try {
            harness.launch()
            harness.waitText("Set up SecureMail")

            // Empty form keeps Claim disabled.
            assertFalse(
                "Claim button should start disabled on empty form",
                harness.findButtonContainerByText("Claim address + generate key").isEnabled,
            )

            // Invalid local part (< 3 chars) triggers synchronous validation error.
            harness.fillField(0, "ab")
            harness.fillField(1, "valid-passphrase-123")
            harness.clickText("Claim address + generate key")
            harness.waitText("Use 3–64 lowercase letters, digits, dots or dashes.")

            // Valid local part + short passphrase (< 8 chars) triggers passphrase validation error.
            harness.fillField(0, "journeyuser")
            harness.fillField(1, "short")
            harness.clickText("Claim address + generate key")
            harness.waitText("Use a passphrase of at least 8 characters.")

            // Valid local part + valid passphrase enables Claim without leaving onboarding offline.
            harness.fillField(1, "journey-passphrase-2026")
            assertTrue(
                "Claim button should be enabled for valid local part + passphrase",
                harness.findButtonContainerByText("Claim address + generate key").isEnabled,
            )
            harness.assertTextAbsent("Inbox")
            harness.assertForeground()
        } finally {
            harness.resetAllState()
        }
    }

    @Test
    fun seededInbox_readReplyDraftAndDiscard_coreJourney() =
        runBlocking {
            harness.resetAllState()
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "journey-inbox-1",
                    subject = "Journey Roadmap Sync",
                    body = "Please review the milestone dates.",
                    from = "Alice <alice@example.org>",
                    isRead = false,
                ),
            )
            try {
                harness.launchToInbox()
                harness.waitTextContains("Journey Roadmap Sync")
                harness.clickTextContains("Journey Roadmap Sync")

                // Reader opens and marks the message read in Room.
                harness.waitText("Journey Roadmap Sync")
                harness.waitTextContains("Please review the milestone dates.")
                harness.waitCondition("message marked read on open") {
                    runBlocking {
                        harness.repo
                            .messageDao()
                            .get("journey-inbox-1")
                            ?.isRead == true
                    }
                }

                // Reply opens Composer prefilled with sender chip and "Re:" subject.
                harness.clickText("Reply")
                harness.waitText("alice@example.org")
                harness.waitText("Re: Journey Roadmap Sync")

                // Type reply body and leave via Back to save a draft.
                harness.fillLabeledField("Message", "Looks good to ship.")
                harness.leaveComposerToSaveDraft()
                harness.waitText("Journey Roadmap Sync")

                // Back to Inbox, then switch to Out tab to verify and reopen saved draft.
                harness.clickDesc("Back")
                harness.clickBottomTab("Out")
                harness.waitText("Drafts")
                harness.waitTextContains("Re: Journey Roadmap Sync")
                harness.clickTextContains("Re: Journey Roadmap Sync")

                // Reopened draft retains prefilled recipient, subject, and body; Discard removes it.
                harness.waitText("alice@example.org")
                harness.waitText("Re: Journey Roadmap Sync")
                harness.waitTextContains("Looks good to ship.")
                harness.scrollToText("Discard")
                harness.clickText("Discard")

                harness.waitText("No drafts.")
                harness.assertForeground()
            } finally {
                harness.resetAllState()
            }
        }
}
