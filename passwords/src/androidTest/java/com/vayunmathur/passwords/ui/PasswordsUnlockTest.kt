package com.vayunmathur.passwords.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.util.Base64
import androidx.core.net.toUri
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.library.biometric.BiometricDatabaseHelper
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.passwords.platform.cable.CableActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Unlock-gate and entry-activity E2E coverage:
 * - Existing auth-bound key launches into "Unlock Database" (not Setup), blocks
 *   vault content before unlock, and preserves stored key state on cancel.
 * - Auxiliary entry points ([CableActivity] with invalid URI and
 *   [PasskeyAuthActivity] with an unknown flow) exit cleanly without crashing.
 */
@RunWith(AndroidJUnit4::class)
class PasswordsUnlockTest {
    @Test
    fun existingVaultKey_showsUnlockDatabasePrompt_andCancelPreservesStoredKey() {
        val ctx = PasswordsE2eHarness.targetContext
        PasswordsE2eHarness.withSecureLockScreen {
            val helper = BiometricDatabaseHelper(ctx)
            helper.deleteKey()
            helper.generateKey()
            val deterministicIv = Base64.encodeToString(ByteArray(12) { it.toByte() }, Base64.NO_WRAP)
            val deterministicCipher = Base64.encodeToString(ByteArray(32) { (it * 7).toByte() }, Base64.NO_WRAP)
            val prefs = ctx.getSharedPreferences("secure_prefs", Context.MODE_PRIVATE)
            prefs
                .edit()
                .putString("passphrase_iv", deterministicIv)
                .putString("encrypted_passphrase", deterministicCipher)
                .commit()
            assertTrue("seeded auth key should be reported generated", helper.isKeyGenerated())

            try {
                PasswordsE2eHarness.launchMainActivity()
                val unlock =
                    PasswordsE2eHarness.device.wait(
                        Until.findObject(By.text(PasswordsE2eHarness.UNLOCK_PROMPT_TITLE)),
                        PasswordsE2eHarness.CONTENT_TIMEOUT_MS,
                    )
                assertNotNull("existing key must show Unlock Database prompt", unlock)
                assertNull(
                    "existing key must not show Setup Secure Database",
                    PasswordsE2eHarness.device.findObject(By.text(PasswordsE2eHarness.SETUP_PROMPT_TITLE)),
                )
                assertNull(
                    "vault search bar leaked before unlock",
                    PasswordsE2eHarness.device.findObject(By.text("Search")),
                )
                assertEquals(PasswordsE2eHarness.packageName, PasswordsE2eHarness.device.currentPackageName)

                PasswordsE2eHarness.device.pressBack()
                PasswordsE2eHarness.assertTextGone(PasswordsE2eHarness.UNLOCK_PROMPT_TITLE)
                assertEquals(
                    "cancelling unlock must preserve stored passphrase ciphertext",
                    deterministicCipher,
                    prefs.getString("encrypted_passphrase", null),
                )
            } finally {
                helper.deleteKey()
            }
        }
    }

    @Test
    fun cableActivity_withNonFidoUri_finishesImmediatelyWithoutCrash() {
        val intent =
            Intent(PasswordsE2eHarness.targetContext, CableActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = "https://example.com/not-fido".toUri()
            }
        ActivityScenario.launch<CableActivity>(intent).use { scenario ->
            val finished =
                PasswordsE2eHarness.waitUntil(PasswordsE2eHarness.SHORT_TIMEOUT_MS) {
                    scenario.state == androidx.lifecycle.Lifecycle.State.DESTROYED
                }
            assertTrue("CableActivity should finish immediately on non-FIDO URI", finished)
        }
    }

    @Test
    fun passkeyAuthActivity_withUnknownFlow_returnsCanceledWhenDbKeyPresent() {
        val ctx = PasswordsE2eHarness.targetContext
        val helper = DatabaseHelper(ctx)
        if (!helper.isKeyGenerated()) {
            helper.storePassphrase("e2e-deterministic-passphrase-001")
        }
        val intent =
            Intent(ctx, PasskeyAuthActivity::class.java).apply {
                putExtra(PasskeyAuthActivity.EXTRA_FLOW, "unknown_flow")
            }
        ActivityScenario.launchActivityForResult<PasskeyAuthActivity>(intent).use { scenario ->
            assertEquals(Activity.RESULT_CANCELED, scenario.result.resultCode)
        }
    }
}
