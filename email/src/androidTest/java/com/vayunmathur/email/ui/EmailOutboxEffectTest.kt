package com.vayunmathur.email.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.email.data.EmailRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect test for Email outbox fallback: composing against a dead-localhost
 * account fails direct send, queues the message in the Outbox, displays the
 * drawer badge and Outbox row with `Send now`, and deleting the row removes it
 * from both UI (revealing `Outbox is empty`) and Room.
 */
@RunWith(AndroidJUnit4::class)
class EmailOutboxEffectTest {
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
    fun composeAgainstDeadAccount_queuesAndShowsInOutboxUi_thenDeleteRemovesIt() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        EmailTestHarness.launchToInbox(device, targetContext, expectedTitle = EmailTestHarness.INBOX_FOLDER)

        // Compose through the UI: FAB -> Compose, fill To/Subject/Body, send.
        EmailTestHarness.clickDesc(device, EmailTestHarness.ADD_DESC)
        assertNotNull(
            "composer never opened",
            device.wait(Until.findObject(By.text(EmailTestHarness.COMPOSE_TITLE)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.fillLabeledField(device, TO_LABEL, "queue@example.com")
        EmailTestHarness.fillLabeledField(device, SUBJECT_LABEL, OUTBOX_SUBJECT)
        EmailTestHarness.fillComposerBody(device, "queued by the effect test")
        EmailTestHarness.clickDesc(device, EmailTestHarness.SEND_DESC)

        // Direct send fails offline: composer returns to INBOX and queues in Room.
        assertNotNull(
            "inbox never returned after the failed send",
            device.wait(Until.findObject(By.text(EmailTestHarness.INBOX_FOLDER)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "failed send was not queued in the outbox store",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(targetContext)
                        .outbox
                        .getOutbox()
                        .any { it.subject == OUTBOX_SUBJECT }
                }
            },
        )

        // Drawer badge names the queue and opens the Outbox screen.
        EmailTestHarness.openDrawerItemStartingWith(device, EmailTestHarness.OUTBOX_LABEL)
        assertNotNull(
            "queued mail never appeared as an Outbox row",
            device.wait(Until.findObject(By.text(OUTBOX_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Send now action never appeared in Outbox top bar",
            device.wait(Until.findObject(By.text(SEND_NOW_LABEL)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Tapping Send now triggers background retry safely offline.
        EmailTestHarness.clickText(device, SEND_NOW_LABEL)
        assertEquals(packageName, device.currentPackageName)

        // Delete the queued mail from the Outbox UI; UI and Room must agree.
        EmailTestHarness.clickDesc(device, EmailTestHarness.DELETE_DESC)
        assertTrue(
            "deleted mail still shows as an Outbox row",
            EmailTestHarness.waitForGone(device, By.text(OUTBOX_SUBJECT)),
        )
        assertNotNull(
            "empty outbox state never appeared after deleting last row",
            device.wait(Until.findObject(By.text(OUTBOX_EMPTY_TEXT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "deleted mail still in the outbox store",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(targetContext)
                        .outbox
                        .getOutbox()
                        .none { it.subject == OUTBOX_SUBJECT }
                }
            },
        )
        runBlocking {
            assertFalse(
                "outbox store still contains deleted entry",
                EmailRepository
                    .get(targetContext)
                    .outbox
                    .getOutbox()
                    .any { it.subject == OUTBOX_SUBJECT },
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val ACCOUNT_EMAIL = "e2efx@example.com"
        private const val OUTBOX_SUBJECT = "E2EFX Deterministic Queued Mail"
        private const val TO_LABEL = "To"
        private const val SUBJECT_LABEL = "Subject"
        private const val SEND_NOW_LABEL = "Send now"
        private const val OUTBOX_EMPTY_TEXT = "Outbox is empty"
    }
}
