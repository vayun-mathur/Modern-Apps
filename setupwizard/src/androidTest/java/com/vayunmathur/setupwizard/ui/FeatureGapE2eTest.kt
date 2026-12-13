package com.vayunmathur.setupwizard.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for SetupWizard: Language, Security, Migration, Gestures
 * and Finish steps.
 *
 * Every test resets the wizard deterministically before launching: the
 * persisted back stack lives in Settings.Secure under
 * `setupwizard_progress` (see SystemSetup), and deleting it plus marking
 * setup incomplete is the same re-enable surface the existing tests write
 * to (`user_setup_complete`), so each test starts at Welcome regardless of
 * test order.
 *
 * Honest limits, named as such:
 * - Security (and Wi-Fi before it) is a handoff step with no wizard UI: it
 *   launches system lock/biometric enrolment or auto-skips when the device
 *   is already secure or nothing handles it. The test therefore asserts
 *   the flow reaches a post-Security step, never a wizard Security screen.
 * - Migration auto-skips when no restore handler exists on the image; the
 *   test accepts the Gestures/Finish landing as the honest Migration
 *   outcome in that case, and only asserts the Restore screen when shown.
 * - Finish's Start action completes provisioning and disables the wizard,
 *   so it is asserted present but never tapped.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun languagePicker_opensFromWelcome_andCancelsBack() {
        val device = launchFresh()
        waitText(device, WELCOME)
        clickText(device, LANGUAGE_LABEL)
        waitText(device, CHOOSE_LANGUAGE)
        clickText(device, CANCEL)
        waitText(device, WELCOME)
        assertEquals(pkg(device), device.currentPackageName)
    }

    @Test
    fun securityHandoff_advancesToPostSecurityStep() {
        val device = launchFresh()
        waitText(device, WELCOME)
        val landed = advanceUntil(device, POST_SECURITY_MARKERS)
        assertTrue("flow never reached a post-Security step (landed=$landed)", landed != null)
        assertEquals(pkg(device), device.currentPackageName)
    }

    @Test
    fun migration_showsRestoreScreenOrAutoSkipsHonestly() {
        val device = launchFresh()
        waitText(device, WELCOME)
        val landed = advanceUntil(device, MIGRATION_MARKERS)
        assertTrue("flow never reached Migration or beyond (landed=$landed)", landed != null)
        if (landed == RESTORE_TITLE) {
            // A restore handler exists: both real actions are offered.
            waitText(device, RESTORE)
            waitText(device, SKIP)
        }
        assertEquals(pkg(device), device.currentPackageName)
    }

    @Test
    fun gestures_showsTutorialOfferOrUnavailable() {
        val device = launchFresh()
        waitText(device, WELCOME)
        val landed = advanceUntil(device, GESTURES_MARKERS)
        assertTrue("flow never reached Gestures or beyond (landed=$landed)", landed != null)
        if (landed == GESTURES_TITLE) {
            waitText(device, GESTURES_DESC)
            waitText(device, SKIP)
        }
        assertEquals(pkg(device), device.currentPackageName)
    }

    @Test
    fun finish_reachedWithStartPresent_neverTapped() {
        val device = launchFresh()
        waitText(device, WELCOME)
        val landed = advanceUntil(device, listOf(FINISH_TITLE))
        assertEquals("flow never reached Finish", FINISH_TITLE, landed)
        waitText(device, FINISH_SUBTITLE)
        waitText(device, START)
        // Start is intentionally not tapped: it provisions the device and
        // disables this wizard (see the class KDoc).
        assertEquals(pkg(device), device.currentPackageName)
    }

    /**
     * Taps the wizard forward (Next/Skip, or Back out of a system handoff)
     * until one of [markers] is on screen. Returns the marker, or null when
     * the step budget is spent without reaching any marker.
     */
    private fun advanceUntil(device: UiDevice, markers: List<String>): String? {
        repeat(MAX_ADVANCE_STEPS) {
            for (marker in markers) {
                if (device.findObject(By.text(marker)) != null) return marker
            }
            if (device.currentPackageName != pkg(device)) {
                // A system handoff (Wi-Fi / lock enrolment) owns the screen:
                // back out of it; the wizard then pops or auto-advances.
                device.pressBack()
                Thread.sleep(CLICK_SETTLE_MS)
                return@repeat
            }
            val advanced =
                clickTextIfPresent(device, NEXT) ||
                    clickTextIfPresent(device, SKIP) ||
                    clickTextIfPresent(device, SET_UP_WITHOUT_WIFI)
            if (!advanced) Thread.sleep(POLL_MS)
        }
        for (marker in markers) {
            if (device.findObject(By.text(marker)) != null) return marker
        }
        return null
    }

    private fun launchFresh(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        runShell(instrumentation.uiAutomation, "settings delete secure $PROGRESS_KEY")
        runShell(instrumentation.uiAutomation, "settings put secure user_setup_complete 0")
        val entry = Intent(Intent.ACTION_MAIN)
            .addCategory("android.intent.category.SETUP_WIZARD")
            .addCategory(Intent.CATEGORY_DEFAULT)
            .setPackage(packageName)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(entry)
        assertGateAbsent(device)
        return device
    }

    private fun pkg(device: UiDevice): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun runShell(ua: UiAutomation, command: String) {
        try {
            ua.executeShellCommand(command).close()
        } catch (_: Exception) {
            // Secure-settings shell access can be refused; launch assertions
            // below surface a stale resume instead of a fresh Welcome.
        }
    }

    fun assertGateAbsent(device: UiDevice) {
        org.junit.Assert.assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
    }

    fun waitText(device: UiDevice, text: String): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return requireNotNull(o)
    }

    fun clickText(device: UiDevice, text: String) {
        val o = waitText(device, text)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun clickTextIfPresent(device: UiDevice, text: String): Boolean {
        val o = device.wait(Until.findObject(By.text(text)), SHORT_MS) ?: return false
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
        return true
    }

    fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: Exception) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: Exception) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 2_000L
        const val GATE_MS = 5_000L
        const val POLL_MS = 250L
        const val CLICK_SETTLE_MS = 600L
        const val MAX_ADVANCE_STEPS = 16
        const val GATE = "Grant Required Permissions"
        const val PROGRESS_KEY = "setupwizard_progress"
        const val WELCOME = "Welcome to Modern Apps OS"
        const val LANGUAGE_LABEL = "English (United States)"
        const val CHOOSE_LANGUAGE = "Choose your language"
        const val CANCEL = "Cancel"
        const val NEXT = "Next"
        const val SKIP = "Skip"
        const val SET_UP_WITHOUT_WIFI = "Set up without Wi-Fi"
        const val RESTORE_TITLE = "Restore apps & data"
        const val RESTORE = "Restore"
        const val GESTURES_TITLE = "Swipe to navigate"
        const val GESTURES_DESC = "Learn to go home, go back, and switch apps."
        const val FINISH_TITLE = "You're all set!"
        const val FINISH_SUBTITLE = "Your device is ready to use."
        const val START = "Start"
        val POST_SECURITY_MARKERS = listOf(RESTORE_TITLE, GESTURES_TITLE, FINISH_TITLE)
        val MIGRATION_MARKERS = listOf(RESTORE_TITLE, GESTURES_TITLE, FINISH_TITLE)
        val GESTURES_MARKERS = listOf(GESTURES_TITLE, FINISH_TITLE)
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
