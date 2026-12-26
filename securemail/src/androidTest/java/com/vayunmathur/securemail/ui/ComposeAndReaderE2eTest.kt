package com.vayunmathur.securemail.ui

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.securemail.data.MailFolder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for Composer (recipient validation, chips, Cc/Bcc, From-alias picker,
 * draft save/reopen/swipe-delete/Undo, Discard, incoming mailto intent) and Reader
 * (every encryption/trust UI state, MessageDetailsDialog bottom sheet with signer
 * fingerprint, quoted-text collapse/expand, HTML remote-content blocking, and Reply).
 */
@RunWith(AndroidJUnit4::class)
class ComposeAndReaderE2eTest {
    private val harness = SecureMailE2eHarness()

    @Test
    fun compose_recipientValidationAddRemoveAndSendEnabling() {
        harness.resetAllState()
        try {
            harness.launchToInbox()
            harness.clickDesc("Compose message")

            // Composer renders all fields and starts with Send disabled.
            harness.waitText("To")
            harness.waitText("Cc")
            harness.waitText("Bcc")
            harness.scrollToText("Subject")
            harness.scrollToText("Message")
            harness.scrollToText("Send")
            harness.waitText("Discard")
            assertFalse(
                "Send must be disabled without recipients and body",
                harness.findButtonContainerByText("Send").isEnabled,
            )

            // Scroll back to top so To/Cc fields are visible.
            harness.swipeDown()
            harness.waitText("To")

            // Invalid email address surfaces snackbar and does not add a chip (input keeps text for editing).
            harness.submitFieldEnter(0, "not-an-email")
            harness.waitText("Enter a valid email address.")
            harness.waitCondition("invalid address must not become a recipient chip") {
                harness.device
                    .findObjects(
                        androidx.test.uiautomator.By
                            .text("not-an-email"),
                    ).all { it.className == SecureMailE2eHarness.EDIT_TEXT }
            }

            // Valid To and Cc addresses become removable recipient chips.
            harness.submitFieldEnter(0, "bob@example.org")
            harness.waitText("bob@example.org")
            harness.submitFieldEnter(1, "carol@example.org")
            harness.waitText("carol@example.org")

            // Filling Subject + Message enables Send.
            harness.fillLabeledField("Subject", "Encrypted Proposal")
            harness.fillLabeledField("Message", "Meeting at 3pm.")
            harness.scrollToText("Send")
            assertTrue(
                "Send must be enabled once recipient and body are provided",
                harness.findButtonContainerByText("Send").isEnabled,
            )

            // Removing the To chip drops bob@example.org while keeping carol@example.org.
            harness.swipeDown()
            harness.clickText("bob@example.org")
            harness.assertTextAbsent("bob@example.org")
            harness.waitText("carol@example.org")

            // Discard closes composer without saving a draft.
            harness.scrollToText("Discard")
            harness.clickText("Discard")
            harness.waitDesc("Compose message")
            harness.assertForeground()
        } finally {
            harness.resetAllState()
        }
    }

    @Test
    fun compose_fromPicker_switchesBetweenPrimaryAndAlias() {
        harness.resetAllState()
        try {
            harness.launchToInbox(includeAlias = true)
            harness.clickDesc("Compose message")

            harness.waitText("From: ${SecureMailE2eHarness.PRIMARY_ADDRESS}")
            harness.clickText("From: ${SecureMailE2eHarness.PRIMARY_ADDRESS}")

            // Dropdown lists primary and alias identities.
            harness.waitText("Primary")
            harness.waitText(SecureMailE2eHarness.ALIAS_LABEL)
            harness.clickText(SecureMailE2eHarness.ALIAS_ADDRESS)

            harness.waitText("From: ${SecureMailE2eHarness.ALIAS_ADDRESS}")
            harness.scrollToText("Discard")
            harness.clickText("Discard")
            harness.assertForeground()
        } finally {
            harness.resetAllState()
        }
    }

    @Test
    fun compose_backSavesDraft_outSwipeDeletesWithUndo_andDiscardClears() =
        runBlocking {
            harness.resetAllState()
            try {
                harness.launchToInbox()
                harness.clickDesc("Compose message")
                harness.submitFieldEnter(0, "bob@example.org")
                harness.waitText("bob@example.org")
                harness.fillLabeledField("Subject", "Saved Draft Subject")
                harness.fillLabeledField("Message", "Draft body preserved across navigation.")

                // Leaving Composer via Back persists the draft.
                harness.leaveComposerToSaveDraft()
                harness.waitCondition("draft saved to DB") {
                    runBlocking {
                        harness.repo
                            .messageDao()
                            .observeFolderFull(MailFolder.DRAFTS)
                            .first()
                            .isNotEmpty()
                    }
                }

                // Open Out tab and verify draft row renders.
                harness.clickBottomTab("Out")
                harness.waitTextContains("Saved Draft Subject")
                harness.waitTextContains("To: bob@example.org")

                // Swipe left deletes draft and offers Undo; Undo restores it.
                harness.swipeRowLeft("Saved Draft Subject")
                harness.waitText("Draft deleted")
                harness.clickText("Undo")
                harness.waitTextContains("Saved Draft Subject")

                // Reopen draft and Discard permanently removes it.
                harness.clickTextContains("Saved Draft Subject")
                harness.waitText("bob@example.org")
                harness.waitText("Saved Draft Subject")
                harness.scrollToText("Discard")
                harness.clickText("Discard")
                harness.waitText("No drafts.")
                harness.assertForeground()
            } finally {
                harness.resetAllState()
            }
        }

    @Test
    fun reader_encryptionTrustStatesAndMessageDetailsSheet() =
        runBlocking {
            harness.resetAllState()
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "trust-plain",
                    subject = "Plaintext Notice",
                    body = "Sent without PGP.",
                    dateMillis = SecureMailE2eHarness.BASE_TIME_MS + 3_000L,
                ),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.verifiedEncryptedMessage(
                    id = "trust-verified",
                    subject = "Verified PGP Mail",
                    body = "Signed and encrypted payload.",
                    deliveredTo = SecureMailE2eHarness.ALIAS_ADDRESS,
                    dateMillis = SecureMailE2eHarness.BASE_TIME_MS + 2_000L,
                ),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unverifiedEncryptedMessage(
                    id = "trust-unverified",
                    subject = "Unverified PGP Mail",
                    body = "Encrypted without verified sender key.",
                    dateMillis = SecureMailE2eHarness.BASE_TIME_MS + 1_000L,
                ),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.sentMessage(
                    id = "trust-sent-enc",
                    subject = "Sent Encrypted Mail",
                    body = "Outbound ciphertext copy.",
                    unencrypted = false,
                    dateMillis = SecureMailE2eHarness.BASE_TIME_MS + 5_000L,
                ),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.sentMessage(
                    id = "trust-sent-plain",
                    subject = "Sent Plain Mail",
                    body = "Outbound fallback copy.",
                    unencrypted = true,
                    dateMillis = SecureMailE2eHarness.BASE_TIME_MS + 4_000L,
                ),
            )
            try {
                harness.launchToInbox(includeAlias = true)

                // 1. Received unencrypted.
                harness.clickTextContains("Plaintext Notice")
                harness.waitText("Plaintext Notice")
                harness.waitTextContains("Not encrypted")
                harness.waitTextContains("to me")
                harness.waitTextContains("Sent without PGP.")
                harness.clickDesc("Back")

                // 2. Received encrypted + verified + MessageDetailsDialog (with alias To + signer fingerprint).
                harness.clickTextContains("Verified PGP Mail")
                harness.waitText("Verified PGP Mail")
                harness.waitTextContains("Encrypted · signature verified")
                harness.waitTextContains("Signed and encrypted payload.")
                harness.clickTextContains("Encrypted · signature verified")
                harness.waitText("From")
                harness.waitText(SecureMailE2eHarness.SENDER_ALICE)
                harness.waitText("To")
                harness.waitText(SecureMailE2eHarness.ALIAS_ADDRESS)
                harness.waitText("Signer fingerprint")
                harness.waitText(SecureMailE2eHarness.SIGNER_FINGERPRINT_CHUNKED)
                harness.device.waitForIdle(1_000L)
                android.os.SystemClock.sleep(400L)
                harness.device.pressBack()
                harness.assertTextAbsent("Signer fingerprint", waitMs = 4_000L)
                harness.clickDesc("Back")

                // 3. Received encrypted + unverified.
                harness.clickTextContains("Unverified PGP Mail")
                harness.waitText("Unverified PGP Mail")
                harness.waitTextContains("Encrypted · signature not verified")
                harness.clickDesc("Back")

                // 4 & 5. Sent encrypted + Sent unencrypted via Out tab.
                harness.clickBottomTab("Out")
                harness.scrollToTextContains("Sent Encrypted Mail")
                harness.clickTextContains("Sent Encrypted Mail")
                harness.waitText("Sent Encrypted Mail")
                harness.waitTextContains("from me")
                harness.waitTextContains("Sent encrypted")
                harness.clickDesc("Back")

                harness.scrollToTextContains("Sent Plain Mail")
                harness.clickTextContains("Sent Plain Mail")
                harness.waitText("Sent Plain Mail")
                harness.waitTextContains("from me")
                harness.waitTextContains("Sent unencrypted · no recipient key")
                harness.clickDesc("Back")
                harness.assertForeground()
            } finally {
                harness.resetAllState()
            }
        }

    @Test
    fun reader_quotedTextToggle_andHtmlRemoteContentBlocked() =
        runBlocking {
            harness.resetAllState()
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "quoted-1",
                    subject = "Quoted Thread Check",
                    body = "Fresh reply line\nOn Mon, Alice wrote:\n> Earlier quoted history",
                    dateMillis = SecureMailE2eHarness.BASE_TIME_MS + 2_000L,
                ),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "html-remote-1",
                    subject = "Remote Pixel Html",
                    body = "Fallback body",
                    decryptedHtml = "<p>Newsletter copy</p><img src=\"https://tracker.example/pixel.png\"/>",
                    dateMillis = SecureMailE2eHarness.BASE_TIME_MS + 1_000L,
                ),
            )
            try {
                harness.launchToInbox()

                // Plain-text quoted history toggles between hidden and shown.
                harness.clickTextContains("Quoted Thread Check")
                harness.waitTextContains("Fresh reply line")
                harness.waitText("Show quoted text")
                harness.assertTextContainsAbsent("Earlier quoted history")

                harness.clickText("Show quoted text")
                harness.waitTextContains("Earlier quoted history")
                harness.waitText("Hide quoted text")

                harness.clickText("Hide quoted text")
                harness.waitText("Show quoted text")
                harness.clickDesc("Back")

                // HTML message blocks remote content by default; tapping Load dismisses the banner.
                harness.clickTextContains("Remote Pixel Html")
                harness.waitText("Remote content blocked")
                harness.waitText("Load")
                harness.clickText("Load")
                harness.assertTextAbsent("Remote content blocked")
                harness.assertForeground()
            } finally {
                harness.resetAllState()
            }
        }

    @Test
    fun reader_replyPrefillsRecipientAndAvoidsDoubleRePrefix() =
        runBlocking {
            harness.resetAllState()
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "reply-plain",
                    subject = "Quarterly Sync",
                    from = "Alice Smith <alice@example.org>",
                    dateMillis = SecureMailE2eHarness.BASE_TIME_MS + 2_000L,
                ),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "reply-existing-re",
                    subject = "Re: Already Prefixed",
                    from = "bob@example.org",
                    dateMillis = SecureMailE2eHarness.BASE_TIME_MS + 1_000L,
                ),
            )
            try {
                harness.launchToInbox()

                // Reply extracts bare email from display name and prepends "Re: ".
                harness.clickTextContains("Quarterly Sync")
                harness.clickText("Reply")
                harness.waitText("alice@example.org")
                harness.waitText("Re: Quarterly Sync")
                harness.scrollToText("Discard")
                harness.clickText("Discard")
                harness.clickDesc("Back")

                // Existing "Re:" subject is not double-prefixed.
                harness.clickTextContains("Re: Already Prefixed")
                harness.clickText("Reply")
                harness.waitText("bob@example.org")
                harness.waitText("Re: Already Prefixed")
                harness.assertTextContainsAbsent("Re: Re:")
                harness.scrollToText("Discard")
                harness.clickText("Discard")
                harness.assertForeground()
            } finally {
                harness.resetAllState()
            }
        }

    @Test
    fun intent_mailtoSendTo_opensPrefilledComposer() {
        harness.resetAllState()
        harness.seedUnlockedAccount()
        try {
            val mailto =
                Intent(
                    Intent.ACTION_SENDTO,
                    Uri.parse("mailto:bob@example.org?subject=Mailto%20Subject&body=Mailto%20Body"),
                )
            harness.launchWithIntent(mailto)
            harness.waitText("bob@example.org")
            harness.waitText("Mailto Subject")
            harness.waitTextContains("Mailto Body")
            harness.scrollToText("Discard")
            harness.clickText("Discard")
            harness.assertForeground()
        } finally {
            harness.resetAllState()
        }
    }
}
