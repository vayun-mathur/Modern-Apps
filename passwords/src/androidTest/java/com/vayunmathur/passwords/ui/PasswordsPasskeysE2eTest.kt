package com.vayunmathur.passwords.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.passwords.data.PASSKEY_LINK_DETACHED
import com.vayunmathur.passwords.data.PasswordRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end UI tests for passkey detail screens, automatic vs manual vs
 * detached linking, the PasskeyLinkDialog (empty state, Cancel, and Confirm),
 * and passkey deletion.
 */
@RunWith(AndroidJUnit4::class)
class PasswordsPasskeysE2eTest {
    @Before
    fun setUp() {
        PasswordsE2eHarness.resetVaultAndSettings()
    }

    @After
    fun tearDown() {
        PasswordsE2eHarness.resetVaultAndSettings()
    }

    @Test
    fun autoMatchedPasskey_detailFromPassword_unlink_andReEnableAutoMatch() {
        val repo = PasswordRepository.get(PasswordsE2eHarness.targetContext)
        val passkeySyncId = "e2e00000000000000000000000000201"
        PasswordsE2eHarness.syncIo {
            repo.upsertPassword(PasswordsE2eHarness.samplePassword())
            repo.upsertPasskey(
                PasswordsE2eHarness.samplePasskey(
                    rpId = "github.com",
                    rpName = "GitHub Passkey",
                    credentialId = "cred_github_0123456789abcdef_long",
                    userName = "octocat",
                    userDisplayName = "The Octocat",
                    syncId = passkeySyncId,
                ),
            )
        }

        PasswordsE2eHarness.launchUnlockedVault(expectedVisibleText = "GitHub") { _, _, _ ->
            PasswordsE2eHarness.clickText("GitHub")
            PasswordsE2eHarness.scrollToText("Passkeys")
            PasswordsE2eHarness.scrollToText("GitHub Passkey")
            PasswordsE2eHarness.clickText("GitHub Passkey")

            // Verify passkey detail cards and auto-matched link state.
            PasswordsE2eHarness.waitText("Linked Entry")
            PasswordsE2eHarness.waitText("GitHub")
            PasswordsE2eHarness.waitText("Matched automatically")
            PasswordsE2eHarness.waitText("Unlink")

            PasswordsE2eHarness.scrollToText("Relying Party ID")
            PasswordsE2eHarness.scrollToText("github.com")
            PasswordsE2eHarness.scrollToText("User Name")
            PasswordsE2eHarness.scrollToText("octocat")
            PasswordsE2eHarness.scrollToText("Display Name")
            PasswordsE2eHarness.scrollToText("The Octocat")
            PasswordsE2eHarness.scrollToText("Credential ID")
            PasswordsE2eHarness.scrollToText("cred_github_01234567…")
            PasswordsE2eHarness.scrollToText("Created")
            PasswordsE2eHarness.scrollToText("Last Used")

            // Unlink -> transitions to detached state and persists PASSKEY_LINK_DETACHED.
            PasswordsE2eHarness.scrollToText("Unlink")
            PasswordsE2eHarness.clickText("Unlink")
            PasswordsE2eHarness.waitText("Passkey unlinked")
            PasswordsE2eHarness.waitText("Unlinked (auto-match off)")
            PasswordsE2eHarness.waitText("Link to entry")
            PasswordsE2eHarness.waitText("Match automatically")
            assertTrue(
                "unlink should persist detached link marker",
                PasswordsE2eHarness.waitUntil(PasswordsE2eHarness.SHORT_TIMEOUT_MS) {
                    PasswordsE2eHarness.syncIo {
                        repo.getPasskeyBySyncId(passkeySyncId)?.linkedPasswordSyncId == PASSKEY_LINK_DETACHED
                    }
                },
            )

            // Match automatically -> restores automatic match to GitHub.
            PasswordsE2eHarness.clickText("Match automatically")
            PasswordsE2eHarness.waitText("Matched automatically")
            PasswordsE2eHarness.waitText("GitHub")
            assertTrue(
                "re-enabling auto-match should clear linkedPasswordSyncId",
                PasswordsE2eHarness.waitUntil(PasswordsE2eHarness.SHORT_TIMEOUT_MS) {
                    PasswordsE2eHarness.syncIo {
                        repo.getPasskeyBySyncId(passkeySyncId)?.linkedPasswordSyncId == null
                    }
                },
            )
        }
    }

    @Test
    fun standalonePasskey_linkDialogCancelAndConfirm_andDelete() {
        val repo = PasswordRepository.get(PasswordsE2eHarness.targetContext)
        val password = PasswordsE2eHarness.samplePassword()
        val passkeySyncId = "e2e00000000000000000000000000202"
        PasswordsE2eHarness.syncIo {
            repo.upsertPassword(password)
            repo.upsertPasskey(
                PasswordsE2eHarness.samplePasskey(
                    rpId = "sso.example.org",
                    rpName = "Acme SSO",
                    credentialId = "cred_acme_sso_short",
                    userName = "alice",
                    userDisplayName = "Alice Example",
                    syncId = passkeySyncId,
                ),
            )
        }

        PasswordsE2eHarness.launchUnlockedVault(expectedVisibleText = "Acme SSO") { _, _, _ ->
            PasswordsE2eHarness.clickText("Acme SSO")
            PasswordsE2eHarness.waitText("Not linked")
            PasswordsE2eHarness.waitText("Link to entry")

            // Open PasskeyLinkDialog and Cancel -> link state unchanged.
            PasswordsE2eHarness.clickText("Link to entry")
            PasswordsE2eHarness.waitText("Cancel")
            PasswordsE2eHarness.waitText("GitHub")
            PasswordsE2eHarness.clickText("Cancel")
            PasswordsE2eHarness.waitText("Not linked")
            assertEquals(
                null,
                PasswordsE2eHarness.syncIo { repo.getPasskeyBySyncId(passkeySyncId)?.linkedPasswordSyncId },
            )

            // Re-open PasskeyLinkDialog and Confirm -> manually links to GitHub.
            PasswordsE2eHarness.clickText("Link to entry")
            PasswordsE2eHarness.waitText("GitHub")
            PasswordsE2eHarness.clickText("GitHub")
            PasswordsE2eHarness.waitText("Linked to GitHub")
            PasswordsE2eHarness.waitText("Linked by you")
            PasswordsE2eHarness.waitText("Unlink")
            assertTrue(
                "manual link must persist target password syncId",
                PasswordsE2eHarness.waitUntil(PasswordsE2eHarness.SHORT_TIMEOUT_MS) {
                    PasswordsE2eHarness.syncIo {
                        repo.getPasskeyBySyncId(passkeySyncId)?.linkedPasswordSyncId == password.syncId
                    }
                },
            )

            // Delete removes the passkey and returns to Menu.
            PasswordsE2eHarness.clickDesc("Delete")
            PasswordsE2eHarness.waitText("Search")
            PasswordsE2eHarness.assertTextGone("Acme SSO")
            assertTrue(
                "deleted passkey must be removed from vault",
                PasswordsE2eHarness.waitUntil(PasswordsE2eHarness.SHORT_TIMEOUT_MS) {
                    PasswordsE2eHarness.syncIo { repo.getAllPasskeys().isEmpty() }
                },
            )
        }
    }

    @Test
    fun passkeyLinkDialog_emptyVaultShowsEmptyState_andCancelDismisses() {
        val repo = PasswordRepository.get(PasswordsE2eHarness.targetContext)
        PasswordsE2eHarness.syncIo {
            repo.upsertPasskey(
                PasswordsE2eHarness.samplePasskey(
                    rpId = "solo.example.org",
                    rpName = "Solo Passkey",
                    userName = "solo-user",
                    syncId = "e2e00000000000000000000000000203",
                ),
            )
        }

        PasswordsE2eHarness.launchUnlockedVault(expectedVisibleText = "Solo Passkey") { _, _, _ ->
            PasswordsE2eHarness.clickText("Solo Passkey")
            PasswordsE2eHarness.waitText("Not linked")
            PasswordsE2eHarness.clickText("Link to entry")
            PasswordsE2eHarness.waitText("No entries to link to")
            PasswordsE2eHarness.clickText("Cancel")
            PasswordsE2eHarness.assertTextGone("No entries to link to")
            PasswordsE2eHarness.waitText("Not linked")
        }
    }
}
