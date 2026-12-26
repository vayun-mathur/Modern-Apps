package com.vayunmathur.securemail.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e smoke test: resets state, launches the app with permissions granted,
 * verifies no permission gate blocks startup, and asserts the app resolves
 * `Route.Loading` onto `Route.Onboarding` without crashing.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {

    private val harness = SecureMailE2eHarness()

    @Test
    fun launch_grantsPermissions_showsOnboarding() {
        harness.resetAllState()
        try {
            harness.launch()
            harness.waitText("Set up SecureMail")
            harness.waitText("Your address")
            harness.waitText("Claim address + generate key")
            harness.assertForeground()
        } finally {
            harness.resetAllState()
        }
    }
}
