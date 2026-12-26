package com.vayunmathur.parentalcontrols.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.parentalcontrols.platform.SupervisionAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e smoke test: starts from clean deterministic state, grants every requested permission
 * and appop, and asserts the host lands directly on the parental-controls dashboard with honest
 * unprivileged status copy when the platform supervision role is not active.
 *
 * Parental Controls has no launcher entry by design (it is reached from
 * Settings > Parental controls; see the manifest), so `getLaunchIntentForPackage`
 * cannot resolve it. The exported navigation host is launched explicitly instead.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {

    @Before
    fun setUp() {
        ParentalControlsE2eHarness.grantAllRequestedPermissions()
        ParentalControlsE2eHarness.resetAppState()
    }

    @Test
    fun launch_grantsPermissions_showsDashboardAndHonestStatus() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        val packageName = context.packageName

        ParentalControlsE2eHarness.launchMain(device, context)

        // Dashboard is read-only and ungated: PIN setup and PIN gate never intercept plain launch.
        ParentalControlsE2eHarness.assertTextAbsent(
            device,
            ParentalControlsE2eHarness.PIN_SETUP_TITLE,
            ParentalControlsE2eHarness.GATE_TIMEOUT_MS,
        )
        ParentalControlsE2eHarness.assertTextAbsent(
            device,
            ParentalControlsE2eHarness.PIN_GATE_TITLE,
            ParentalControlsE2eHarness.ABSENT_TIMEOUT_MS,
        )

        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.DASHBOARD_TITLE)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        assertTrue(
            "master switch defaults to ON",
            ParentalControlsE2eHarness.switchChecked(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE),
        )

        // Honest unprivileged state on non-MAOS / stock emulator builds without the supervision role.
        val enforcing = SupervisionAvailability.isAvailable(context)
        if (!enforcing) {
            ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.ENFORCEMENT_UNAVAILABLE)
            ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.ENFORCEMENT_UNAVAILABLE_HINT)
            ParentalControlsE2eHarness.scrollToText(device, ParentalControlsE2eHarness.WEB_FILTERS_SUPERVISED_ONLY)
        } else {
            ParentalControlsE2eHarness.assertTextAbsent(device, ParentalControlsE2eHarness.ENFORCEMENT_UNAVAILABLE)
            ParentalControlsE2eHarness.scrollToText(device, ParentalControlsE2eHarness.WEB_FILTERS_NOT_ENFORCED)
        }

        // Default summaries on a clean database.
        ParentalControlsE2eHarness.scrollToText(device, ParentalControlsE2eHarness.DAILY_LIMIT_ROW)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.SUMMARY_NOT_SET)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.SUMMARY_NO_APP_LIMITS)
        ParentalControlsE2eHarness.scrollToText(device, ParentalControlsE2eHarness.MANAGE_PIN_ROW)

        assertEquals(packageName, device.currentPackageName)
    }
}
