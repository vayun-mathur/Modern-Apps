package com.vayunmathur.securemail.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.securemail.data.MailConfig
import com.vayunmathur.securemail.data.MailFolder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-level E2E tests covering seeded folders (Inbox, Spam, Out, Trash),
 * multi-select toolbar actions, swipe-to-read and swipe-to-trash with Undo,
 * Trash restore, Delete-forever & Empty-trash Cancel/Confirm dialogs, Outbox
 * offline retry, and Settings key/alias/forget-identity flows.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    private val harness = SecureMailE2eHarness()

    @Test
    fun seededFolders_inboxSpamTrashOut_displayCorrectMessagesAndOfflineOutboxRetry() =
        runBlocking {
            harness.resetAllState()
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "folder-inbox-1",
                    subject = "Alpha Inbox Note",
                    body = "Inbox preview line",
                    folder = MailFolder.INBOX,
                ),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.lockedEncryptedMessage(id = "folder-locked-1"),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "folder-spam-1",
                    subject = "Promotional Spam Offer",
                    folder = MailFolder.SPAM,
                ),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "folder-trash-1",
                    subject = "Discarded Trash Note",
                    folder = MailFolder.TRASH,
                ),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.draftMessage(
                    id = "folder-draft-1",
                    subject = "Seeded Draft Note",
                    body = "Draft preview body",
                ),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.sentMessage(
                    id = "folder-sent-1",
                    subject = "Seeded Sent Note",
                ),
            )
            harness.repo.outboxDao().insert(
                SecureMailE2eHarness.outboxEntry(
                    subject = "Queued Outbox Note",
                    lastError = "Relay offline",
                    attemptCount = 2,
                ),
            )
            try {
                harness.launchToInbox()

                // Inbox shows plaintext + locked encrypted row, never Spam or Trash rows.
                harness.waitTextContains("Alpha Inbox Note")
                harness.waitTextContains("Encrypted message")
                harness.waitTextContains("Open to decrypt")
                harness.assertTextContainsAbsent("Promotional Spam Offer")

                // Spam tab shows only Spam.
                harness.clickBottomTab("Spam")
                harness.waitTextContains("Promotional Spam Offer")
                harness.assertTextContainsAbsent("Alpha Inbox Note")

                // Out tab shows Drafts, Outbox (with Retry all + attempt count), and Sent.
                harness.clickBottomTab("Out")
                harness.waitText("Drafts")
                harness.waitTextContains("Seeded Draft Note")
                harness.scrollToText("Outbox")
                harness.waitText("Retry all")
                harness.waitTextContains("Queued Outbox Note")
                harness.waitTextContains("2 tries")
                harness.waitTextContains("Relay offline")

                // Tapping Retry all while offline surfaces the honest offline error and keeps the entry.
                harness.clickText("Retry all")
                harness.waitText("Relay offline — kept in outbox.")
                assertEquals(
                    1,
                    harness.repo
                        .outboxDao()
                        .all()
                        .size,
                )

                harness.scrollToTextContains("Seeded Sent Note")
                harness.waitTextContains("To: bob@example.org")

                // Trash tab shows Trash message + Empty trash action.
                harness.clickBottomTab("Trash")
                harness.waitText("Empty trash")
                harness.waitTextContains("Discarded Trash Note")
                harness.assertForeground()
            } finally {
                harness.resetAllState()
            }
        }

    @Test
    fun inbox_multiSelect_markReadUnreadTrashAndUndo() =
        runBlocking {
            harness.resetAllState()
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "sel-1",
                    subject = "Selection First Msg",
                    isRead = false,
                    dateMillis = SecureMailE2eHarness.BASE_TIME_MS + 2_000L,
                ),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "sel-2",
                    subject = "Selection Second Msg",
                    isRead = false,
                    dateMillis = SecureMailE2eHarness.BASE_TIME_MS + 1_000L,
                ),
            )
            try {
                harness.launchToInbox()
                harness.waitTextContains("Selection First Msg")
                harness.waitTextContains("Selection Second Msg")

                // Long-press enters multi-select, hides compose FAB; tapping second row increments count.
                harness.longClickTextContains("Selection First Msg")
                harness.waitText("1 selected")
                harness.clickTextContains("Selection Second Msg")
                harness.waitText("2 selected")

                // Clear selection exits selection mode and restores compose FAB.
                harness.clickDesc("Clear selection")
                harness.assertTextAbsent("2 selected")
                harness.waitDesc("Compose message")

                // Mark selected as read updates DB and exits selection mode.
                harness.longClickTextContains("Selection First Msg")
                harness.waitText("1 selected")
                harness.clickDesc("Mark selected as read")
                harness.waitCondition("sel-1 marked read") {
                    runBlocking {
                        harness.repo
                            .messageDao()
                            .get("sel-1")
                            ?.isRead == true
                    }
                }

                // Mark selected as unread flips DB back to false.
                harness.longClickTextContains("Selection First Msg")
                harness.waitText("1 selected")
                harness.clickDesc("Mark selected as unread")
                harness.waitCondition("sel-1 marked unread") {
                    runBlocking {
                        harness.repo
                            .messageDao()
                            .get("sel-1")
                            ?.isRead == false
                    }
                }

                // Move selected to Trash shows snackbar; Undo restores back to INBOX.
                harness.longClickTextContains("Selection First Msg")
                harness.waitText("1 selected")
                harness.clickDesc("Move selected to Trash")
                harness.waitText("Moved to Trash")
                harness.waitCondition("sel-1 moved to trash") {
                    runBlocking {
                        harness.repo
                            .messageDao()
                            .get("sel-1")
                            ?.folder == MailFolder.TRASH
                    }
                }
                harness.clickText("Undo")
                harness.waitCondition("sel-1 restored to inbox by Undo") {
                    runBlocking {
                        harness.repo
                            .messageDao()
                            .get("sel-1")
                            ?.folder == MailFolder.INBOX
                    }
                }
                harness.waitTextContains("Selection First Msg")
                harness.assertForeground()
            } finally {
                harness.resetAllState()
            }
        }

    @Test
    fun inbox_swipeRightTogglesRead_andSwipeLeftMovesToTrash() =
        runBlocking {
            harness.resetAllState()
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "swipe-1",
                    subject = "Swipeable Inbox Item",
                    isRead = false,
                ),
            )
            try {
                harness.launchToInbox()
                harness.waitTextContains("Swipeable Inbox Item")

                // Swipe right toggles unread -> read -> unread.
                harness.swipeRowRight("Swipeable Inbox Item")
                harness.waitCondition("swipe right marked read") {
                    runBlocking {
                        harness.repo
                            .messageDao()
                            .get("swipe-1")
                            ?.isRead == true
                    }
                }
                harness.swipeRowRight("Swipeable Inbox Item")
                harness.waitCondition("second swipe right marked unread") {
                    runBlocking {
                        harness.repo
                            .messageDao()
                            .get("swipe-1")
                            ?.isRead == false
                    }
                }

                // Swipe left moves to Trash and leaves Inbox empty.
                harness.swipeRowLeft("Swipeable Inbox Item")
                harness.waitCondition("swipe left moved to trash") {
                    runBlocking {
                        harness.repo
                            .messageDao()
                            .get("swipe-1")
                            ?.folder == MailFolder.TRASH
                    }
                }
                harness.waitText("No mail yet.")

                // Verify message now appears in Trash.
                harness.clickBottomTab("Trash")
                harness.waitTextContains("Swipeable Inbox Item")
                harness.assertForeground()
            } finally {
                harness.resetAllState()
            }
        }

    @Test
    fun trash_restoreSelected_movesMessageBackToInbox() =
        runBlocking {
            harness.resetAllState()
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "restore-1",
                    subject = "Recoverable Trash Item",
                    folder = MailFolder.TRASH,
                ),
            )
            try {
                harness.launchToInbox()
                harness.clickBottomTab("Trash")
                harness.waitTextContains("Recoverable Trash Item")

                harness.longClickTextContains("Recoverable Trash Item")
                harness.waitText("1 selected")
                harness.clickDesc("Restore selected from Trash")
                harness.waitCondition("restore-1 moved to inbox") {
                    runBlocking {
                        harness.repo
                            .messageDao()
                            .get("restore-1")
                            ?.folder == MailFolder.INBOX
                    }
                }
                harness.waitText("Trash is empty.")

                harness.clickBottomTab("Inbox")
                harness.waitTextContains("Recoverable Trash Item")
                harness.assertForeground()
            } finally {
                harness.resetAllState()
            }
        }

    @Test
    fun deleteForever_singleSelection_cancelKeepsAndConfirmDeletes() =
        runBlocking {
            harness.resetAllState()
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "trash-single-1",
                    subject = "Single Delete Forever Target",
                    folder = MailFolder.TRASH,
                ),
            )
            try {
                harness.launchToInbox()
                harness.clickBottomTab("Trash")
                harness.waitTextContains("Single Delete Forever Target")

                // Open Delete forever dialog and Cancel: message remains in Trash UI & DB.
                harness.longClickTextContains("Single Delete Forever Target")
                harness.waitText("1 selected")
                harness.clickDesc("Delete selected forever")
                harness.waitText("Delete forever?")
                harness.waitText("This message will be permanently deleted.")
                harness.clickText("Cancel")
                harness.assertTextAbsent("Delete forever?")
                assertNotNull(harness.repo.messageDao().get("trash-single-1"))
                harness.waitTextContains("Single Delete Forever Target")

                // Re-open Delete forever dialog and Confirm: message permanently deleted.
                harness.longClickTextContains("Single Delete Forever Target")
                harness.waitText("1 selected")
                harness.clickDesc("Delete selected forever")
                harness.waitText("Delete forever?")
                harness.clickText("Delete")
                harness.assertTextAbsent("Delete forever?")
                harness.waitCondition("trash-single-1 permanently deleted") {
                    runBlocking { harness.repo.messageDao().get("trash-single-1") == null }
                }
                harness.waitText("Trash is empty.")
                harness.assertForeground()
            } finally {
                harness.resetAllState()
            }
        }

    @Test
    fun emptyTrash_dialog_cancelKeepsAndConfirmDeletesOnlyTrash() =
        runBlocking {
            harness.resetAllState()
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "keep-inbox-1",
                    subject = "Safe Inbox Survivor",
                    folder = MailFolder.INBOX,
                ),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "empty-trash-1",
                    subject = "Trash Item One",
                    folder = MailFolder.TRASH,
                    dateMillis = SecureMailE2eHarness.BASE_TIME_MS + 1_000L,
                ),
            )
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "empty-trash-2",
                    subject = "Trash Item Two",
                    folder = MailFolder.TRASH,
                    dateMillis = SecureMailE2eHarness.BASE_TIME_MS + 2_000L,
                ),
            )
            try {
                harness.launchToInbox()
                harness.clickBottomTab("Trash")
                harness.waitText("Empty trash")
                harness.waitTextContains("Trash Item One")
                harness.waitTextContains("Trash Item Two")

                // Cancel preserves both Trash rows.
                harness.clickText("Empty trash")
                harness.waitText("Empty trash?")
                harness.waitText("2 messages will be permanently deleted.")
                harness.clickText("Cancel")
                harness.assertTextAbsent("Empty trash?")
                assertNotNull(harness.repo.messageDao().get("empty-trash-1"))
                assertNotNull(harness.repo.messageDao().get("empty-trash-2"))

                // Confirm empties Trash while preserving Inbox.
                harness.clickText("Empty trash")
                harness.waitText("Empty trash?")
                harness.clickText("Delete")
                harness.assertTextAbsent("Empty trash?")
                harness.waitCondition("both trash rows deleted") {
                    runBlocking {
                        harness.repo.messageDao().get("empty-trash-1") == null &&
                            harness.repo.messageDao().get("empty-trash-2") == null
                    }
                }
                harness.waitText("Trash is empty.")
                harness.assertTextAbsent("Empty trash")
                assertNotNull(harness.repo.messageDao().get("keep-inbox-1"))
                harness.assertForeground()
            } finally {
                harness.resetAllState()
            }
        }

    @Test
    fun settings_identitiesAliasTogglePublicKeyAndForgetIdentity() =
        runBlocking {
            harness.resetAllState()
            harness.repo.messageDao().upsert(
                SecureMailE2eHarness.unencryptedMessage(
                    id = "wipe-check-1",
                    subject = "Pre-Forget Message",
                ),
            )
            try {
                harness.launchToInbox(includeAlias = true)
                harness.clickBottomTab("Settings")

                // Addresses card lists primary + alias with fingerprints and offline relay state.
                harness.waitText("Addresses")
                harness.waitText("Primary")
                harness.waitText(SecureMailE2eHarness.PRIMARY_ADDRESS)
                harness.waitText("Key: ${SecureMailE2eHarness.PRIMARY_FINGERPRINT.take(16)}…")
                harness.waitText(SecureMailE2eHarness.ALIAS_LABEL)
                harness.waitText(SecureMailE2eHarness.ALIAS_ADDRESS)
                harness.waitDesc("Copy ${SecureMailE2eHarness.PRIMARY_ADDRESS}")
                harness.waitText("Alias label (optional)")
                harness.waitText("Relay offline")
                harness.waitText("Relay: offline")
                assertFalse(
                    "Create alias button must be disabled while relay is offline",
                    harness.findButtonContainerByText("Relay offline").isEnabled,
                )

                // Toggle alias switch off -> DB disabled=true and disabled suffix renders; toggle back on.
                val aliasSwitchDesc = "Enable alias ${SecureMailE2eHarness.ALIAS_ADDRESS}"
                harness.clickDesc(aliasSwitchDesc)
                harness.waitCondition("alias disabled in DB") {
                    runBlocking {
                        harness.repo
                            .identityDao()
                            .get(SecureMailE2eHarness.ALIAS_ADDRESS)
                            ?.disabled == true
                    }
                }
                harness.waitText(" · disabled, mail held")

                harness.clickDesc(aliasSwitchDesc)
                harness.waitCondition("alias re-enabled in DB") {
                    runBlocking {
                        harness.repo
                            .identityDao()
                            .get(SecureMailE2eHarness.ALIAS_ADDRESS)
                            ?.disabled == false
                    }
                }
                harness.assertTextAbsent(" · disabled, mail held")

                // Show public key displays exported armor and copy control.
                harness.scrollToText("Show public key")
                harness.clickText("Show public key")
                harness.scrollToTextContains("BEGIN PGP PUBLIC KEY BLOCK")
                harness.clickDesc("Copy public key")

                // Forget identity wipes account + DB and returns cleanly to Onboarding.
                harness.scrollToText("Forget identity on this device")
                harness.clickText("Forget identity on this device")
                harness.waitText("Set up SecureMail")
                harness.waitCondition("account and vault wiped on forget") {
                    runBlocking {
                        !MailConfig(harness.targetContext).settings.first().isConfigured &&
                            harness.repo.identityDao().count() == 0 &&
                            harness.repo.messageDao().get("wipe-check-1") == null
                    }
                }
                assertTrue(
                    harness.repo
                        .outboxDao()
                        .all()
                        .isEmpty(),
                )
                harness.assertForeground()
            } finally {
                harness.resetAllState()
            }
        }
}
