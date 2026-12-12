package com.vayunmathur.euicc.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect e2e for the eUICC LPA: assertions are effects visible
 * in the accessibility tree after a real interaction, not launch smoke.
 *
 * Activation code: ActivationCodeScreen has no format-error text in src/main
 * (verified: the only rejection surface is the "Starts with 1$ or LPA:1$"
 * hint plus a Continue action gated on `looksLikeActivationCode`). The effect
 * under test is therefore exactly that rejection: an invalid code leaves
 * Continue disabled, tapping it does not navigate to the download flow, and
 * no profile is added (the profile list is never reached, let alone changed).
 *
 * EID: the EID row on Device info is disabled with "EID not found" when the
 * device has no readable eUICC (the emulator case). With a real EID the same
 * test opens the EID dialog, asserts its title/QR content, dismisses it with
 * Done, and asserts Device info is showing again.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why). Entry is the
 * permission-free exported AddEsimActivity; LuiActivity is guarded by
 * BIND_EUICC_SERVICE and cannot be started by a test.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @Test
    fun activationCodeInvalidFormat_rejectedAndNoProfileAdded() {
        val device = launchAddSim()

        clickText(device, "Enter activation code")
        waitText(device, "Enter activation code")
        // The format hint is the screen's only format guidance; it must be
        // visible while we prove an invalid code is rejected against it.
        waitText(device, "Starts with 1\$ or LPA:1\$")

        // First text field is the activation code (IMEI and confirmation
        // code fields follow it).
        fillField(device, 0, INVALID_CODE)

        // Rejection effect 1: Continue stays disabled for an invalid format.
        val continueButton = waitText(device, "Continue")
        assertFalse(
            "Continue must stay disabled for an invalid activation code",
            continueButton.isEnabled,
        )

        // Rejection effect 2: even tapping where Continue sits does not start
        // a download or add a profile; we remain on the entry screen.
        val bounds = continueButton.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
        waitText(device, "Enter activation code")
        assertNull(
            "download flow must not start for an invalid code",
            device.findObject(By.text("Confirm your network")),
        )
        assertNull(
            "download flow must not start for an invalid code",
            device.findObject(By.text("Setting up your eSIM")),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun eidDialog_showsEidOrUnavailable_dismissReturnsToDeviceInfo() {
        val device = launchAddSim()

        // Back from the add-SIM chooser lands on the profile-list root, which
        // (empty or error state alike) offers Device info.
        device.pressBack()
        clickText(device, "Device info")
        waitText(device, "EID number")
        waitText(device, "SGP.22 version")

        if (device.findObject(By.text("EID not found")) != null) {
            // No readable eUICC on this device: the honest unavailable state
            // is the effect, and the EID dialog is IMPOSSIBLE without one.
            waitText(device, "EID not found")
            assertNull(
                "EID dialog must not open when no EID is readable",
                device.findObject(By.text("Your device EID")),
            )
            assertEquals(packageName(), device.currentPackageName)
            return
        }

        // Real EID present: the row opens the EID dialog.
        clickText(device, "EID number")
        waitText(device, "Your device EID")
        assertTrue(
            "EID dialog must render the EID QR code",
            device.findObject(By.desc("QR code for device EID")) != null,
        )

        // Dismissing returns to Device info, unchanged.
        clickText(device, "Done")
        assertNull(
            "EID dialog must be dismissed",
            device.wait(Until.findObject(By.text("Your device EID")), SHORT_MS),
        )
        waitText(device, "SGP.22 version")
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Launch / permissions -------------------------------------------------

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchAddSim(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val pkg = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, pkg)
        val intent = Intent()
            .setComponent(ComponentName(pkg, ADD_ESIM_ACTIVITY))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
        waitText(device, "Scan QR code")
        return device
    }

    private fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
                // Privileged/signature permissions are not shell-grantable.
            } catch (_: IOException) {
                // Shell pipe failed; content assertions report any gate.
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    // -- UiAutomator helpers (same pattern as CoreJourneyTest) ----------------

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        return checkNotNull(obj) { "never appeared: $text" }
    }

    private fun clickText(device: UiDevice, text: String) {
        val obj = waitText(device, text)
        // Text itself may not be the clickable node; click its centre hits the parent.
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
    }

    private fun fillField(device: UiDevice, index: Int, value: String) {
        val fields =
            checkNotNull(device.wait(Until.findObjects(By.clazz("android.widget.EditText")), TIMEOUT_MS)) {
                "no edit fields"
            }
        assertTrue("missing field $index", fields.size > index)
        fields[index].click()
        fields[index].setText(value)
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 3_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val ADD_ESIM_ACTIVITY = "com.vayunmathur.euicc.platform.AddEsimActivity"
        const val INVALID_CODE = "not-a-code"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
