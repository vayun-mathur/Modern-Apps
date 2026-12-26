package com.vayunmathur.emergency.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Designated per-app launch e2e test: starts from a clean state, grants every requested
 * permission, and asserts that launching the exported host lands on the empty read-only view card.
 *
 * Emergency has no launcher entry (it is reached from Settings > Safety & emergency and the lock
 * screen), so [MainActivity] is addressed by explicit component. The SOS countdown is a separate
 * activity and is never started here.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on hidden InputManager
 * APIs absent on current Android releases.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Before
    fun setUp() {
        EmergencyE2eHarness.resetEmergencyState()
    }

    @After
    fun tearDown() {
        EmergencyE2eHarness.resetEmergencyState()
    }

    @Test
    fun launch_grantsPermissions_showsEmergencyInfo() {
        val device = EmergencyE2eHarness.device()
        val packageName = EmergencyE2eHarness.packageName()

        EmergencyE2eHarness.grantAllRequestedPermissions()
        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = Intent.ACTION_MAIN,
        )

        EmergencyE2eHarness.assertGateAbsent(device)
        EmergencyE2eHarness.waitText(device, EMPTY_INFO_LABEL)
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        const val EMPTY_INFO_LABEL = "No emergency info"
    }
}
