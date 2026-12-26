package com.vayunmathur.email.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.email.data.EmailRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
 * E2E coverage for every message & thread user action:
 * - Swipe right to toggle read/unread
 * - Swipe left to delete with Undo snackbar + confirmed deletion tombstone
 * - Multi-select via long-press (`N selected`, Close, bulk Mark as read/unread)
 * - Multi-message `ThreadMessageStrip` switching & auto-mark-read on open
 * - Plain-text quoted text Show/Hide toggle
 * - HTML message `Remote images blocked` banner + `Load images`
 * - `MessageDetailsDialog` bottom sheet, overflow `Save as .eml`, header `Mark Unread`,
 *   `Snooze` dropdown, `UnsubscribeDialog`, and `Block sender` + `Unblock` in Settings.
 */
@RunWith(AndroidJUnit4::class)
class EmailMessageActionsE2eTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName

    @Before
    fun setUp() {
        EmailTestHarness.grantAllRequestedPermissions(instrumentation, targetContext)
        EmailTestHarness.resetAppState(targetContext)
    }

    @After
    fun tearDown() {
        EmailTestHarness.resetAppState(targetContext)
    }

    @Test
    fun swipeRight_togglesReadUnread_inUiAndRoom() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_EMAIL,
                    uid = 401L,
                    subject = SWIPE_READ_SUBJECT,
                    from = "Reader <reader@example.com>",
                    body = "Swipe right to toggle read state.",
                    isRead = false,
                ),
            ),
        )

        EmailTestHarness.launchToInbox(device, targetContext)
        val row = device.wait(Until.findObject(By.text(SWIPE_READ_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("swipe-read row missing", row)

        // Swipe right marks unread -> read.
        EmailTestHarness.swipeRowRight(device, row!!)
        assertTrue(
            "swipe right did not mark message as read in Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(
                            targetContext,
                        ).messages
                        .getMessage(ACCOUNT_EMAIL, EmailTestHarness.INBOX_FOLDER, 401L)
                        ?.isRead ==
                        true
                }
            },
        )
        EmailTestHarness.clickText(device, "Unread")
        assertNotNull(
            "Unread chip did not hide newly read message",
            device.wait(Until.findObject(By.text("No matching messages")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Return to All and swipe right again -> marks read back to unread.
        EmailTestHarness.clickText(device, "All")
        val rowAgain = device.wait(Until.findObject(By.text(SWIPE_READ_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("row missing after returning to All", rowAgain)
        EmailTestHarness.swipeRowRight(device, rowAgain!!)
        assertTrue(
            "second swipe right did not mark message back to unread in Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(
                            targetContext,
                        ).messages
                        .getMessage(ACCOUNT_EMAIL, EmailTestHarness.INBOX_FOLDER, 401L)
                        ?.isRead ==
                        false
                }
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun swipeLeft_deleteShowsUndo_andConfirmDeletesWithTombstone() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_EMAIL,
                    uid = 411L,
                    subject = DELETE_TARGET_SUBJECT,
                    from = "Trash <trash@example.com>",
                    body = "Target for swipe-delete and undo.",
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 200L,
                ),
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_EMAIL,
                    uid = 412L,
                    subject = KEEP_SUBJECT,
                    from = "Keeper <keep@example.com>",
                    body = "Remains in inbox.",
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 100L,
                ),
            ),
        )

        EmailTestHarness.launchToInbox(device, targetContext)
        val row = device.wait(Until.findObject(By.text(DELETE_TARGET_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("delete target row missing", row)

        // Swipe left hides row and surfaces "Message deleted" + "Undo".
        EmailTestHarness.swipeRowLeft(device, row!!)
        val undoButton = device.wait(Until.findObject(By.text("Undo")), EmailTestHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("Undo snackbar action never appeared", undoButton)
        assertNotNull(
            "Message deleted snackbar text missing",
            device.findObject(By.text("Message deleted")),
        )
        assertNull(
            "pending-deleted row should be hidden while snackbar shows",
            device.findObject(By.text(DELETE_TARGET_SUBJECT)),
        )

        // Tapping Undo restores the row and leaves Room untouched.
        EmailTestHarness.clickCenter(device, undoButton!!)
        val restoredRow =
            device.wait(
                Until.findObject(By.text(DELETE_TARGET_SUBJECT)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Undo did not restore deleted row", restoredRow)
        runBlocking {
            assertNotNull(
                "Undo should keep message in Room",
                EmailRepository
                    .get(
                        targetContext,
                    ).messages
                    .getMessage(ACCOUNT_EMAIL, EmailTestHarness.INBOX_FOLDER, 411L),
            )
        }

        // Swipe left again and let the short snackbar expire -> commits deletion + tombstone.
        EmailTestHarness.swipeRowLeft(device, restoredRow!!)
        assertNotNull(
            "second delete snackbar never appeared",
            device.wait(Until.findObject(By.text("Message deleted")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "confirmed delete did not remove row and record tombstone in Room",
            EmailTestHarness.waitUntil(timeoutMs = 15_000L) {
                runBlocking {
                    val store = EmailRepository.get(targetContext).messages
                    val gone = store.getMessage(ACCOUNT_EMAIL, EmailTestHarness.INBOX_FOLDER, 411L) == null
                    val tombstoned = 411L in store.getDeletedUids(ACCOUNT_EMAIL, EmailTestHarness.INBOX_FOLDER)
                    gone && tombstoned
                }
            },
        )
        assertNotNull(
            "unrelated message vanished after deleting sibling",
            device.findObject(By.text(KEEP_SUBJECT)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun multiSelect_selectionCountAndBulkMarkReadUnread() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_EMAIL,
                    uid = 421L,
                    subject = BULK_FIRST_SUBJECT,
                    from = "Bulk One <one@example.com>",
                    body = "First bulk item.",
                    isRead = false,
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 200L,
                ),
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_EMAIL,
                    uid = 422L,
                    subject = BULK_SECOND_SUBJECT,
                    from = "Bulk Two <two@example.com>",
                    body = "Second bulk item.",
                    isRead = false,
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 100L,
                ),
            ),
        )

        EmailTestHarness.launchToInbox(device, targetContext)
        val firstRow = device.wait(Until.findObject(By.text(BULK_FIRST_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("first bulk row missing", firstRow)

        // Long-press enters selection mode ("1 selected"), hides FAB.
        firstRow!!.longClick()
        assertNotNull(
            "selection count '1 selected' never appeared",
            device.wait(Until.findObject(By.text("1 selected")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "compose FAB must be hidden while multi-select is active",
            device.findObject(By.desc(EmailTestHarness.ADD_DESC)),
        )

        // Tap second row -> "2 selected".
        EmailTestHarness.clickText(device, BULK_SECOND_SUBJECT)
        assertNotNull(
            "selection count '2 selected' never appeared",
            device.wait(Until.findObject(By.text("2 selected")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Close button clears selection and restores INBOX + compose FAB.
        EmailTestHarness.clickDesc(device, EmailTestHarness.CLOSE_DESC)
        assertNotNull(
            "INBOX title did not return after clearing selection",
            device.wait(Until.findObject(By.text(EmailTestHarness.INBOX_FOLDER)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "compose FAB did not return after clearing selection",
            device.wait(Until.findObject(By.desc(EmailTestHarness.ADD_DESC)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Re-select both rows and bulk mark as read.
        val firstAgain = EmailTestHarness.findFresh(device, By.text(BULK_FIRST_SUBJECT))
        assertNotNull("first row missing before bulk read", firstAgain)
        firstAgain!!.longClick()
        assertNotNull(
            "1 selected missing before bulk read",
            EmailTestHarness.findFresh(device, By.text("1 selected")),
        )
        EmailTestHarness.clickText(device, BULK_SECOND_SUBJECT)
        assertNotNull(
            "2 selected missing before bulk read",
            EmailTestHarness.findFresh(device, By.text("2 selected")),
        )
        EmailTestHarness.clickDesc(device, EmailTestHarness.BULK_MARK_READ_DESC)

        assertTrue(
            "bulk mark as read did not update both rows in Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    val store = EmailRepository.get(targetContext).messages
                    val r1 = store.getMessage(ACCOUNT_EMAIL, EmailTestHarness.INBOX_FOLDER, 421L)?.isRead == true
                    val r2 = store.getMessage(ACCOUNT_EMAIL, EmailTestHarness.INBOX_FOLDER, 422L)?.isRead == true
                    r1 && r2
                }
            },
        )
        assertNotNull(
            "selection mode did not clear after bulk mark read",
            EmailTestHarness.findFresh(device, By.text(EmailTestHarness.INBOX_FOLDER)),
        )

        // Re-select both rows and bulk mark as unread.
        val firstForUnread = EmailTestHarness.findFresh(device, By.text(BULK_FIRST_SUBJECT))
        assertNotNull("first row missing before bulk unread", firstForUnread)
        firstForUnread!!.longClick()
        assertNotNull(
            "1 selected missing before bulk unread",
            EmailTestHarness.findFresh(device, By.text("1 selected")),
        )
        EmailTestHarness.clickText(device, BULK_SECOND_SUBJECT)
        assertNotNull(
            "2 selected missing before bulk unread",
            EmailTestHarness.findFresh(device, By.text("2 selected")),
        )
        EmailTestHarness.clickDesc(device, EmailTestHarness.BULK_MARK_UNREAD_DESC)

        assertTrue(
            "bulk mark as unread did not update both rows in Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    val store = EmailRepository.get(targetContext).messages
                    val u1 = store.getMessage(ACCOUNT_EMAIL, EmailTestHarness.INBOX_FOLDER, 421L)?.isRead == false
                    val u2 = store.getMessage(ACCOUNT_EMAIL, EmailTestHarness.INBOX_FOLDER, 422L)?.isRead == false
                    u1 && u2
                }
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun multiMessageThread_stripQuotedTextDetailsOverflowAndMarkUnread() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_EMAIL,
                    uid = 431L,
                    threadId = "multi-thread-1",
                    subject = MULTI_THREAD_SUBJECT,
                    from = "Alice Older <alice.older@example.com>",
                    body = "Older message main text.\nOn Mon, Alice wrote:\n> Hidden quoted line marker",
                    isRead = true,
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 100L,
                ),
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_EMAIL,
                    uid = 432L,
                    threadId = "multi-thread-1",
                    subject = MULTI_THREAD_SUBJECT,
                    from = "Bob Newer <bob.newer@example.com>",
                    body = "Newer unread reply body marker.",
                    isRead = false,
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 200L,
                ),
            ),
        )

        EmailTestHarness.launchToInbox(device, targetContext)
        EmailTestHarness.clickText(device, MULTI_THREAD_SUBJECT)

        // Thread opens on the unread reply and automatically marks it read in Room.
        assertNotNull(
            "newer unread message body did not open by default",
            device.wait(
                Until.findObject(By.textContains("Newer unread reply body marker")),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertTrue(
            "opening thread did not mark unread message read in Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(
                            targetContext,
                        ).messages
                        .getMessage(ACCOUNT_EMAIL, EmailTestHarness.INBOX_FOLDER, 432L)
                        ?.isRead ==
                        true
                }
            },
        )

        // Tap older sender in ThreadMessageStrip -> switches open message and shows quote toggle.
        EmailTestHarness.clickText(device, "Alice Older")
        assertNotNull(
            "switching strip row did not render collapsed older message body",
            EmailTestHarness.findFresh(device, By.text("Older message main text.")),
        )
        assertNotNull(
            "Show quoted text toggle missing when quotes start collapsed",
            EmailTestHarness.findFresh(device, By.text("Show quoted text")),
        )
        EmailTestHarness.clickText(device, "Show quoted text")
        assertNotNull(
            "expanding quotes did not reveal quoted line in message body",
            EmailTestHarness.findFresh(
                device,
                By.text("Older message main text.\nOn Mon, Alice wrote:\n> Hidden quoted line marker"),
            ),
        )
        EmailTestHarness.clickText(device, "Hide quoted text")
        assertNotNull(
            "collapsing quotes did not restore Show quoted text button",
            EmailTestHarness.findFresh(device, By.text("Show quoted text")),
        )

        // Tap header "to me" -> opens MessageDetailsDialog bottom sheet.
        EmailTestHarness.clickText(device, "to me")
        assertNotNull(
            "MessageDetailsDialog From label missing",
            device.wait(Until.findObject(By.text("From")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "MessageDetailsDialog sender email missing",
            device.wait(Until.findObject(By.text("alice.older@example.com")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "MessageDetailsDialog recipient email missing",
            device.wait(Until.findObject(By.text(ACCOUNT_EMAIL)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        device.pressBack()
        assertTrue(
            "MessageDetailsDialog did not dismiss on Back",
            EmailTestHarness.waitForGone(device, By.text("alice.older@example.com")),
        )

        // Overflow menu offers "Save as .eml".
        EmailTestHarness.clickDesc(device, EmailTestHarness.MORE_DESC)
        assertNotNull(
            "Save as .eml overflow item missing",
            device.wait(Until.findObject(By.text("Save as .eml")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        device.pressBack()

        // Header Mark Unread marks the open message unread and navigates back to INBOX.
        EmailTestHarness.clickDesc(device, EmailTestHarness.MARK_UNREAD_DESC)
        assertNotNull(
            "header Mark Unread did not navigate back to INBOX",
            device.wait(Until.findObject(By.text(EmailTestHarness.INBOX_FOLDER)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "header Mark Unread did not persist isRead=false in Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(
                            targetContext,
                        ).messages
                        .getMessage(ACCOUNT_EMAIL, EmailTestHarness.INBOX_FOLDER, 431L)
                        ?.isRead ==
                        false
                }
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun htmlThread_remoteImagesBlockedBanner_andLoadImagesDismissesIt() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_EMAIL,
                    uid = 441L,
                    subject = HTML_REMOTE_SUBJECT,
                    from = "Digest <digest@example.com>",
                    body =
                        "<html><body><p>Weekly digest</p>" +
                            "<img src=\"https://example.com/pixel.png\" /></body></html>",
                    isHtml = true,
                    isRead = true,
                ),
            ),
        )

        EmailTestHarness.launchToInbox(device, targetContext)
        EmailTestHarness.clickText(device, HTML_REMOTE_SUBJECT)

        assertNotNull(
            "Remote images blocked banner never appeared for HTML mail",
            device.wait(Until.findObject(By.text("Remote images blocked")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.clickText(device, "Load images")
        assertTrue(
            "Remote images blocked banner did not clear after tapping Load images",
            EmailTestHarness.waitForGone(device, By.text("Remote images blocked")),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun thread_snoozeHidesMessageFromInbox() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_EMAIL,
                    uid = 451L,
                    subject = SNOOZE_ACTION_SUBJECT,
                    from = "Reminder <remind@example.com>",
                    body = "Snooze me until tomorrow morning.",
                ),
            ),
        )

        EmailTestHarness.launchToInbox(device, targetContext)
        EmailTestHarness.clickText(device, SNOOZE_ACTION_SUBJECT)

        EmailTestHarness.clickText(device, "Snooze")
        assertNotNull(
            "Later today snooze option missing",
            device.wait(Until.findObject(By.text("Later today (6 PM)")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "In 1 week snooze option missing",
            device.wait(Until.findObject(By.text("In 1 week")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.clickText(device, "Tomorrow (8 AM)")

        assertNotNull(
            "Snooze did not return to INBOX",
            device.wait(Until.findObject(By.text(EmailTestHarness.INBOX_FOLDER)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "snoozed message remained visible in INBOX",
            EmailTestHarness.waitForGone(device, By.text(SNOOZE_ACTION_SUBJECT)),
        )
        assertTrue(
            "snoozedUntil was not persisted in Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    val until =
                        EmailRepository
                            .get(targetContext)
                            .messages
                            .getMessage(ACCOUNT_EMAIL, EmailTestHarness.INBOX_FOLDER, 451L)
                            ?.snoozedUntil ?: 0L
                    until > 0L
                }
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun thread_unsubscribeDialog_andBlockThenUnblockSender() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_EMAIL,
                    uid = 461L,
                    subject = PROMO_SUBJECT,
                    from = "Promo List <promo@example.com>",
                    body = "Newsletter edition with mailto unsubscribe header.",
                    listUnsubscribe = "<mailto:unsub@example.com>",
                ),
            ),
        )

        EmailTestHarness.launchToInbox(device, targetContext)
        EmailTestHarness.clickText(device, PROMO_SUBJECT)

        // Unsubscribe dialog: Cancel dismisses, Confirm opens prefilled Composer.
        val unsubButton = EmailTestHarness.scrollToAndFind(device, By.text("Unsubscribe"))
        assertNotNull("Unsubscribe button missing for message with List-Unsubscribe", unsubButton)
        EmailTestHarness.clickCenter(device, unsubButton!!)
        assertNotNull(
            "Unsubscribe confirmation copy missing",
            device.wait(
                Until.findObject(By.text("Compose an unsubscribe email to unsub@example.com?")),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        EmailTestHarness.clickText(device, "Cancel")
        assertTrue(
            "Unsubscribe dialog did not dismiss on Cancel",
            EmailTestHarness.waitForGone(device, By.text("Compose an unsubscribe email to unsub@example.com?")),
        )

        EmailTestHarness.clickText(device, "Unsubscribe")
        assertNotNull(
            "Unsubscribe dialog did not reopen",
            device.wait(
                Until.findObject(By.text("Compose an unsubscribe email to unsub@example.com?")),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        EmailTestHarness.clickText(device, "Compose")
        assertNotNull(
            "Unsubscribe confirm did not prefill unsubscribe address in Composer",
            device.wait(Until.findObject(By.text("unsub@example.com")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.clickDesc(device, EmailTestHarness.BACK_DESC)
        assertNotNull(
            "backing out of unsubscribe composer did not return to thread",
            device.wait(Until.findObject(By.text(PROMO_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Block sender hides messages from INBOX and persists in BlockedSender table.
        val blockButton = EmailTestHarness.scrollToAndFind(device, By.text("Block sender"))
        assertNotNull("Block sender button missing in thread footer", blockButton)
        EmailTestHarness.clickCenter(device, blockButton!!)
        assertNotNull(
            "Block sender did not return to INBOX",
            device.wait(Until.findObject(By.text(EmailTestHarness.INBOX_FOLDER)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "blocked sender message remained visible in INBOX",
            EmailTestHarness.waitForGone(device, By.text(PROMO_SUBJECT)),
        )
        assertTrue(
            "blocked sender not persisted in Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(targetContext)
                        .accounts
                        .getBlockedSendersFlow()
                        .first()
                        .any { it.address == "promo@example.com" }
                }
            },
        )

        // Unblock in Settings restores the message in INBOX.
        EmailTestHarness.openDrawerItem(device, EmailTestHarness.SETTINGS_LABEL)
        val blockedRow = EmailTestHarness.scrollToAndFind(device, By.text("promo@example.com"))
        assertNotNull("blocked sender missing from Settings", blockedRow)
        val unblockBtn = EmailTestHarness.scrollToAndFind(device, By.text("Unblock"))
        assertNotNull("Unblock button missing in Settings", unblockBtn)
        EmailTestHarness.clickCenter(device, unblockBtn!!)
        assertTrue(
            "Unblock did not delete sender from Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(targetContext)
                        .accounts
                        .getBlockedSendersFlow()
                        .first()
                        .isEmpty()
                }
            },
        )
        assertNotNull(
            "Blocked senders empty state 'None' missing after unblocking",
            EmailTestHarness.scrollToAndFind(device, By.text("None")),
        )
        EmailTestHarness.clickDesc(device, EmailTestHarness.BACK_DESC)
        assertNotNull(
            "unblocked sender message did not reappear in INBOX",
            device.wait(Until.findObject(By.text(PROMO_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        runBlocking {
            assertFalse(
                "blocked sender list should remain empty",
                EmailRepository
                    .get(targetContext)
                    .accounts
                    .getBlockedSendersFlow()
                    .first()
                    .isNotEmpty(),
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val ACCOUNT_EMAIL = "actions.e2e@example.com"
        private const val SWIPE_READ_SUBJECT = "Swipe Read Toggle Subject"
        private const val DELETE_TARGET_SUBJECT = "Swipe Delete Target Subject"
        private const val KEEP_SUBJECT = "Swipe Keep Sibling Subject"
        private const val BULK_FIRST_SUBJECT = "Bulk Select Item One"
        private const val BULK_SECOND_SUBJECT = "Bulk Select Item Two"
        private const val MULTI_THREAD_SUBJECT = "Multi Message Thread Subject"
        private const val HTML_REMOTE_SUBJECT = "HTML Remote Pixel Subject"
        private const val SNOOZE_ACTION_SUBJECT = "Snooze Action Subject"
        private const val PROMO_SUBJECT = "Promo Unsubscribe Block Subject"
    }
}
