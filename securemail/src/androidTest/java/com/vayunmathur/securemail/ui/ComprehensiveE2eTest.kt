package com.vayunmathur.securemail.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E tests covering onboarding input states, synchronous validation,
 * biometric lock gate enforcement with a Keystore-seeded identity, and honest empty
 * states across every folder tab.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {

    private val harness = SecureMailE2eHarness()

    @Test
    fun onboarding_emptyAndPartialInput_keepsClaimDisabled() {
        harness.resetAllState()
        try {
            harness.launch()
            harness.waitText("Set up SecureMail")
            harness.waitText("Your address")

            assertFalse(
                "Claim must be disabled when both fields are empty",
                harness.findButtonContainerByText("Claim address + generate key").isEnabled,
            )

            harness.fillField(0, "e2euser")
            assertFalse(
                "Claim must remain disabled with empty passphrase",
                harness.findButtonContainerByText("Claim address + generate key").isEnabled,
            )

            harness.fillField(0, "")
            harness.fillField(1, "e2e-passphrase-long")
            assertFalse(
                "Claim must remain disabled with empty local part",
                harness.findButtonContainerByText("Claim address + generate key").isEnabled,
            )
            harness.assertForeground()
        } finally {
            harness.resetAllState()
        }
    }

    @Test
    fun onboarding_invalidAddressAndShortPassphrase_showsValidationErrors() {
        harness.resetAllState()
        try {
            harness.launch()
            harness.waitText("Set up SecureMail")

            // Invalid characters / too short local part rejected synchronously.
            harness.fillField(0, "x")
            harness.fillField(1, "valid-passphrase-123")
            harness.clickText("Claim address + generate key")
            harness.waitText("Use 3–64 lowercase letters, digits, dots or dashes.")
            harness.assertTextAbsent("Inbox")

            // Valid local part with < 8-char passphrase rejected synchronously.
            harness.fillField(0, "e2euser")
            harness.fillField(1, "short")
            harness.clickText("Claim address + generate key")
            harness.waitText("Use a passphrase of at least 8 characters.")
            harness.waitText("Set up SecureMail")
            harness.assertTextAbsent("Inbox")
            harness.assertForeground()
        } finally {
            harness.resetAllState()
        }
    }

    @Test
    fun onboarding_validForm_enablesClaimButton() {
        harness.resetAllState()
        try {
            harness.launch()
            harness.waitText("Set up SecureMail")
            harness.fillField(0, "e2euser")
            harness.fillField(1, "e2e-passphrase-long")
            val claimButton = harness.findButtonContainerByText("Claim address + generate key")
            assertTrue("Claim button must be enabled once both inputs are filled", claimButton.isEnabled)
            harness.assertForeground()
        } finally {
            harness.resetAllState()
        }
    }

    @Test
    fun lockGate_seededKeystoreIdentity_showsLockScreenAndBlocksInbox() {
        harness.resetAllState()
        harness.seedLockedAccount()
        try {
            harness.launch()
            // With both MailConfig and KeyManager populated on a headless emulator (no
            // screen lock enrolled), unlockDatabaseWithBiometrics fails gracefully and
            // Navigation must land on Route.Lock rather than exposing Inbox.
            harness.waitText("SecureMail locked")
            harness.waitText("Unlock to read your mail")
            harness.waitText("Unlock")
            harness.assertTextAbsent("No mail yet.")
            harness.assertTextAbsent("Inbox")

            // Tapping Unlock retries biometric auth and remains safely locked on headless device.
            harness.clickText("Unlock")
            harness.waitText("SecureMail locked")
            harness.waitText("Unlock to read your mail")
            harness.assertTextAbsent("Inbox")
            harness.assertForeground()
        } finally {
            harness.resetAllState()
        }
    }

    @Test
    fun allFolderTabs_emptyStates_renderHonestCopy() {
        harness.resetAllState()
        try {
            harness.launchToInbox()
            harness.waitText("No mail yet.")

            harness.clickBottomTab("Spam")
            harness.waitText("No spam.")

            harness.clickBottomTab("Out")
            harness.waitText("Drafts")
            harness.waitText("No drafts.")
            harness.waitText("Outbox")
            harness.waitText("Nothing waiting to send.")
            harness.waitText("Sent")
            harness.waitText("Nothing sent yet.")
            harness.assertTextAbsent("Retry all")

            harness.clickBottomTab("Trash")
            harness.waitText("Trash is empty.")
            harness.assertTextAbsent("Empty trash")

            harness.clickBottomTab("Inbox")
            harness.waitText("No mail yet.")
            harness.assertForeground()
        } finally {
            harness.resetAllState()
        }
    }
}
