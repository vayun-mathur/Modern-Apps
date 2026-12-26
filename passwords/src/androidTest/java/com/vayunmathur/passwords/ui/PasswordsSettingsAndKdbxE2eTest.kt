package com.vayunmathur.passwords.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.passwords.sync.KdbxPasswordHelper
import com.vayunmathur.passwords.sync.KdbxSyncSettings
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end UI tests for Settings, Import Passwords source picker, Backup
 * restore confirmation dialog, KDBX Sync controls/file menu, Vault Password
 * dialog (Cancel & Save + reveal toggle), KDBX error states, and Resolve
 * Quarantine dialog (Cancel & Confirm).
 */
@RunWith(AndroidJUnit4::class)
class PasswordsSettingsAndKdbxE2eTest {
    @Before
    fun setUp() {
        PasswordsE2eHarness.resetVaultAndSettings()
    }

    @After
    fun tearDown() {
        PasswordsE2eHarness.resetVaultAndSettings()
    }

    @Test
    fun settings_importMenu_backupRestoreDialogCancel_kdbxFileMenu_andSyncToggle() {
        val ctx = PasswordsE2eHarness.targetContext
        PasswordsE2eHarness.launchUnlockedVault { _, device, _ ->
            PasswordsE2eHarness.clickDesc("Settings")
            PasswordsE2eHarness.waitText("Settings")
            PasswordsE2eHarness.waitText("Import Passwords")
            PasswordsE2eHarness.waitText("Delete the plaintext CSV after importing.")
            PasswordsE2eHarness.waitText("KDBX Sync")
            PasswordsE2eHarness.waitText("Sync with a KDBX file")
            PasswordsE2eHarness.waitText("KDBX file")
            PasswordsE2eHarness.waitText("(none selected)")
            PasswordsE2eHarness.waitText("Vault password")
            PasswordsE2eHarness.waitText("(not set)")
            PasswordsE2eHarness.scrollToText("Last sync")
            PasswordsE2eHarness.scrollToText("Never")
            PasswordsE2eHarness.scrollToText("Sync now")

            // Import Passwords dropdown lists every supported source.
            PasswordsE2eHarness.scrollToText("Import Passwords")
            PasswordsE2eHarness.clickText("Import Passwords")
            for (source in listOf(
                "Bitwarden",
                "Google Chrome",
                "Firefox",
                "LastPass",
                "1Password",
                "Dashlane",
                "Apple Passwords",
                "Proton Pass",
            )) {
                PasswordsE2eHarness.waitText(source)
            }
            device.pressBack()
            PasswordsE2eHarness.assertTextGone("Bitwarden")

            // Restore button in top bar opens overwrite warning dialog; Cancel dismisses it.
            PasswordsE2eHarness.clickDesc("Restore")
            PasswordsE2eHarness.waitText("Import backup?")
            PasswordsE2eHarness.waitText("Continue")
            PasswordsE2eHarness.clickText("Cancel")
            PasswordsE2eHarness.assertTextGone("Import backup?")
            PasswordsE2eHarness.waitText("Settings")

            // KDBX file menu lists Choose existing file and Create new file.
            PasswordsE2eHarness.scrollToText("KDBX file")
            PasswordsE2eHarness.clickText("KDBX file")
            PasswordsE2eHarness.waitText("Choose existing file")
            PasswordsE2eHarness.waitText("Create new file")
            device.pressBack()
            PasswordsE2eHarness.assertTextGone("Choose existing file")

            // Toggling Sync with a KDBX file persists in KdbxSyncSettings.
            PasswordsE2eHarness.scrollToText("Sync with a KDBX file")
            PasswordsE2eHarness.clickText("Sync with a KDBX file")
            assertTrue(
                "KDBX sync toggle should persist enabled = true",
                PasswordsE2eHarness.waitUntil(PasswordsE2eHarness.SHORT_TIMEOUT_MS) {
                    PasswordsE2eHarness.syncIo { KdbxSyncSettings.enabled(ctx) }
                },
            )
            PasswordsE2eHarness.clickText("Sync with a KDBX file")
            assertTrue(
                "KDBX sync toggle should persist enabled = false",
                PasswordsE2eHarness.waitUntil(PasswordsE2eHarness.SHORT_TIMEOUT_MS) {
                    PasswordsE2eHarness.syncIo { !KdbxSyncSettings.enabled(ctx) }
                },
            )
        }
    }

    @Test
    fun vaultPasswordDialog_cancelLeavesUnset_andSavePersistsEncryptedPassphrase() {
        val ctx = PasswordsE2eHarness.targetContext
        PasswordsE2eHarness.launchUnlockedVault { _, device, _ ->
            PasswordsE2eHarness.clickDesc("Settings")
            PasswordsE2eHarness.waitText("Settings")
            PasswordsE2eHarness.scrollToText("Vault password")
            PasswordsE2eHarness.waitText("(not set)")

            // Open VaultPasswordDialog: Save is disabled when blank, Cancel leaves unset.
            PasswordsE2eHarness.clickText("Vault password")
            val saveButton = PasswordsE2eHarness.waitText("Save")
            assertFalse(
                "Save must be disabled when vault password is blank",
                PasswordsE2eHarness.isControlEnabled(saveButton),
            )
            PasswordsE2eHarness.clickText("Cancel")
            PasswordsE2eHarness.assertTextGone("Save")
            PasswordsE2eHarness.waitText("(not set)")
            assertFalse(KdbxPasswordHelper(ctx).isKeyGenerated())

            // Re-open, enter passphrase, reveal/hide it, and Save -> stored encrypted.
            PasswordsE2eHarness.clickText("Vault password")
            PasswordsE2eHarness.waitText("Save")
            val dialogField =
                device.wait(
                    androidx.test.uiautomator.Until
                        .findObject(By.clazz(PasswordsE2eHarness.EDIT_TEXT_CLASS)),
                    PasswordsE2eHarness.CONTENT_TIMEOUT_MS,
                )
            dialogField!!.text = PasswordsE2eHarness.TEST_KDBX_PASSPHRASE
            PasswordsE2eHarness.clickDesc("Visible")
            PasswordsE2eHarness.waitText(PasswordsE2eHarness.TEST_KDBX_PASSPHRASE)
            PasswordsE2eHarness.waitDesc("Hide")
            PasswordsE2eHarness.clickText("Save")

            PasswordsE2eHarness.assertTextGone("Save")
            PasswordsE2eHarness.scrollToText("Saved")
            assertTrue(
                "vault password key should be generated after Save",
                PasswordsE2eHarness.waitUntil(PasswordsE2eHarness.SHORT_TIMEOUT_MS) {
                    KdbxPasswordHelper(ctx).isKeyGenerated()
                },
            )
            assertEquals(
                PasswordsE2eHarness.TEST_KDBX_PASSPHRASE,
                KdbxPasswordHelper(ctx).getPassphrase(),
            )
        }
    }

    @Test
    fun kdbxSyncErrorStates_renderAllMappedMessages() {
        val ctx = PasswordsE2eHarness.targetContext
        PasswordsE2eHarness.launchUnlockedVault { _, _, _ ->
            PasswordsE2eHarness.clickDesc("Settings")
            PasswordsE2eHarness.waitText("Settings")

            PasswordsE2eHarness.syncIo { KdbxSyncSettings.recordFailure(ctx, "file_missing") }
            PasswordsE2eHarness.scrollToText("Could not open KDBX file.")

            PasswordsE2eHarness.syncIo { KdbxSyncSettings.recordFailure(ctx, "wrong_password") }
            PasswordsE2eHarness.scrollToText("Wrong vault password.")

            PasswordsE2eHarness.syncIo { KdbxSyncSettings.recordFailure(ctx, "verify_failed") }
            PasswordsE2eHarness.scrollToText("Vault verification failed; file not written.")

            PasswordsE2eHarness.syncIo { KdbxSyncSettings.recordFailure(ctx, "disk full") }
            PasswordsE2eHarness.scrollToText("Sync failed: disk full")
        }
    }

    @Test
    fun quarantineDialog_cancelPreserves_andConfirmResolvesQuarantine() {
        val ctx = PasswordsE2eHarness.targetContext
        PasswordsE2eHarness.syncIo {
            KdbxSyncSettings.recordQuarantine(ctx, KdbxSyncSettings.QUARANTINE_FOREIGN_DELETE)
        }

        PasswordsE2eHarness.launchUnlockedVault { _, _, _ ->
            PasswordsE2eHarness.clickDesc("Settings")
            PasswordsE2eHarness.waitText("Settings")
            PasswordsE2eHarness.scrollToText("Sync paused: entries missing from file.")
            PasswordsE2eHarness.scrollToText("Review paused sync")

            // Open ResolveQuarantineDialog and Cancel -> quarantine stays active.
            PasswordsE2eHarness.clickText("Review paused sync")
            PasswordsE2eHarness.waitText(
                "Entries missing from sync file (${KdbxSyncSettings.QUARANTINE_FOREIGN_DELETE}). Resume to re-check.",
            )
            PasswordsE2eHarness.waitText("Re-check and resume")
            PasswordsE2eHarness.clickText("Cancel")
            PasswordsE2eHarness.assertTextGone("Re-check and resume")
            PasswordsE2eHarness.scrollToText("Review paused sync")
            assertEquals(
                KdbxSyncSettings.QUARANTINE_FOREIGN_DELETE,
                PasswordsE2eHarness.syncIo { KdbxSyncSettings.quarantineFlow(ctx).first() },
            )

            // Re-open and Confirm -> clears quarantine and hides the quarantine row.
            PasswordsE2eHarness.clickText("Review paused sync")
            PasswordsE2eHarness.waitText("Re-check and resume")
            PasswordsE2eHarness.clickText("Re-check and resume")
            PasswordsE2eHarness.assertTextGone("Re-check and resume")
            assertTrue(
                "confirming quarantine resolution must clear quarantine reason",
                PasswordsE2eHarness.waitUntil(PasswordsE2eHarness.SHORT_TIMEOUT_MS) {
                    PasswordsE2eHarness.syncIo { KdbxSyncSettings.quarantineFlow(ctx).first().isEmpty() }
                },
            )
            PasswordsE2eHarness.assertTextGone("Review paused sync")
        }
    }
}
