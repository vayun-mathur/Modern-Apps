package com.vayunmathur.communicate.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core E2E journeys for Communicate: new-message composer entry, explicit
 * default-SMS gate check, and Messages / Dialer / Call logs sibling tabs.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    private val harness = CommunicateE2eHarness()

    @Test
    fun openConversationCompose_assertsComposerAndCancelsCleanly() {
        harness.launch()
        harness.waitAny(*CommunicateE2eHarness.MESSAGES_SURFACES)

        // Open NewMessageDialog via the New message FAB.
        val opened =
            runCatching {
                harness.clickDesc("New message")
                true
            }.getOrDefault(false)
        if (!opened) harness.clickTextIfPresent("New message")

        harness.waitText("New message")
        val field =
            harness.device.wait(
                Until.findObject(By.clazz(CommunicateE2eHarness.EDIT_TEXT)),
                CommunicateE2eHarness.TIMEOUT_MS,
            )
        assertNotNull("compose never rendered an editable search/recipient field", field)

        harness.clickText("Cancel")
        assertNull(
            "New message dialog did not dismiss on Cancel",
            harness.device.wait(Until.findObject(By.text("Cancel")), CommunicateE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun defaultSmsGate_isExplicitSeparateTest_notAMessagingPass() {
        harness.launch()
        val gate =
            harness.device.wait(
                Until.findObject(By.text(CommunicateE2eHarness.DEFAULT_SMS_GATE)),
                8_000L,
            )
        if (gate != null) {
            harness.waitText(CommunicateE2eHarness.DEFAULT_SMS_BUTTON)
        } else {
            harness.waitAny(CommunicateE2eHarness.EMPTY_MESSAGES, CommunicateE2eHarness.MESSAGES_TAB)
        }
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun dialerAndCallLogsTabs_showTheirSurfaces() {
        harness.launch()
        harness.clickText(CommunicateE2eHarness.DIALER_TAB)
        harness.waitAny(*CommunicateE2eHarness.DIALER_SURFACES)

        harness.clickText(CommunicateE2eHarness.CALL_LOGS_TAB)
        harness.waitAny(*CommunicateE2eHarness.CALL_LOG_SURFACES)

        harness.clickText(CommunicateE2eHarness.MESSAGES_TAB)
        harness.waitAny(*CommunicateE2eHarness.MESSAGES_SURFACES)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
