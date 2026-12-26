package com.vayunmathur.setupwizard.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.CLICK_SETTLE_MS
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.LOCATION_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.NEXT
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.POLL_INTERVAL_MS
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.WELCOME_PRIMARY_SUBTITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.WELCOME_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.clickText
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.launchWizard
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.packageName
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.trySkipExternalHandoff
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.waitAnyText
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.waitText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey e2e: drives the app's primary user flow from Welcome forward
 * through the Wi-Fi handoff step.
 *
 * Honest handling of both emulator configurations:
 * - When `android.settings.SETUP_INTERNET` is absent or refused on the image,
 *   [WifiStep] auto-skips via `HandoffScreen.onUnavailable` straight to Location.
 * - When system Settings handles `SETUP_INTERNET`, the test verifies the wizard
 *   actually left Welcome for the external handoff, then either skips it to
 *   reach Location or cancels back to Welcome via `HandoffScreen.onCancelled`.
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    @Test
    fun welcomeToNextStep_coreJourney() {
        val pkg = packageName()
        val device = launchWizard()

        waitText(device, WELCOME_TITLE)
        waitText(device, WELCOME_PRIMARY_SUBTITLE)
        clickText(device, NEXT)

        // Verify Welcome is left: either Location appears in-app or an external
        // system Wi-Fi setup activity takes the foreground.
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        var leftWelcome = false
        while (System.currentTimeMillis() < deadline) {
            if (device.currentPackageName != pkg || device.findObject(By.text(LOCATION_TITLE)) != null) {
                leftWelcome = true
                break
            }
            Thread.sleep(POLL_INTERVAL_MS)
        }
        assertTrue("tapping Next never left Welcome for Wi-Fi handoff or Location", leftWelcome)

        if (device.currentPackageName != pkg) {
            // System Wi-Fi setup owns the screen: try its skip control first,
            // otherwise press Back to verify RESULT_CANCELED pops back to Welcome.
            if (!trySkipExternalHandoff(device)) {
                device.pressBack()
                Thread.sleep(CLICK_SETTLE_MS)
            }
            val landed = waitAnyText(device, listOf(LOCATION_TITLE, WELCOME_TITLE))
            assertTrue("expected Location or Welcome after Wi-Fi handoff, got $landed", landed != null)
        } else {
            waitText(device, LOCATION_TITLE)
        }
        assertEquals(pkg, device.currentPackageName)
    }
}
