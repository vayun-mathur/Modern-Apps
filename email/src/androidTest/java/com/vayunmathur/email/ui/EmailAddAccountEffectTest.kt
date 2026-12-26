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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect tests for Add Account validation across preset and Custom IMAP/SMTP forms:
 * - Preset form keeps Save disabled while either email or password is blank,
 *   enables Save once both are populated, and toggles password visibility.
 * - Custom form additionally requires IMAP/SMTP hosts (and username when
 *   "Username is not my email" is checked), exposes STARTTLS/SSL toggles &
 *   insecure certificate opt-in warning, and shows an inline connection error
 *   while holding the gate when pointed at an unreachable localhost server.
 */
@RunWith(AndroidJUnit4::class)
class EmailAddAccountEffectTest {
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
    fun addAccount_requiredFieldsGateSave_andPasswordVisibilityToggles() {
        EmailTestHarness.launchToAddAccountGate(device, targetContext)
        EmailTestHarness.clickText(device, GMAIL_PRESET)
        assertNotNull(
            "account form never rendered",
            device.wait(Until.findObject(By.text(EMAIL_FIELD_LABEL)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        val fields =
            device.wait(
                Until.findObjects(By.clazz(EmailTestHarness.EDIT_TEXT_CLASS)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("account form fields never appeared", fields)
        assertTrue("expected at least email and password fields", fields!!.size >= 2)

        // Email only -> Save stays disabled.
        fields[0].text = "e2efx.user@example.com"
        fields[1].text = ""
        val emailOnlySave = device.wait(Until.findObject(By.text(SAVE_BUTTON)), EmailTestHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("save button missing", emailOnlySave)
        EmailTestHarness.assertButtonDisabled(
            emailOnlySave!!,
            "save must stay disabled when password is blank",
        )

        // Password only -> Save stays disabled.
        fields[0].text = ""
        fields[1].text = "e2efx-app-password"
        val passwordOnlySave = device.wait(Until.findObject(By.text(SAVE_BUTTON)), EmailTestHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("save button missing", passwordOnlySave)
        EmailTestHarness.assertButtonDisabled(
            passwordOnlySave!!,
            "save must stay disabled when email is blank",
        )
        assertNull(
            "inbox shown without a valid account; validation did not hold the gate",
            device.wait(Until.findObject(By.text(EmailTestHarness.INBOX_FOLDER)), EmailTestHarness.GATE_TIMEOUT_MS),
        )

        // Show / Hide password visibility toggle.
        EmailTestHarness.clickText(device, SHOW_LABEL)
        assertNotNull(
            "password toggle did not switch to Hide",
            EmailTestHarness.findFresh(device, By.text(HIDE_LABEL)),
        )
        EmailTestHarness.clickText(device, HIDE_LABEL)
        assertNotNull(
            "password toggle did not switch back to Show",
            EmailTestHarness.findFresh(device, By.text(SHOW_LABEL)),
        )

        // Both email and password populated -> Save becomes enabled.
        EmailTestHarness.fillLabeledField(device, EMAIL_FIELD_LABEL, "e2efx.user@example.com")
        val validSave = EmailTestHarness.findFresh(device, By.text(SAVE_BUTTON))
        assertNotNull("save action vanished after valid input", validSave)
        EmailTestHarness.assertButtonEnabled(
            validSave!!,
            "save must be enabled once email and password are both populated",
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun customAccount_validatesHostsAndUsername_andUnreachableServerShowsError() {
        EmailTestHarness.launchToAddAccountGate(device, targetContext)
        val customRow = EmailTestHarness.scrollToAndFind(device, By.text(CUSTOM_PRESET))
        assertNotNull("Custom preset missing", customRow)
        EmailTestHarness.clickCenter(device, customRow!!)
        assertNotNull(
            "custom form never rendered",
            device.wait(Until.findObject(By.text(EMAIL_FIELD_LABEL)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Fill email + password, leaving IMAP/SMTP hosts empty.
        EmailTestHarness.fillLabeledField(device, EMAIL_FIELD_LABEL, "custom.e2e@example.com")
        EmailTestHarness.fillLabeledField(device, PASSWORD_LABEL, "e2e-secret-pass")

        // Toggle "Username is not my email" -> Username field appears, then uncheck.
        val diffUserToggle = EmailTestHarness.scrollToAndFind(device, By.text(USERNAME_NOT_EMAIL_LABEL))
        assertNotNull("different-username checkbox missing", diffUserToggle)
        EmailTestHarness.clickCenter(device, diffUserToggle!!)
        assertNotNull(
            "Username field never appeared after checking option",
            EmailTestHarness.scrollToAndFind(device, By.text(USERNAME_LABEL)),
        )
        EmailTestHarness.clickText(device, USERNAME_NOT_EMAIL_LABEL)
        assertTrue(
            "Username field did not disappear after unchecking option",
            EmailTestHarness.waitForGone(device, By.text(USERNAME_LABEL)),
        )

        // Fill IMAP host & port below the IMAP (incoming) header.
        val imapHeader = EmailTestHarness.scrollToAndFind(device, By.text(IMAP_SECTION_LABEL))
        assertNotNull("IMAP section header missing", imapHeader)
        fillFieldBelow(imapHeader!!.visibleBounds.top, HOST_LABEL, "127.0.0.1")
        EmailTestHarness.fillLabeledField(device, DEFAULT_IMAP_PORT, "10993")

        // Fill SMTP host & port below the SMTP (outgoing) header.
        val smtpHeader = EmailTestHarness.scrollToAndFind(device, By.text(SMTP_SECTION_LABEL))
        assertNotNull("SMTP section header missing", smtpHeader)
        // Before filling SMTP host, Save must still be disabled.
        val saveMissingSmtp = EmailTestHarness.scrollToAndFind(device, By.text(SAVE_BUTTON))
        assertNotNull("save button missing on custom form", saveMissingSmtp)
        EmailTestHarness.assertButtonDisabled(
            saveMissingSmtp!!,
            "custom save must stay disabled while SMTP host is empty",
        )

        // Toggle "Allow insecure certificates" -> warning appears.
        val insecureToggle = EmailTestHarness.scrollToAndFind(device, By.text(ALLOW_INSECURE_LABEL))
        assertNotNull("Allow insecure certificates toggle missing", insecureToggle)
        EmailTestHarness.clickCenter(device, insecureToggle!!)
        assertNotNull(
            "insecure certificate warning never appeared",
            EmailTestHarness.scrollToAndFind(device, By.text(ALLOW_INSECURE_WARNING)),
        )

        // Fill SMTP host & port now (visible above the toggle/save button).
        val smtpHeaderAgain = EmailTestHarness.scrollToAndFind(device, By.text(SMTP_SECTION_LABEL))
        assertNotNull("SMTP section header disappeared", smtpHeaderAgain)
        fillFieldBelow(smtpHeaderAgain!!.visibleBounds.top, HOST_LABEL, "127.0.0.1")
        EmailTestHarness.fillLabeledField(device, DEFAULT_SMTP_PORT, "11025")

        val saveReady = EmailTestHarness.scrollToAndFind(device, By.text(SAVE_BUTTON))
        assertNotNull("save button missing after filling custom hosts", saveReady)
        EmailTestHarness.assertButtonEnabled(
            saveReady!!,
            "custom save must be enabled once email, password, and hosts/ports are valid",
        )

        // Tapping Save against unreachable localhost fails offline, displays error, and holds gate.
        EmailTestHarness.clickCenter(device, saveReady)
        assertNotNull(
            "unreachable-server error never appeared",
            EmailTestHarness.scrollToAndFind(device, By.textContains("Couldn't reach 127.0.0.1:10993")),
        )
        assertNull(
            "inbox opened despite failed connection test",
            device.findObject(By.text(EmailTestHarness.INBOX_FOLDER)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun fillFieldBelow(
        anchorTopPx: Int,
        label: String,
        value: String,
    ) {
        EmailTestHarness.clearA11yCache()
        val candidate =
            device
                .findObjects(By.text(label))
                .orEmpty()
                .filter { it.visibleBounds.top >= anchorTopPx }
                .minByOrNull { it.visibleBounds.top }
        assertNotNull("field '$label' below anchor $anchorTopPx not found", candidate)
        var editText = candidate
        while (editText != null && editText.className != EmailTestHarness.EDIT_TEXT_CLASS) {
            editText = editText.parent
        }
        if (editText != null) {
            editText.click()
            android.os.SystemClock.sleep(EmailTestHarness.SETTLE_MS)
            editText.text = value
        } else {
            candidate!!.click()
            android.os.SystemClock.sleep(EmailTestHarness.SETTLE_MS)
            val focused = EmailTestHarness.findFresh(device, By.focused(true))
            assertNotNull("field '$label' never took focus", focused)
            focused!!.text = value
        }
        android.os.SystemClock.sleep(EmailTestHarness.SETTLE_MS)
    }

    private companion object {
        private const val GMAIL_PRESET = "Gmail"
        private const val CUSTOM_PRESET = "Other (IMAP / SMTP)"
        private const val EMAIL_FIELD_LABEL = "Email address"
        private const val PASSWORD_LABEL = "Password"
        private const val USERNAME_NOT_EMAIL_LABEL = "Username is not my email"
        private const val USERNAME_LABEL = "Username"
        private const val IMAP_SECTION_LABEL = "IMAP (incoming)"
        private const val SMTP_SECTION_LABEL = "SMTP (outgoing)"
        private const val HOST_LABEL = "Host"
        private const val DEFAULT_IMAP_PORT = "993"
        private const val DEFAULT_SMTP_PORT = "465"
        private const val SHOW_LABEL = "Show"
        private const val HIDE_LABEL = "Hide"
        private const val ALLOW_INSECURE_LABEL = "Allow insecure certificates"
        private const val ALLOW_INSECURE_WARNING = "Trust invalid or self-signed certificates (insecure)."
        private const val SAVE_BUTTON = "Test connection & save"
    }
}
