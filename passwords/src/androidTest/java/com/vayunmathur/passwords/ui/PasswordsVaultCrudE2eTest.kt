package com.vayunmathur.passwords.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.passwords.data.PasswordRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * End-to-end UI tests for the unlocked vault covering empty state, search and
 * filter, create/edit/delete entry flows (Cancel and Confirm), form validation,
 * password reveal/hide, clipboard copy of every field, and live TOTP copy.
 */
@RunWith(AndroidJUnit4::class)
class PasswordsVaultCrudE2eTest {
    @Before
    fun setUp() {
        PasswordsE2eHarness.resetVaultAndSettings()
        PasswordsE2eHarness.clearClipboard()
    }

    @After
    fun tearDown() {
        PasswordsE2eHarness.resetVaultAndSettings()
        PasswordsE2eHarness.clearClipboard()
    }

    @Test
    fun emptyVault_showsSearchSettingsAndAddFab() {
        PasswordsE2eHarness.launchUnlockedVault { _, device, _ ->
            PasswordsE2eHarness.waitText("Search")
            PasswordsE2eHarness.waitDesc("Settings")
            PasswordsE2eHarness.waitDesc("Add")
            assertNull("empty vault must not list entries", device.findObject(By.text("GitHub")))
            assertEquals(PasswordsE2eHarness.packageName, device.currentPackageName)
        }
    }

    @Test
    fun createPassword_validation_cancelDiscardsDraft_andFullCreatePersists() {
        val repo = PasswordRepository.get(PasswordsE2eHarness.targetContext)
        PasswordsE2eHarness.launchUnlockedVault { _, device, _ ->
            // Open Add Password and verify blank-name validation blocks save.
            PasswordsE2eHarness.clickDesc("Add")
            PasswordsE2eHarness.waitText("Add Password")
            PasswordsE2eHarness.clickText("Save")
            PasswordsE2eHarness.waitText("Name cannot be empty")
            assertEquals(0, PasswordsE2eHarness.syncIo { repo.getAllPasswords().size })

            // Type partial data then navigate Back (Cancel) -> draft discarded.
            PasswordsE2eHarness.setFieldByLabel("Name", "Abandoned Entry")
            PasswordsE2eHarness.setFieldByLabel("Password", "TempSecret123")
            PasswordsE2eHarness.clickDesc("Back")
            PasswordsE2eHarness.waitText("Search")
            assertEquals(0, PasswordsE2eHarness.syncIo { repo.getAllPasswords().size })

            // Re-open Add Password -> abandoned draft must be gone.
            PasswordsE2eHarness.clickDesc("Add")
            PasswordsE2eHarness.waitText("Add Password")
            assertNull(
                "abandoned draft leaked into fresh Add Password form",
                device.findObject(By.text("Abandoned Entry")),
            )

            // Fill every field, toggle password Show/Hide, validate websites, and save.
            PasswordsE2eHarness.setFieldByLabel("Name", "GitHub")
            PasswordsE2eHarness.setFieldByLabel("Username", "octocat")
            PasswordsE2eHarness.setFieldByLabel("Email", "octo@example.com")
            PasswordsE2eHarness.setFieldByLabel("Password", "Hunter2!Secret")
            PasswordsE2eHarness.scrollToText("Show")
            PasswordsE2eHarness.clickText("Show")
            PasswordsE2eHarness.waitText("Hide")
            PasswordsE2eHarness.waitText("Hunter2!Secret")
            PasswordsE2eHarness.clickText("Hide")
            PasswordsE2eHarness.waitText("Show")

            PasswordsE2eHarness.setFieldByLabel("TOTP Secret", PasswordsE2eHarness.TEST_TOTP_SECRET)
            PasswordsE2eHarness.setFieldByLabel("Note", "Primary dev account")

            // Invalid website with spaces is rejected with an inline error.
            PasswordsE2eHarness.setFieldByLabel("Add website", "bad site.com")
            PasswordsE2eHarness.clickDesc("Add")
            PasswordsE2eHarness.scrollToText("Enter a website without spaces, e.g. example.com")

            // Valid website chips can be added and individually removed.
            PasswordsE2eHarness.setFieldByLabel("Add website", "github.com")
            PasswordsE2eHarness.clickDesc("Add")
            PasswordsE2eHarness.scrollToDescContains("Remove github.com")

            PasswordsE2eHarness.setFieldByLabel("Add website", "gist.github.com")
            PasswordsE2eHarness.clickDesc("Add")
            PasswordsE2eHarness.scrollToDescContains("Remove gist.github.com")
            PasswordsE2eHarness.clickDescContains("Remove gist.github.com")
            PasswordsE2eHarness.assertTextGone("gist.github.com")

            // Pending text left in Add website is deliberately NOT committed by Save.
            PasswordsE2eHarness.setFieldByLabel("Add website", "pending.example.com")
            PasswordsE2eHarness.clickText("Save")

            // Lands on PasswordPage for the newly created entry.
            PasswordsE2eHarness.waitText("GitHub")
            PasswordsE2eHarness.waitDesc("Edit")
            val persisted = PasswordsE2eHarness.syncIo { repo.getAllPasswords() }
            assertEquals(1, persisted.size)
            val saved = persisted.single()
            assertEquals("GitHub", saved.name)
            assertEquals("octocat", saved.username)
            assertEquals("octo@example.com", saved.email)
            assertEquals("Hunter2!Secret", saved.password)
            assertEquals(PasswordsE2eHarness.TEST_TOTP_SECRET, saved.totpSecret)
            assertEquals("Primary dev account", saved.note)
            assertEquals(listOf("github.com"), saved.websites)

            PasswordsE2eHarness.scrollToText("github.com")
            assertNull(
                "uncommitted pending website must not appear on detail page",
                device.findObject(By.text("pending.example.com")),
            )
        }
    }

    @Test
    fun passwordDetail_revealHide_copyAllFields_totpCopyAndEmptySections() {
        val repo = PasswordRepository.get(PasswordsE2eHarness.targetContext)
        PasswordsE2eHarness.syncIo {
            repo.upsertPassword(PasswordsE2eHarness.samplePassword())
            repo.upsertPassword(
                PasswordsE2eHarness.samplePassword(
                    name = "Minimal Vault",
                    username = "",
                    email = "",
                    password = "OnlyPass99",
                    note = "",
                    totpSecret = null,
                    websites = emptyList(),
                    syncId = "e2e00000000000000000000000000002",
                ),
            )
        }

        PasswordsE2eHarness.launchUnlockedVault(expectedVisibleText = "GitHub") { _, device, _ ->
            PasswordsE2eHarness.clickText("GitHub")
            PasswordsE2eHarness.waitDesc("Edit")

            // Password is masked by default, reveals on toggle, and masks again.
            val masked = "•".repeat("Hunter2!Secret".length)
            PasswordsE2eHarness.scrollToText(masked)
            assertNull("plaintext password must be masked initially", device.findObject(By.text("Hunter2!Secret")))
            PasswordsE2eHarness.scrollToDescContains("Password hidden")
            PasswordsE2eHarness.clickDescContains("Password hidden")
            PasswordsE2eHarness.waitText("Hunter2!Secret")
            PasswordsE2eHarness.waitDescContains("Password visible")
            PasswordsE2eHarness.clickDescContains("Password visible")
            PasswordsE2eHarness.waitText(masked)

            // Copy Username, Email, Password, TOTP code, and Note to clipboard.
            PasswordsE2eHarness.scrollToDescContains("Copy Username")
            PasswordsE2eHarness.clickDescContains("Copy Username")
            assertEquals("octocat", PasswordsE2eHarness.readClipboardText())

            PasswordsE2eHarness.scrollToDescContains("Copy Email")
            PasswordsE2eHarness.clickDescContains("Copy Email")
            assertEquals("octo@example.com", PasswordsE2eHarness.readClipboardText())

            PasswordsE2eHarness.scrollToDescContains("Copy Password")
            PasswordsE2eHarness.clickDescContains("Copy Password")
            assertEquals("Hunter2!Secret", PasswordsE2eHarness.readClipboardText())

            PasswordsE2eHarness.scrollToText("TOTP")
            PasswordsE2eHarness.scrollToTextContains("Refreshes in")
            PasswordsE2eHarness.scrollToDescContains("Copy TOTP code")
            PasswordsE2eHarness.clickDescContains("Copy TOTP code")
            PasswordsE2eHarness.waitText("TOTP copied")
            val copiedTotp = PasswordsE2eHarness.readClipboardText().orEmpty()
            assertTrue("expected 6-digit TOTP code, got '$copiedTotp'", copiedTotp.matches(Regex("\\d{6}")))

            PasswordsE2eHarness.scrollToText("Primary dev account")
            PasswordsE2eHarness.scrollToDescContains("Copy Note")
            PasswordsE2eHarness.clickDescContains("Copy Note")
            assertEquals("Primary dev account", PasswordsE2eHarness.readClipboardText())

            PasswordsE2eHarness.scrollToText("Websites")
            PasswordsE2eHarness.scrollToText("github.com")
            PasswordsE2eHarness.scrollToText("https://gist.github.com")

            // Return to menu and open minimal entry to verify empty-section states.
            PasswordsE2eHarness.clickDesc("Back")
            PasswordsE2eHarness.waitText("Minimal Vault")
            PasswordsE2eHarness.clickText("Minimal Vault")
            PasswordsE2eHarness.waitText("(no user)")
            PasswordsE2eHarness.scrollToText("(not configured)")
            PasswordsE2eHarness.scrollToText("(none)")
        }
    }

    @Test
    fun editPassword_cancelPreserves_savePersists_andDeleteRemovesEntry() {
        val repo = PasswordRepository.get(PasswordsE2eHarness.targetContext)
        PasswordsE2eHarness.syncIo {
            repo.upsertPassword(PasswordsE2eHarness.samplePassword())
        }

        PasswordsE2eHarness.launchUnlockedVault(expectedVisibleText = "GitHub") { _, _, _ ->
            PasswordsE2eHarness.clickText("GitHub")
            PasswordsE2eHarness.waitDesc("Edit")

            // Edit then cancel via Back -> persisted entry stays unchanged.
            PasswordsE2eHarness.clickDesc("Edit")
            PasswordsE2eHarness.waitText("Edit Password")
            PasswordsE2eHarness.setFieldByLabel("Name", "GitHub Cancelled")
            PasswordsE2eHarness.clickDesc("Back")
            PasswordsE2eHarness.waitText("GitHub")
            assertEquals(
                "GitHub",
                PasswordsE2eHarness.syncIo { repo.getAllPasswords().single().name },
            )

            // Edit and Save -> updated fields show on detail page and persist.
            PasswordsE2eHarness.clickDesc("Edit")
            PasswordsE2eHarness.waitText("Edit Password")
            PasswordsE2eHarness.setFieldByLabel("Name", "GitHub Work")
            PasswordsE2eHarness.setFieldByLabel("Username", "octocat-work")
            PasswordsE2eHarness.clickText("Save")
            PasswordsE2eHarness.waitText("GitHub Work")
            PasswordsE2eHarness.waitText("octocat-work")
            val updated = PasswordsE2eHarness.syncIo { repo.getAllPasswords().single() }
            assertEquals("GitHub Work", updated.name)
            assertEquals("octocat-work", updated.username)

            // Delete removes entry from UI and database.
            PasswordsE2eHarness.clickDesc("Delete")
            PasswordsE2eHarness.waitText("Search")
            PasswordsE2eHarness.assertTextGone("GitHub Work")
            assertTrue(
                "deleted entry must be absent from vault",
                PasswordsE2eHarness.waitUntil(PasswordsE2eHarness.SHORT_TIMEOUT_MS) {
                    PasswordsE2eHarness.syncIo { repo.getAllPasswords().isEmpty() }
                },
            )
        }
    }

    @Test
    fun menuSearch_filtersAcrossFieldsAndPasskeys_clearsViaButtonAndBack_andCopiesTotp() {
        val repo = PasswordRepository.get(PasswordsE2eHarness.targetContext)
        PasswordsE2eHarness.syncIo {
            repo.upsertPassword(PasswordsE2eHarness.samplePassword())
            repo.upsertPassword(
                PasswordsE2eHarness.samplePassword(
                    name = "Stripe Billing",
                    username = "",
                    email = "billing@acme.test",
                    password = "StripePass!1",
                    note = "",
                    totpSecret = null,
                    websites = listOf("dashboard.stripe.com"),
                    syncId = "e2e00000000000000000000000000003",
                ),
            )
            repo.upsertPassword(
                PasswordsE2eHarness.samplePassword(
                    name = "Local Bank",
                    username = "bankuser",
                    email = "",
                    password = "BankPass!2",
                    note = "",
                    totpSecret = null,
                    websites = listOf("bank.example"),
                    syncId = "e2e00000000000000000000000000004",
                ),
            )
            // Auto-matched passkey merges onto GitHub rather than showing standalone.
            repo.upsertPasskey(
                PasswordsE2eHarness.samplePasskey(
                    rpId = "github.com",
                    rpName = "GitHub Key",
                    userName = "octocat",
                    syncId = "e2e00000000000000000000000000102",
                ),
            )
            // Standalone passkey appears as its own row.
            repo.upsertPasskey(
                PasswordsE2eHarness.samplePasskey(
                    rpId = "sso.acme.org",
                    rpName = "WebAuthn Vault",
                    userName = "sso-admin",
                    syncId = "e2e00000000000000000000000000103",
                ),
            )
        }

        PasswordsE2eHarness.launchUnlockedVault(expectedVisibleText = "GitHub") { _, device, _ ->
            PasswordsE2eHarness.waitText("Stripe Billing")
            PasswordsE2eHarness.waitText("Local Bank")
            PasswordsE2eHarness.waitText("WebAuthn Vault")
            assertNull(
                "auto-matched passkey should merge into password row, not render standalone",
                device.findObject(By.text("GitHub Key")),
            )

            // Copy TOTP directly from the Menu row trailing code button.
            val totpNode =
                device.wait(
                    androidx.test.uiautomator.Until
                        .findObject(By.text(Pattern.compile("\\d{6}"))),
                    PasswordsE2eHarness.CONTENT_TIMEOUT_MS,
                )
            assertNotNull("live 6-digit TOTP code must render on menu row", totpNode)
            val bounds = totpNode!!.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
            SystemClock.sleep(PasswordsE2eHarness.SETTLE_MS)
            val menuCopiedTotp = PasswordsE2eHarness.readClipboardText().orEmpty()
            assertTrue(
                "clicking menu TOTP code should copy 6 digits, got '$menuCopiedTotp'",
                menuCopiedTotp.matches(Regex("\\d{6}")),
            )

            // Filter by entry name and clear via trailing Close icon.
            val searchField = device.findObjects(By.clazz(PasswordsE2eHarness.EDIT_TEXT_CLASS)).first()
            searchField.text = "Stripe"
            PasswordsE2eHarness.waitText("Stripe Billing")
            PasswordsE2eHarness.assertTextGone("GitHub")
            PasswordsE2eHarness.assertTextGone("Local Bank")
            PasswordsE2eHarness.clickDesc("Close")
            PasswordsE2eHarness.waitText("GitHub")
            PasswordsE2eHarness.waitText("Local Bank")

            // Filter by website, email, merged passkey RP name, standalone passkey user, and no-match.
            device.findObjects(By.clazz(PasswordsE2eHarness.EDIT_TEXT_CLASS)).first().text = "bank.example"
            PasswordsE2eHarness.waitText("Local Bank")
            PasswordsE2eHarness.assertTextGone("Stripe Billing")

            device.findObjects(By.clazz(PasswordsE2eHarness.EDIT_TEXT_CLASS)).first().text = "billing@acme.test"
            PasswordsE2eHarness.waitText("Stripe Billing")
            PasswordsE2eHarness.assertTextGone("Local Bank")

            device.findObjects(By.clazz(PasswordsE2eHarness.EDIT_TEXT_CLASS)).first().text = "GitHub Key"
            PasswordsE2eHarness.waitText("GitHub")
            PasswordsE2eHarness.assertTextGone("Stripe Billing")

            device.findObjects(By.clazz(PasswordsE2eHarness.EDIT_TEXT_CLASS)).first().text = "sso-admin"
            PasswordsE2eHarness.waitText("WebAuthn Vault")
            PasswordsE2eHarness.assertTextGone("GitHub")

            device.findObjects(By.clazz(PasswordsE2eHarness.EDIT_TEXT_CLASS)).first().text = "zzzz-no-match"
            PasswordsE2eHarness.assertTextGone("GitHub")
            PasswordsE2eHarness.assertTextGone("Stripe Billing")
            PasswordsE2eHarness.assertTextGone("WebAuthn Vault")

            // System Back clears active search query via ListPage BackHandler.
            device.pressBack()
            PasswordsE2eHarness.waitText("GitHub")
            PasswordsE2eHarness.waitText("Stripe Billing")
        }
    }
}
