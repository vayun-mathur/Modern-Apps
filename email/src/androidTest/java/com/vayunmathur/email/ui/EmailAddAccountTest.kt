package com.vayunmathur.email.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * First-run gate & provider-preset navigation journey:
 * - No accounts shows AddAccountScreen with all 7 built-in presets.
 * - Picking app-password presets (Gmail, Yahoo, AOL, iCloud, Fastmail) opens
 *   their respective form with app-password help and pops cleanly back to the
 *   picker.
 * - Picking Outlook opens the OAuth form and toggles "Use app password instead".
 * - Picking Other (IMAP / SMTP) opens manual IMAP/SMTP server setup.
 */
@RunWith(AndroidJUnit4::class)
class EmailAddAccountTest {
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
    fun launch_presetForm_rendersAndValidates() {
        EmailTestHarness.launchToAddAccountGate(device, targetContext)
        assertNotNull(
            "provider picker never appeared",
            device.wait(
                Until.findObject(By.text(EmailTestHarness.PROVIDER_PICKER_TITLE)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        EmailTestHarness.clickText(device, GMAIL_PRESET)
        assertNotNull(
            "account form never rendered",
            device.wait(Until.findObject(By.text(EMAIL_FIELD_LABEL)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        val save = device.wait(Until.findObject(By.text(SAVE_BUTTON)), EmailTestHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("save action never rendered", save)
        EmailTestHarness.assertButtonDisabled(
            save!!,
            "save must start disabled before email and password are entered",
        )

        // Email filled without password: save must stay disabled.
        EmailTestHarness.fillLabeledField(device, EMAIL_FIELD_LABEL, "user@example.com")
        val saveAfterEmailOnly =
            device.wait(
                Until.findObject(By.text(SAVE_BUTTON)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("save action disappeared after email input", saveAfterEmailOnly)
        EmailTestHarness.assertButtonDisabled(
            saveAfterEmailOnly!!,
            "save must stay disabled until a password is also entered",
        )
        assertNull(
            "inbox shown without a valid account; validation did not hold the gate",
            device.wait(Until.findObject(By.text(EmailTestHarness.INBOX_FOLDER)), EmailTestHarness.GATE_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun providerPicker_listsAllPresets_andNavigatesEachForm() {
        EmailTestHarness.launchToAddAccountGate(device, targetContext)

        // App-password presets: verify each opens its own form and pops back to the picker.
        val appPasswordPresets =
            listOf(
                GMAIL_PRESET to "Open Gmail app-password help",
                YAHOO_PRESET to "Open Yahoo Mail app-password help",
                AOL_PRESET to "Open AOL Mail app-password help",
                ICLOUD_PRESET to "Open iCloud Mail app-password help",
                FASTMAIL_PRESET to "Open Fastmail app-password help",
            )
        for ((presetName, helpLabel) in appPasswordPresets) {
            val row = EmailTestHarness.scrollToAndFind(device, By.text(presetName))
            assertNotNull("provider preset '$presetName' missing from picker", row)
            EmailTestHarness.clickCenter(device, row!!)
            assertNotNull(
                "app-password field missing for '$presetName'",
                device.wait(Until.findObject(By.text(APP_PASSWORD_LABEL)), EmailTestHarness.CONTENT_TIMEOUT_MS),
            )
            assertNotNull(
                "app-password help link missing for '$presetName'",
                EmailTestHarness.scrollToAndFind(device, By.text(helpLabel)),
            )
            EmailTestHarness.clickDesc(device, EmailTestHarness.BACK_DESC)
            assertNotNull(
                "Back from '$presetName' did not return to provider picker",
                device.wait(
                    Until.findObject(By.text(EmailTestHarness.PROVIDER_PICKER_TITLE)),
                    EmailTestHarness.CONTENT_TIMEOUT_MS,
                ),
            )
        }

        // Outlook preset: shows OAuth button and toggles app-password fallback.
        val outlookRow = EmailTestHarness.scrollToAndFind(device, By.text(OUTLOOK_PRESET))
        assertNotNull("Outlook preset missing from picker", outlookRow)
        EmailTestHarness.clickCenter(device, outlookRow!!)
        assertNotNull(
            "Outlook OAuth button missing",
            device.wait(Until.findObject(By.text(OUTLOOK_SIGN_IN_BUTTON)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "optional email hint missing on Outlook form",
            device.wait(Until.findObject(By.text(EMAIL_OPTIONAL_LABEL)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.clickText(device, USE_APP_PASSWORD_LABEL)
        assertNotNull(
            "app-password field never appeared after toggling Outlook fallback",
            EmailTestHarness.scrollToAndFind(device, By.text(APP_PASSWORD_LABEL)),
        )
        val outlookSave = EmailTestHarness.scrollToAndFind(device, By.text(SAVE_BUTTON))
        assertNotNull("Outlook app-password save button missing", outlookSave)
        EmailTestHarness.assertButtonDisabled(
            outlookSave!!,
            "Outlook app-password save must start disabled when fields are empty",
        )
        EmailTestHarness.clickDesc(device, EmailTestHarness.BACK_DESC)
        assertNotNull(
            "Back from Outlook did not return to provider picker",
            device.wait(
                Until.findObject(By.text(EmailTestHarness.PROVIDER_PICKER_TITLE)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        // Custom preset: reveals manual IMAP/SMTP setup sections.
        val customRow = EmailTestHarness.scrollToAndFind(device, By.text(CUSTOM_PRESET))
        assertNotNull("Custom preset missing from picker", customRow)
        EmailTestHarness.clickCenter(device, customRow!!)
        assertNotNull(
            "IMAP section missing on custom form",
            EmailTestHarness.scrollToAndFind(device, By.text(IMAP_SECTION_LABEL)),
        )
        assertNotNull(
            "SMTP section missing on custom form",
            EmailTestHarness.scrollToAndFind(device, By.text(SMTP_SECTION_LABEL)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val GMAIL_PRESET = "Gmail"
        private const val OUTLOOK_PRESET = "Outlook / Microsoft 365"
        private const val YAHOO_PRESET = "Yahoo Mail"
        private const val AOL_PRESET = "AOL Mail"
        private const val ICLOUD_PRESET = "iCloud Mail"
        private const val FASTMAIL_PRESET = "Fastmail"
        private const val CUSTOM_PRESET = "Other (IMAP / SMTP)"

        private const val EMAIL_FIELD_LABEL = "Email address"
        private const val EMAIL_OPTIONAL_LABEL = "Email address (optional)"
        private const val APP_PASSWORD_LABEL = "App password"
        private const val SAVE_BUTTON = "Test connection & save"
        private const val OUTLOOK_SIGN_IN_BUTTON = "Sign in with Outlook / Microsoft 365"
        private const val USE_APP_PASSWORD_LABEL = "Use app password instead"
        private const val IMAP_SECTION_LABEL = "IMAP (incoming)"
        private const val SMTP_SECTION_LABEL = "SMTP (outgoing)"
    }
}
