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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for Compose, Reply, Forward, validation gates (`Send` & `Later`),
 * `Cc/Bcc` expansion, `From` sender account picker, schedule-later outbox queuing,
 * and the full Drafts lifecycle (autosave -> reopen -> delete -> empty state).
 */
@RunWith(AndroidJUnit4::class)
class EmailComposeAndDraftsE2eTest {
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
    fun composeValidation_sendAndLaterGates_ccBcc_andSenderPicker() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_ALPHA)
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_BETA)
        EmailTestHarness.launchToInbox(device, targetContext)

        EmailTestHarness.clickDesc(device, EmailTestHarness.ADD_DESC)
        assertNotNull(
            "composer never opened",
            device.wait(Until.findObject(By.text(EmailTestHarness.COMPOSE_TITLE)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Initially empty: both Later and Send are disabled.
        val initialSend =
            device.wait(
                Until.findObject(By.desc(EmailTestHarness.SEND_DESC)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            )
        val initialLater = device.wait(Until.findObject(By.text("Later")), EmailTestHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("Send button missing", initialSend)
        assertNotNull("Later button missing", initialLater)
        EmailTestHarness.assertButtonDisabled(initialSend!!, "Send must start disabled on empty compose")
        EmailTestHarness.assertButtonDisabled(initialLater!!, "Later must start disabled on empty compose")

        // To only: both Later and Send stay disabled.
        EmailTestHarness.fillLabeledField(device, "To", "recipient@example.com")
        val sendToOnly =
            device.wait(
                Until.findObject(By.desc(EmailTestHarness.SEND_DESC)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            )
        val laterToOnly = device.wait(Until.findObject(By.text("Later")), EmailTestHarness.CONTENT_TIMEOUT_MS)
        EmailTestHarness.assertButtonDisabled(sendToOnly!!, "Send must stay disabled with To only")
        EmailTestHarness.assertButtonDisabled(laterToOnly!!, "Later must stay disabled with To only")

        // To + Subject (blank body): Later becomes enabled while Send stays disabled.
        EmailTestHarness.fillLabeledField(device, "Subject", "Validation Gate Subject")
        val sendNoBody =
            device.wait(
                Until.findObject(By.desc(EmailTestHarness.SEND_DESC)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            )
        val laterWithSubject = device.wait(Until.findObject(By.text("Later")), EmailTestHarness.CONTENT_TIMEOUT_MS)
        EmailTestHarness.assertButtonDisabled(sendNoBody!!, "Send must stay disabled while body is blank")
        EmailTestHarness.assertButtonEnabled(laterWithSubject!!, "Later must enable once To + Subject are set")

        // Filling Body enables Send.
        EmailTestHarness.fillComposerBody(device, "Body text unlocks Send.")
        val sendEnabled =
            device.wait(
                Until.findObject(By.desc(EmailTestHarness.SEND_DESC)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            )
        EmailTestHarness.assertButtonEnabled(sendEnabled!!, "Send must enable once recipient and body are set")

        // Toggle Cc/Bcc reveals both fields.
        EmailTestHarness.clickText(device, "Cc/Bcc")
        assertNotNull(
            "Cc field never appeared after tapping Cc/Bcc",
            device.wait(Until.findObject(By.text("Cc")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Bcc field never appeared after tapping Cc/Bcc",
            device.wait(Until.findObject(By.text("Bcc")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.fillLabeledField(device, "Cc", "copy@example.com")

        // Sender picker switches From account from Alpha to Beta.
        val fromRow = device.wait(Until.findObject(By.text(ACCOUNT_ALPHA)), EmailTestHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("From row missing default account", fromRow)
        EmailTestHarness.clickCenter(device, fromRow!!)
        assertNotNull(
            "Select Sender dialog never opened",
            device.wait(Until.findObject(By.text("Select Sender")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.clickText(device, ACCOUNT_BETA)
        assertNotNull(
            "From row did not switch to Beta account",
            device.wait(Until.findObject(By.text(ACCOUNT_BETA)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun replyAndForward_fromThread_prefillComposerFields() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_ALPHA)
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_ALPHA,
                    uid = 501L,
                    subject = THREAD_SUBJECT,
                    from = "Carol <carol@example.com>",
                    body = THREAD_BODY,
                ),
            ),
        )

        EmailTestHarness.launchToInbox(device, targetContext)
        EmailTestHarness.clickText(device, THREAD_SUBJECT)
        assertNotNull(
            "thread body never rendered",
            device.wait(Until.findObject(By.textContains(THREAD_BODY)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Reply pre-fills To and "Re: <subject>".
        val replyButton = EmailTestHarness.scrollToAndFind(device, By.text("Reply"))
        assertNotNull("Reply footer button missing", replyButton)
        EmailTestHarness.clickCenter(device, replyButton!!)
        assertNotNull(
            "Composer never opened from Reply",
            device.wait(Until.findObject(By.text(EmailTestHarness.COMPOSE_TITLE)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Reply did not prefill sender in To",
            device.wait(Until.findObject(By.textContains("carol@example.com")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Reply did not prefill Re: subject",
            device.wait(Until.findObject(By.text("Re: $THREAD_SUBJECT")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.clickDesc(device, EmailTestHarness.BACK_DESC)
        assertNotNull(
            "Back from Reply did not return to thread",
            device.wait(Until.findObject(By.textContains(THREAD_BODY)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Forward pre-fills "Fwd: <subject>" and quoted body.
        val forwardButton = EmailTestHarness.scrollToAndFind(device, By.text("Forward"))
        assertNotNull("Forward footer button missing", forwardButton)
        EmailTestHarness.clickCenter(device, forwardButton!!)
        assertNotNull(
            "Composer never opened from Forward",
            device.wait(Until.findObject(By.text(EmailTestHarness.COMPOSE_TITLE)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Forward did not prefill Fwd: subject",
            device.wait(Until.findObject(By.text("Fwd: $THREAD_SUBJECT")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Forward did not include original message body quote",
            device.wait(Until.findObject(By.textContains(THREAD_BODY)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun draftLifecycle_autosave_resumeInComposer_andDeleteShowsEmptyState() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_ALPHA)
        EmailTestHarness.launchToInbox(device, targetContext)

        EmailTestHarness.clickDesc(device, EmailTestHarness.ADD_DESC)
        assertNotNull(
            "composer never opened",
            device.wait(Until.findObject(By.text(EmailTestHarness.COMPOSE_TITLE)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.fillLabeledField(device, "To", DRAFT_TO)
        EmailTestHarness.fillLabeledField(device, "Subject", DRAFT_SUBJECT)
        EmailTestHarness.fillComposerBody(device, DRAFT_BODY)

        assertTrue(
            "autosaved draft never persisted to Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(targetContext)
                        .outbox
                        .getDraftsFlow()
                        .first()
                        .any { it.subject == DRAFT_SUBJECT && it.to == DRAFT_TO }
                }
            },
        )
        EmailTestHarness.clickDesc(device, EmailTestHarness.BACK_DESC)

        // Open Drafts from drawer and verify row content.
        EmailTestHarness.openDrawerItem(device, EmailTestHarness.DRAFTS_LABEL)
        assertNotNull(
            "Drafts screen did not display saved draft subject",
            EmailTestHarness.findFresh(device, By.text(DRAFT_SUBJECT)),
        )
        assertNotNull(
            "Drafts row missing To recipient summary",
            EmailTestHarness.findFresh(device, By.textContains("To: $DRAFT_TO")),
        )

        // Tap draft row -> resumes in Composer with saved fields intact.
        EmailTestHarness.clickText(device, DRAFT_SUBJECT)
        assertNotNull(
            "resuming draft did not open Composer",
            device.wait(Until.findObject(By.text(EmailTestHarness.COMPOSE_TITLE)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "resumed draft missing saved To",
            device.wait(Until.findObject(By.text(DRAFT_TO)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "resumed draft missing saved Subject",
            device.wait(Until.findObject(By.text(DRAFT_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "resumed draft missing saved Body",
            device.wait(Until.findObject(By.textContains(DRAFT_BODY)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Return to Drafts and delete the draft -> shows "No drafts" and empties Room.
        EmailTestHarness.clickDesc(device, EmailTestHarness.BACK_DESC)
        assertNotNull(
            "Drafts screen did not return after backing out of resumed draft",
            device.wait(Until.findObject(By.text(DRAFT_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.clickDesc(device, EmailTestHarness.DELETE_DESC)
        assertTrue(
            "deleted draft still visible in Drafts UI",
            EmailTestHarness.waitForGone(device, By.text(DRAFT_SUBJECT)),
        )
        assertNotNull(
            "No drafts empty state never appeared after deleting last draft",
            device.wait(Until.findObject(By.text("No drafts")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "deleted draft remained in Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(targetContext)
                        .outbox
                        .getDraftsFlow()
                        .first()
                        .isEmpty()
                }
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun scheduleLater_queuesScheduledEntryInOutbox() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_ALPHA)
        EmailTestHarness.launchToInbox(device, targetContext)

        EmailTestHarness.clickDesc(device, EmailTestHarness.ADD_DESC)
        EmailTestHarness.fillLabeledField(device, "To", "schedule@example.com")
        EmailTestHarness.fillLabeledField(device, "Subject", SCHEDULED_SUBJECT)
        EmailTestHarness.fillComposerBody(device, "Scheduled send body.")

        EmailTestHarness.clickText(device, "Later")
        assertNotNull(
            "In 1 hour schedule option missing",
            device.wait(Until.findObject(By.text("In 1 hour")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "This evening schedule option missing",
            device.wait(Until.findObject(By.text("This evening (6 PM)")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.clickText(device, "Tomorrow (8 AM)")

        assertNotNull(
            "scheduling message did not return to INBOX",
            device.wait(Until.findObject(By.text(EmailTestHarness.INBOX_FOLDER)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "scheduled message not persisted in Outbox with scheduledAt > 0",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(targetContext)
                        .outbox
                        .getOutbox()
                        .any { it.subject == SCHEDULED_SUBJECT && it.scheduledAt > 0L }
                }
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val ACCOUNT_ALPHA = "compose.alpha@example.com"
        private const val ACCOUNT_BETA = "compose.beta@example.com"
        private const val THREAD_SUBJECT = "Project Launch Readiness"
        private const val THREAD_BODY = "Ready for liftoff on schedule."
        private const val DRAFT_TO = "draft.resume@example.com"
        private const val DRAFT_SUBJECT = "Draft Resume Lifecycle Subject"
        private const val DRAFT_BODY = "Draft body preserved across reopen."
        private const val SCHEDULED_SUBJECT = "Scheduled Tomorrow Mail"
    }
}
