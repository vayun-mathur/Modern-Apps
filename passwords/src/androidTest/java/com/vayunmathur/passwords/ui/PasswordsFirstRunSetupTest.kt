package com.vayunmathur.passwords.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.library.biometric.BiometricDatabaseHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * First-run Setup (not Unlock): on a clean state with no auth-bound vault key,
 * launching MainActivity must show the "Setup Secure Database" biometric
 * prompt, must not show "Unlock Database", and must never leak vault content
 * before authentication succeeds.
 */
@RunWith(AndroidJUnit4::class)
class PasswordsFirstRunSetupTest {
    @Test
    fun cleanState_showsSetupSecureDatabase_notUnlock() {
        PasswordsE2eHarness.withSecureLockScreen {
            BiometricDatabaseHelper(PasswordsE2eHarness.targetContext).deleteKey()
            PasswordsE2eHarness.launchMainActivity()

            val setup =
                PasswordsE2eHarness.device.wait(
                    Until.findObject(By.text(PasswordsE2eHarness.SETUP_PROMPT_TITLE)),
                    PasswordsE2eHarness.CONTENT_TIMEOUT_MS,
                )
            assertNotNull("first-run Setup Secure Database prompt never appeared", setup)
            assertNull(
                "clean state wrongly showed Unlock Database",
                PasswordsE2eHarness.device.findObject(By.text(PasswordsE2eHarness.UNLOCK_PROMPT_TITLE)),
            )
            assertEquals(PasswordsE2eHarness.packageName, PasswordsE2eHarness.device.currentPackageName)

            // Cancelling the setup prompt finishes silently without leaking vault content.
            PasswordsE2eHarness.device.pressBack()
            PasswordsE2eHarness.assertTextGone(PasswordsE2eHarness.SETUP_PROMPT_TITLE)
            assertNull(
                "vault content leaked after cancelling setup prompt",
                PasswordsE2eHarness.device.findObject(By.text("Search")),
            )
        }
    }

    @Test
    fun vaultContent_notReachableBeforeGate() {
        PasswordsE2eHarness.withSecureLockScreen {
            BiometricDatabaseHelper(PasswordsE2eHarness.targetContext).deleteKey()
            PasswordsE2eHarness.launchMainActivity()

            val gate =
                PasswordsE2eHarness.waitAnyText(
                    PasswordsE2eHarness.SETUP_PROMPT_TITLE,
                    PasswordsE2eHarness.UNLOCK_PROMPT_TITLE,
                )
            assertNotNull("biometric gate never appeared", gate)
            assertNull(
                "vault add screen leaked before biometric gate",
                PasswordsE2eHarness.device.wait(
                    Until.findObject(By.text("Add Password")),
                    PasswordsE2eHarness.GATE_TIMEOUT_MS,
                ),
            )
            assertNull(
                "vault settings leaked before biometric gate",
                PasswordsE2eHarness.device.findObject(By.text("KDBX Sync")),
            )
            assertEquals(PasswordsE2eHarness.packageName, PasswordsE2eHarness.device.currentPackageName)
            PasswordsE2eHarness.device.pressBack()
        }
    }
}
