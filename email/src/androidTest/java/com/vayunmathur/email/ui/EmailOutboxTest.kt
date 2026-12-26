package com.vayunmathur.email.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.email.data.OutboxEntry
import com.vayunmathur.email.data.OutboxManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Outbox journey: with a seeded account the app opens past the Add Account gate
 * onto the first account's `INBOX`; an entry enqueued through [OutboxManager]
 * shows the `Outbox (1)` drawer badge, renders in OutboxScreen with `Send now`,
 * and persists in Room.
 */
@RunWith(AndroidJUnit4::class)
class EmailOutboxTest {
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
    fun seedAccountAndQueue_showsOutboxBadge() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        runBlocking {
            OutboxManager.enqueue(
                context = targetContext,
                accountEmail = ACCOUNT_EMAIL,
                to = RECIPIENT_EMAIL,
                subject = OUTBOX_SUBJECT,
                body = "queued by journey test",
                initialError = "journey seed",
            )
        }

        EmailTestHarness.launchToInbox(device, targetContext, expectedTitle = EmailTestHarness.INBOX_FOLDER)
        assertNull(
            "add-account gate showing despite seeded account",
            device.wait(
                Until.findObject(By.text(EmailTestHarness.ADD_ACCOUNT_TITLE)),
                EmailTestHarness.GATE_TIMEOUT_MS,
            ),
        )

        // Drawer badge reflects the 1 queued entry and opens OutboxScreen.
        EmailTestHarness.openDrawer(device)
        val badge = EmailTestHarness.scrollInDrawerAndFind(device, By.text(OUTBOX_BADGE_ONE))
        assertNotNull("drawer outbox badge '$OUTBOX_BADGE_ONE' never appeared", badge)
        EmailTestHarness.clickCenter(device, badge!!)

        assertNotNull(
            "seeded outbox subject missing in Outbox screen",
            device.wait(Until.findObject(By.text(OUTBOX_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "From label missing on Outbox row",
            device.wait(Until.findObject(By.text("From $ACCOUNT_EMAIL")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "To label missing on Outbox row",
            device.wait(Until.findObject(By.text("To $RECIPIENT_EMAIL")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Send now action missing when Outbox is non-empty",
            device.wait(Until.findObject(By.text(SEND_NOW_LABEL)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        runBlocking {
            val outbox: List<OutboxEntry> = EmailRepository.get(targetContext).outbox.getOutbox()
            assertTrue("seeded outbox entry missing from Room", outbox.any { it.subject == OUTBOX_SUBJECT })
        }
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val ACCOUNT_EMAIL = "journey@example.com"
        private const val RECIPIENT_EMAIL = "queue@example.com"
        private const val OUTBOX_SUBJECT = "Journey queued send"
        private const val OUTBOX_BADGE_ONE = "Outbox (1)"
        private const val SEND_NOW_LABEL = "Send now"
    }
}
