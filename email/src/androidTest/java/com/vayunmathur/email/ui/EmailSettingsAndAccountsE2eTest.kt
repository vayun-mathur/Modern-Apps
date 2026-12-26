package com.vayunmathur.email.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.email.data.EmailSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for Settings and Account lifecycle actions:
 * - Reading setting (`Load remote images` on/off persistence)
 * - Per-account signature save + automatic signature injection into Composer
 * - Per-account `Allow insecure certificates` toggle persistence
 * - Restored-account re-auth prompt (`Save password` validation + Keystore sealing)
 * - Blocked senders list + `Unblock` -> `None` empty state
 * - Drawer `Log out` switching to remaining account and returning to Add Account gate
 *   when the final account is removed.
 */
@RunWith(AndroidJUnit4::class)
class EmailSettingsAndAccountsE2eTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName

    @Before
    fun setUp() {
        EmailTestHarness.grantAllRequestedPermissions(instrumentation, targetContext)
        EmailTestHarness.resetAppState(targetContext)
    }

    @After
    fun tearDown() {
        EmailTestHarness.resetAppState(targetContext)
    }

    @Test
    fun settings_remoteImages_signatureAppliedToComposer_andAllowInsecureCerts() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_ALPHA)
        EmailTestHarness.launchToInbox(device, targetContext)

        EmailTestHarness.openDrawerItem(device, EmailTestHarness.SETTINGS_LABEL)
        assertNotNull(
            "Settings screen never opened",
            device.wait(Until.findObject(By.text(LOAD_IMAGES_LABEL)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Toggle Load remote images on -> persists true, then off -> persists false.
        val settings = EmailSettings.get(targetContext)
        EmailTestHarness.clickText(device, LOAD_IMAGES_LABEL)
        assertTrue(
            "Load remote images did not persist true",
            EmailTestHarness.waitUntil { settings.loadRemoteImages.value },
        )
        EmailTestHarness.clickText(device, LOAD_IMAGES_LABEL)
        assertTrue(
            "Load remote images did not persist false",
            EmailTestHarness.waitUntil { !settings.loadRemoteImages.value },
        )

        // Save per-account signature and verify Room persistence.
        EmailTestHarness.fillLabeledField(device, SIGNATURE_PLACEHOLDER, SIGNATURE_TEXT)
        val saveSigBtn = EmailTestHarness.scrollToAndFind(device, By.text("Save"))
        assertNotNull("Save signature button missing", saveSigBtn)
        EmailTestHarness.clickCenter(device, saveSigBtn!!)
        assertTrue(
            "signature was not persisted in Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(targetContext)
                        .accounts
                        .getAccountByEmail(ACCOUNT_ALPHA)
                        ?.signature ==
                        SIGNATURE_TEXT
                }
            },
        )

        // Toggle Allow insecure certificates -> persists true on the account row.
        val insecureRow = EmailTestHarness.scrollToAndFind(device, By.text(ALLOW_INSECURE_LABEL))
        assertNotNull("Allow insecure certificates switch missing in Settings", insecureRow)
        EmailTestHarness.clickCenter(device, insecureRow!!)
        assertTrue(
            "allowInsecureCertificates did not persist true in Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(
                            targetContext,
                        ).accounts
                        .getAccountByEmail(ACCOUNT_ALPHA)
                        ?.allowInsecureCertificates ==
                        true
                }
            },
        )

        // Return to INBOX and open Composer -> saved signature is appended automatically.
        EmailTestHarness.clickDesc(device, EmailTestHarness.BACK_DESC)
        assertNotNull(
            "INBOX did not return from Settings",
            device.wait(Until.findObject(By.text(EmailTestHarness.INBOX_FOLDER)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.clickDesc(device, EmailTestHarness.ADD_DESC)
        assertNotNull(
            "saved account signature did not populate Composer body",
            device.wait(Until.findObject(By.textContains(SIGNATURE_TEXT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settings_restoredAccountReauth_sealsPasswordAndDismissesPrompt() {
        // Seeded dead account has null passwordEncrypted/passwordIv -> triggers needsReauth().
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_ALPHA)
        EmailTestHarness.launchToInbox(device, targetContext)

        EmailTestHarness.openDrawerItem(device, EmailTestHarness.SETTINGS_LABEL)
        assertNotNull(
            "restored-account re-auth banner missing in Settings",
            EmailTestHarness.scrollToAndFind(device, By.text(REAUTH_BANNER)),
        )
        val savePasswordInitial = EmailTestHarness.scrollToAndFind(device, By.text(SAVE_PASSWORD_LABEL))
        assertNotNull("Save password button missing", savePasswordInitial)
        EmailTestHarness.assertButtonDisabled(
            savePasswordInitial!!,
            "Save password must start disabled when app password is empty",
        )

        // Enter password -> Save password becomes enabled -> saves sealed ciphertext & clears prompt.
        EmailTestHarness.fillLabeledField(device, APP_PASSWORD_LABEL, "restored-e2e-app-pw")
        val savePasswordReady = EmailTestHarness.scrollToAndFind(device, By.text(SAVE_PASSWORD_LABEL))
        assertNotNull("Save password button disappeared", savePasswordReady)
        EmailTestHarness.assertButtonEnabled(
            savePasswordReady!!,
            "Save password must enable once password is entered",
        )
        EmailTestHarness.clickCenter(device, savePasswordReady)

        assertTrue(
            "reauthAccount did not persist sealed credentials in Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    val acc = EmailRepository.get(targetContext).accounts.getAccountByEmail(ACCOUNT_ALPHA)
                    acc?.passwordEncrypted != null && acc.passwordIv != null
                }
            },
        )
        assertTrue(
            "restored-account re-auth prompt did not clear after saving password",
            EmailTestHarness.waitForGone(device, By.text(REAUTH_BANNER)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settings_blockedSenders_unblockRestoresEmptyState() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_ALPHA)
        EmailTestHarness.seedBlockedSender(targetContext, BLOCKED_ADDRESS)
        EmailTestHarness.launchToInbox(device, targetContext)

        EmailTestHarness.openDrawerItem(device, EmailTestHarness.SETTINGS_LABEL)
        assertNotNull(
            "Blocked senders section missing in Settings",
            EmailTestHarness.scrollToAndFind(device, By.text("Blocked senders")),
        )
        assertNotNull(
            "seeded blocked address missing in Settings",
            EmailTestHarness.scrollToAndFind(device, By.text(BLOCKED_ADDRESS)),
        )
        val unblock = EmailTestHarness.scrollToAndFind(device, By.text("Unblock"))
        assertNotNull("Unblock button missing", unblock)
        EmailTestHarness.clickCenter(device, unblock!!)

        assertTrue(
            "unblocked sender remained in Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(targetContext)
                        .accounts
                        .getBlockedSendersFlow()
                        .first()
                        .isEmpty()
                }
            },
        )
        assertNotNull(
            "empty blocked-senders state 'None' never appeared",
            EmailTestHarness.scrollToAndFind(device, By.text("None")),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun drawer_logout_switchesToRemainingAccount_thenReturnsToAddAccountGate() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_ALPHA)
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_BETA)
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_ALPHA,
                    uid = 601L,
                    subject = ALPHA_MSG_SUBJECT,
                    from = "Alpha <a@example.com>",
                    body = "Alpha message body.",
                ),
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_BETA,
                    uid = 602L,
                    subject = BETA_MSG_SUBJECT,
                    from = "Beta <b@example.com>",
                    body = "Beta message body.",
                ),
            ),
        )

        EmailTestHarness.launchToInbox(device, targetContext)
        assertNotNull(
            "Alpha message missing before first logout",
            device.wait(Until.findObject(By.text(ALPHA_MSG_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Log out of Alpha -> removes Alpha and switches to Beta.
        EmailTestHarness.openDrawerItem(device, EmailTestHarness.LOGOUT_LABEL)
        assertTrue(
            "Alpha account was not deleted on logout",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository.get(targetContext).accounts.getAccountByEmail(ACCOUNT_ALPHA) == null
                }
            },
        )
        assertNotNull(
            "Beta inbox message did not appear after logging out of Alpha",
            device.wait(Until.findObject(By.text(BETA_MSG_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Log out of Beta (final account) -> removes Beta and returns to Add Account gate.
        EmailTestHarness.openDrawerItem(device, EmailTestHarness.LOGOUT_LABEL)
        assertTrue(
            "Beta account was not deleted on logout",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(targetContext)
                        .accounts
                        .getAccounts()
                        .isEmpty()
                }
            },
        )
        assertNotNull(
            "logging out of the last account did not return to Add Account gate",
            device.wait(
                Until.findObject(By.text(EmailTestHarness.ADD_ACCOUNT_TITLE)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val ACCOUNT_ALPHA = "settings.alpha@example.com"
        private const val ACCOUNT_BETA = "settings.beta@example.com"
        private const val BLOCKED_ADDRESS = "spammer@example.com"
        private const val LOAD_IMAGES_LABEL = "Load remote images"
        private const val SIGNATURE_PLACEHOLDER = "Your signature"
        private const val SIGNATURE_TEXT = "Best regards, E2E"
        private const val ALLOW_INSECURE_LABEL = "Allow insecure certificates"
        private const val REAUTH_BANNER = "Restored account — enter password to reconnect."
        private const val APP_PASSWORD_LABEL = "App password"
        private const val SAVE_PASSWORD_LABEL = "Save password"
        private const val ALPHA_MSG_SUBJECT = "Alpha Logout Test Mail"
        private const val BETA_MSG_SUBJECT = "Beta Remaining Account Mail"
    }
}
