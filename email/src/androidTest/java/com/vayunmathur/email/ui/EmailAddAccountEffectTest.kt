package com.vayunmathur.email.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect test for the Add Account form's validation gate: the save button
 * must stay disabled for an invalid-format address and become enabled once
 * a valid-format address (plus a password) is entered. Extends
 * EmailAddAccountTest, which only asserted the invalid state.
 *
 * Like EmailAddAccountTest this assumes the no-account first-run gate; run
 * it on a fresh install / before the outbox seed tests.
 */
@RunWith(AndroidJUnit4::class)
class EmailAddAccountEffectTest {

    @Test
    fun addAccount_validFormatEnablesSave_invalidFormatKeepsItDisabled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "add-account gate never appeared",
            device.wait(Until.findObject(By.text(ADD_ACCOUNT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val gmail = device.wait(Until.findObject(By.text(GMAIL_PRESET)), CONTENT_TIMEOUT_MS)
        assertNotNull("Gmail preset row missing", gmail)
        gmail!!.click()
        assertNotNull(
            "account form never rendered",
            device.wait(Until.findObject(By.text(EMAIL_FIELD_LABEL)), CONTENT_TIMEOUT_MS),
        )

        // The form's EditTexts in order: address, then password.
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("account form fields never appeared", fields)
        assertTrue("expected at least address and password fields", fields!!.size >= 2)
        val save = device.wait(Until.findObject(By.text(SAVE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("save action never rendered", save)

        // Invalid format (+ a password): Save must stay disabled.
        fields[0].text = "not-an-email"
        fields[1].text = "e2efx-password"
        val invalidSave = device.wait(Until.findObject(By.text(SAVE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("save action vanished after invalid input", invalidSave)
        assertFalse(
            "save must stay disabled for an invalid-format address",
            invalidSave!!.isEnabled && invalidSave.isClickable,
        )
        assertNull(
            "inbox shown without a valid account; validation did not hold the gate",
            device.wait(Until.findObject(By.text(INBOX_TITLE)), GATE_TIMEOUT_MS),
        )

        // Valid format: Save must become enabled.
        fields[0].text = "e2efx.user@example.com"
        val validSave = device.wait(Until.findObject(By.text(SAVE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("save action vanished after valid input", validSave)
        assertTrue(
            "save must be enabled for a valid-format address with a password",
            validSave!!.isEnabled && validSave.isClickable,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: the content assertions below report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: the gate assertion below reports it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val ADD_ACCOUNT_TITLE = "Add Account"
        private const val GMAIL_PRESET = "Gmail"
        private const val EMAIL_FIELD_LABEL = "Email address"
        private const val SAVE_BUTTON = "Test connection & save"
        private const val INBOX_TITLE = "Unified Inbox"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
