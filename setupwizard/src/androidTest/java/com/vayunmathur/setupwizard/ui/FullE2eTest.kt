package com.vayunmathur.setupwizard.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.ACCESSIBILITY
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.NEXT
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.WELCOME_PRIMARY_SUBTITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.WELCOME_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.expectedLanguageLabel
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.launchWizard
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.packageName
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.waitText
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e test: launches the wizard from a clean state, grants every requested
 * permission, and asserts it lands on the Welcome step rather than a permission
 * screen or a stale resumed destination.
 *
 * There is no launcher intent to launch: MainActivity only answers MAIN with
 * the SETUP_WIZARD (and HOME) categories, which is how the platform picks a
 * setup wizard on an unprovisioned device, so `getLaunchIntentForPackage`
 * returns null. The narrowest deterministic direct entry is that same
 * MAIN/SETUP_WIZARD intent, pinned to this package.
 *
 * UiDevice polling, not compose-test (see [SetupWizardE2eHarness] for why).
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Test
    fun launch_grantsPermissions_showsWelcomeStep() {
        val device = launchWizard()

        waitText(device, WELCOME_TITLE)
        waitText(device, WELCOME_PRIMARY_SUBTITLE)
        waitText(device, expectedLanguageLabel())
        waitText(device, ACCESSIBILITY)
        waitText(device, NEXT)
        // Still alive in front: the process did not crash after painting content.
        assertEquals(packageName(), device.currentPackageName)
    }
}
