package com.vayunmathur.communicate.ui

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
 * Feature-gap E2E journeys for `:communicate`:
 * - Dialer tab: T9 digit typing, contact filtering, no-match state, Backspace & Clear (or honest default-dialer gate).
 * - Call logs tab: empty/populated surface or honest default-dialer/permission gate.
 * - Accounts screen: SIM, Google Voice, Settings entry, and dev line rows when enabled.
 * - NewMessagePicker: contact search, raw-number `"Send to ..."` row, Group mode toggle, and Cancel / draft Send gate.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    private val harness = CommunicateE2eHarness()

    @Before
    fun setup() {
        harness.grantAllPermissions()
        cleanup()
        harness.seedContact(ALICE_NAME, ALICE_PHONE)
        harness.seedContact(BOB_NAME, BOB_PHONE)
    }

    @After
    fun cleanup() {
        harness.deleteContactsNamed(ALICE_NAME)
        harness.deleteContactsNamed(BOB_NAME)
    }

    @Test
    fun dialer_typeDigitsFilterContactsBackspaceAndClear_orHonestDialerGate() {
        harness.launch()
        harness.clickText(CommunicateE2eHarness.DIALER_TAB)

        val seen = harness.waitAny(*CommunicateE2eHarness.DIALER_SURFACES)
        if (seen == CommunicateE2eHarness.DEFAULT_DIALER_GATE) {
            harness.waitText(CommunicateE2eHarness.DEFAULT_DIALER_BUTTON)
            assertEquals(harness.packageName, harness.device.currentPackageName)
            return
        }

        // DialPad is active: seeded contacts appear and digits filter them via T9/number match.
        harness.waitText("Phone number")
        harness.waitText(ALICE_NAME)

        // Type unique trailing digits of Alice's phone ("0171111").
        for (digit in listOf("0", "1", "7", "1")) {
            harness.clickText(digit)
        }
        harness.waitText("0171")
        harness.waitText(ALICE_NAME)
        assertNull(
            "non-matching contact should be filtered out by dialer digits",
            harness.device.wait(Until.findObject(By.text(BOB_NAME)), 2_000L),
        )

        // Backspace trims the last digit.
        harness.clickDesc("Backspace")
        harness.waitText("017")

        // Clear resets back to the placeholder.
        harness.clickText("Clear")
        harness.waitText("Phone number")

        // Non-matching digits show the honest no-match empty state.
        for (digit in listOf("9", "9", "9", "9", "9", "9")) {
            harness.clickText(digit)
        }
        harness.waitText("No contacts match those keys")
        harness.clickText("Clear")
        harness.waitText("Phone number")

        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun callLogsTab_showsCallLogsSurfaceOrHonestGate() {
        harness.launch()
        harness.clickText(CommunicateE2eHarness.CALL_LOGS_TAB)
        harness.waitAny(*CommunicateE2eHarness.CALL_LOG_SURFACES)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun accounts_openFromMessages_showsLineRowsAndSettingsEntry() {
        harness.launch()
        harness.clickDesc("Accounts")

        harness.waitText("Accounts")
        harness.waitText("SIM")
        harness.waitText("Google Voice")
        harness.waitAny("Not signed in", "Sign in", "Sign out")

        // Settings entry (Call blocking) lives at the bottom of AccountsScreen.
        harness.scrollToText("Settings")
        harness.waitText("Call blocking")
        harness.clickText("Settings")
        harness.waitText("Blocked numbers")
        harness.clickDesc("Back")
        harness.waitText("Accounts")

        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun newMessage_searchContactsGroupToggleAndSendGate() {
        harness.launch()
        harness.clickDesc("New message")
        harness.waitText("New message")

        // Search filters seeded contacts by name.
        harness.fillField(0, ALICE_NAME)
        harness.waitText(ALICE_NAME)
        assertTrue(
            "non-matching contact should vanish in NewMessagePicker search",
            harness.waitGoneText(BOB_NAME, 2_000L),
        )

        // If the Group switch is available (SIM/dev line present), verify Group mode toggle.
        val groupToggle = harness.device.findObject(By.text("Group"))
        if (groupToggle != null) {
            harness.clickText("Group")
            harness.waitText("New group")
            harness.waitText("Create")
            harness.clickText("Group")
            harness.waitText("New message")
        }

        // A raw number not in contacts offers a "Send to <number>" row.
        harness.fillField(0, "5550101234")
        harness.clickTextContains("Send to")

        // Without a selectable line (no SIM, GV signed out) the picker honestly stays open.
        val sendButton = harness.device.wait(Until.findObject(By.desc("Send message")), 6_000L)
        if (sendButton == null) {
            assertNotNull(
                "picker closed without opening a conversation",
                harness.device.wait(Until.findObject(By.text("New message")), CommunicateE2eHarness.SHORT_TIMEOUT_MS),
            )
            harness.clickText("Cancel")
            assertEquals(harness.packageName, harness.device.currentPackageName)
            return
        }

        // ConversationComposeRow: Send is disabled while empty and enabled once text is typed.
        assertFalse(
            "Send must be disabled with an empty draft",
            harness.waitButtonByDesc("Send message", CommunicateE2eHarness.SHORT_TIMEOUT_MS).isEnabled,
        )
        harness.fillField(0, "E2E hello")
        harness.waitTextContains("E2E hello")
        assertTrue(
            "Send must enable once a body is typed",
            harness.waitForCondition(CommunicateE2eHarness.SHORT_TIMEOUT_MS) {
                harness.waitButtonByDesc("Send message", CommunicateE2eHarness.SHORT_TIMEOUT_MS).isEnabled
            },
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        const val ALICE_NAME = "E2ECommAlice"
        const val ALICE_PHONE = "5550171111"
        const val BOB_NAME = "E2ECommBob"
        const val BOB_PHONE = "5550172222"
    }
}
