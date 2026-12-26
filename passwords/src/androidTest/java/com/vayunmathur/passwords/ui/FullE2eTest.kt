package com.vayunmathur.passwords.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full E2E launch test: launches the app, grants every requested permission,
 * and asserts it reaches the biometric gate rather than crashing on launch or
 * leaking vault content before unlock.
 *
 * Passwords is a MaFragmentActivity whose composition defers until
 * `unlockDatabaseWithBiometrics` succeeds (`autoSetContent = false`), so no
 * in-app vault content exists at first paint. On a clean install with no
 * existing vault key the prompt is titled "Setup Secure Database"; when an
 * auth-bound key already exists it is titled "Unlock Database".
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Test
    fun launch_grantsPermissions_showsBiometricGateWithoutLeakingVault() {
        PasswordsE2eHarness.withSecureLockScreen {
            PasswordsE2eHarness.launchMainActivity()

            val gate =
                PasswordsE2eHarness.waitAnyText(
                    PasswordsE2eHarness.SETUP_PROMPT_TITLE,
                    PasswordsE2eHarness.UNLOCK_PROMPT_TITLE,
                    timeoutMs = PasswordsE2eHarness.CONTENT_TIMEOUT_MS,
                )
            assertNotNull(
                "biometric gate never appeared; the app may have crashed on launch",
                gate,
            )

            // No vault UI may render before biometric authentication succeeds.
            assertNull(
                "vault search bar leaked before biometric unlock",
                PasswordsE2eHarness.device.wait(
                    Until.findObject(By.text("Search")),
                    PasswordsE2eHarness.GATE_TIMEOUT_MS,
                ),
            )
            assertNull(
                "vault edit screen leaked before biometric unlock",
                PasswordsE2eHarness.device.findObject(By.text("Add Password")),
            )

            // Still alive in front while gated, then cancels cleanly on Back.
            assertEquals(PasswordsE2eHarness.packageName, PasswordsE2eHarness.device.currentPackageName)
            PasswordsE2eHarness.device.pressBack()
            PasswordsE2eHarness.assertTextGone(gate!!)
        }
    }
}
