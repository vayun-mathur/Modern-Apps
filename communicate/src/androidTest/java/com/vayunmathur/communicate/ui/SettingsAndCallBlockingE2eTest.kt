package com.vayunmathur.communicate.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.communicate.data.CommunicatePrefs
import com.vayunmathur.communicate.domain.CallBlockingMode
import com.vayunmathur.communicate.domain.isNumberBlocked
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E journeys for Communicate's Settings screen (`Route.Settings`), unified
 * Call Blocking dropdown (`Off` / `Block hidden numbers` / `Block non-contacts`),
 * and `AddBlockedNumberDialog` (Cancel, validation, Add, and Unblock confirm).
 */
@RunWith(AndroidJUnit4::class)
class SettingsAndCallBlockingE2eTest {
    private val harness = CommunicateE2eHarness()

    @Before
    fun setup() {
        harness.grantAllPermissions()
        harness.resetCallBlockingPrefs()
    }

    @After
    fun cleanup() {
        harness.resetCallBlockingPrefs()
    }

    @Test
    fun callBlockingDropdown_cyclesAllModesAndPersistsAcrossRelaunch() {
        // Navigate via Messages -> Accounts -> Settings.
        harness.launch()
        harness.clickDesc("Accounts")
        harness.waitText("Accounts")
        harness.scrollToText("Settings")
        harness.clickText("Settings")

        harness.waitText("Settings")
        harness.waitText("Call blocking")
        harness.waitText("Off")
        harness.waitText("Blocked numbers")
        harness.waitText("No numbers blocked")

        // Open Call blocking dropdown and verify all 3 unified options.
        harness.clickText("Call blocking")
        harness.waitText("Off")
        harness.waitText("Block hidden numbers")
        harness.waitText("Block non-contacts")

        // 1. Switch to Block hidden numbers.
        harness.clickText("Block hidden numbers")
        harness.waitText("Block hidden numbers")
        assertTrue(
            "BLOCK_HIDDEN must persist in CommunicatePrefs",
            harness.waitForCondition {
                runBlocking { CommunicatePrefs.get(harness.targetContext).callBlockingModeAwait() } ==
                    CallBlockingMode.BLOCK_HIDDEN
            },
        )

        // 2. Switch to Block non-contacts.
        harness.clickText("Call blocking")
        harness.clickText("Block non-contacts")
        harness.waitText("Block non-contacts")
        assertTrue(
            "BLOCK_NON_CONTACTS must persist in CommunicatePrefs",
            harness.waitForCondition {
                runBlocking { CommunicatePrefs.get(harness.targetContext).callBlockingModeAwait() } ==
                    CallBlockingMode.BLOCK_NON_CONTACTS
            },
        )

        // 3. Relaunch directly into Settings via ACTION_APPLICATION_PREFERENCES and verify persistence.
        harness.launchSettingsViaAppInfo()
        harness.waitText("Settings")
        harness.waitText("Call blocking")
        harness.waitText("Block non-contacts")

        // 4. Switch back to Off.
        harness.clickText("Call blocking")
        harness.clickText("Off")
        harness.waitText("Off")
        assertTrue(
            "OFF must persist in CommunicatePrefs",
            harness.waitForCondition {
                runBlocking { CommunicatePrefs.get(harness.targetContext).callBlockingModeAwait() } ==
                    CallBlockingMode.OFF
            },
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun addBlockedNumberDialog_cancelAddAndUnblockLifecycle() {
        harness.launchSettingsViaAppInfo()
        harness.waitText("Settings")
        harness.waitText("No numbers blocked")

        // 1. Open AddBlockedNumberDialog: confirm is disabled while empty; Cancel leaves list empty.
        harness.clickText("Add blocked number")
        harness.waitText("Phone number")
        val disabledConfirm = harness.waitButtonByText("Block this number")
        assertFalse("Block this number must be disabled when field is empty", disabledConfirm.isEnabled)
        harness.clickText("Cancel")
        assertTrue(
            "AddBlockedNumberDialog did not dismiss on Cancel",
            harness.waitGoneText("Block this number", CommunicateE2eHarness.SHORT_TIMEOUT_MS),
        )
        harness.waitText("No numbers blocked")
        assertTrue(
            "Cancel must leave blocked numbers empty",
            runBlocking { CommunicatePrefs.get(harness.targetContext).blockedNumbersAwait() }.isEmpty(),
        )

        // 2. Add a deterministic blocked number.
        harness.clickText("Add blocked number")
        harness.waitText("Phone number")
        harness.fillField(0, BLOCKED_NUMBER)
        assertTrue(
            "Block this number must enable once digits are entered",
            harness.waitForCondition(CommunicateE2eHarness.SHORT_TIMEOUT_MS) {
                harness.waitButtonByText("Block this number", CommunicateE2eHarness.SHORT_TIMEOUT_MS).isEnabled
            },
        )
        harness.clickText("Block this number")

        harness.waitTextContains(BLOCKED_NUMBER_TAIL)
        assertTrue(
            "added number must persist in CommunicatePrefs",
            harness.waitForCondition {
                val blocked = runBlocking { CommunicatePrefs.get(harness.targetContext).blockedNumbersAwait() }
                isNumberBlocked(BLOCKED_NUMBER, blocked)
            },
        )

        // 3. Tap blocked number -> Unblock confirm dialog -> Cancel keeps it blocked.
        harness.clickTextContains(BLOCKED_NUMBER_TAIL)
        harness.waitText("Stop blocking this number?")
        harness.waitText("Unblock")
        harness.clickText("Cancel")
        harness.waitTextContains(BLOCKED_NUMBER_TAIL)
        assertTrue(
            "cancelling unblock must keep number in CommunicatePrefs",
            isNumberBlocked(
                BLOCKED_NUMBER,
                runBlocking { CommunicatePrefs.get(harness.targetContext).blockedNumbersAwait() },
            ),
        )

        // 4. Tap blocked number -> confirm Unblock -> list returns to "No numbers blocked".
        harness.clickTextContains(BLOCKED_NUMBER_TAIL)
        harness.waitText("Stop blocking this number?")
        harness.clickText("Unblock")

        harness.waitText("No numbers blocked")
        assertTrue(
            "unblocked number must be removed from CommunicatePrefs",
            harness.waitForCondition {
                runBlocking { CommunicatePrefs.get(harness.targetContext).blockedNumbersAwait() }.isEmpty()
            },
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        const val BLOCKED_NUMBER = "+15550194444"
        const val BLOCKED_NUMBER_TAIL = "5550194444"
    }
}
