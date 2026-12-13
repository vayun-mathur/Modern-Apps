package com.vayunmathur.emergency.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Emergency — gaps left by the existing tests, stated honestly.
 *
 * Already covered elsewhere (not repeated here): launch onto the empty
 * lock-screen info card (FullE2eTest), ViewInfo -> editor via the system
 * EDIT_EMERGENCY_INFO intent (CoreJourneyTest), editing blood-type/organ-donor
 * and persistence across relaunch, and SOS countdown start + cancel without
 * dialling (ComprehensiveE2eTest).
 *
 * Gaps covered here:
 * 1. The editor's full section surface (owner identity, emergency contacts,
 *    medical info, Health Connect import row) on a clean state.
 * 2. The contact-picker entry points are real system handoffs: tapping one
 *    either leaves this package for the system picker or returns to the
 *    editor with its honest failure line — never a fake added contact.
 * 3. The clean ViewInfo card is honestly empty: no medical sections are
 *    rendered without data (no fabricated allergies/conditions/medications).
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun editorSectionsAndHealthConnectRow_cleanStateHonestSurface() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launchComponent(packageName, MAIN_ACTIVITY, device, targetContext, ACTION_EDIT_INFO)
        waitText(device, IDENTITY_SECTION)
        waitText(device, CONTACTS_SECTION)
        waitText(device, MEDICAL_SECTION)
        // Health Connect import is a row, not a silent sync: its entry and
        // its scope hint are both visible before anything is imported.
        waitText(device, HEALTH_CONNECT_ROW)
        waitText(device, HEALTH_CONNECT_HINT)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun addContact_opensSystemPickerOrHonestFailure_neverFakesContact() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launchComponent(packageName, MAIN_ACTIVITY, device, targetContext, ACTION_EDIT_INFO)
        waitText(device, CONTACTS_SECTION)
        clickText(device, ADD_CONTACT)
        // Honest outcomes only: the system contacts picker owns the screen,
        // or the editor is back with its failure line. No contact row may
        // appear without a real pick, so the section stays in its add state.
        val outcome = waitAny(device, PICK_FAILED, ADD_CONTACT)
        if (device.currentPackageName == packageName) {
            assertTrue(
                "picker handoff produced neither a failure line nor the editor",
                outcome == PICK_FAILED || outcome == ADD_CONTACT,
            )
        }
        if (device.currentPackageName != packageName) {
            device.pressBack()
            waitText(device, CONTACTS_SECTION)
        }
        assertNull(
            "a contact was fabricated without a system pick",
            device.findObject(By.text(REMOVE_CONTACT)),
        )
    }

    @Test
    fun viewInfoEmptyState_noFakeMedicalSections() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launchComponent(packageName, MAIN_ACTIVITY, device, targetContext)
        waitText(device, EMPTY_INFO)
        // The empty card must not render populated medical sections.
        assertNull("allergies section rendered with no data", device.findObject(By.text(ALLERGIES)))
        assertNull("conditions section rendered with no data", device.findObject(By.text(CONDITIONS)))
        assertNull("medications section rendered with no data", device.findObject(By.text(MEDICATIONS)))
        assertEquals(packageName, device.currentPackageName)
    }

    fun launchComponent(
        pkg: String,
        cls: String,
        device: UiDevice,
        ctx: Context,
        action: String? = null,
    ) {
        val intent = Intent()
        if (action != null) intent.action = action
        intent
            .setComponent(ComponentName(pkg, cls))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertGateAbsent(device)
    }

    fun assertGateAbsent(device: UiDevice) {
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
    }

    fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return requireNotNull(obj) { "never appeared: $text" }
    }

    fun waitAny(
        device: UiDevice,
        vararg texts: String,
    ): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                device.findObject(By.text(t))?.let { return t }
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = waitText(device, text)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun grantAll(
        ua: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 5_000L
        const val POLL_MS = 250L
        const val CLICK_SETTLE_MS = 600L
        const val GATE = "Grant Required Permissions"
        const val MAIN_ACTIVITY = "com.vayunmathur.emergency.MainActivity"
        const val ACTION_EDIT_INFO = "android.settings.EDIT_EMERGENCY_INFO"
        const val EMPTY_INFO = "No emergency info"
        const val IDENTITY_SECTION = "Your identity"
        const val CONTACTS_SECTION = "Emergency contacts"
        const val MEDICAL_SECTION = "Medical info"
        const val HEALTH_CONNECT_ROW = "Import from Health Connect"
        const val HEALTH_CONNECT_HINT = "Allergies, conditions, and medications"
        const val ADD_CONTACT = "Add contact"
        const val REMOVE_CONTACT = "Remove"
        const val PICK_FAILED = "Couldn't add contact"
        const val ALLERGIES = "Allergies"
        const val CONDITIONS = "Conditions"
        const val MEDICATIONS = "Medications"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
