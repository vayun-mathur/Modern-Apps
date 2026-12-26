package com.vayunmathur.emergency.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey e2e: verifies primary entry intents, component aliases, and `singleTask`
 * `onNewIntent` transitions between read-only `ViewInfoScreen` and `EditInfoScreen`.
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    @Before
    fun setUp() {
        EmergencyE2eHarness.resetEmergencyState()
        EmergencyE2eHarness.grantAllRequestedPermissions()
    }

    @After
    fun tearDown() {
        EmergencyE2eHarness.resetEmergencyState()
    }

    @Test
    fun viewToEditInfo_coreJourney() {
        val device = EmergencyE2eHarness.device()
        val packageName = EmergencyE2eHarness.packageName()

        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = Intent.ACTION_MAIN,
        )
        EmergencyE2eHarness.assertGateAbsent(device)
        EmergencyE2eHarness.waitText(device, EMPTY_INFO)

        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.editEmergencyInfoAction(),
        )
        EmergencyE2eHarness.assertGateAbsent(device)
        EmergencyE2eHarness.waitText(device, APP_TITLE)
        EmergencyE2eHarness.findOrScrollToText(device, IDENTITY_SECTION)
        EmergencyE2eHarness.findOrScrollToText(device, MEDICAL_SECTION)
        EmergencyE2eHarness.findOrScrollToText(device, CONTACTS_SECTION)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun legacyEditMedicalInfoAction_andComponentAliases_routeCorrectly() {
        val device = EmergencyE2eHarness.device()
        val packageName = EmergencyE2eHarness.packageName()

        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.editMedicalInfoAction(),
            componentClass = EmergencyE2eHarness.EDIT_INFO_ALIAS,
        )
        EmergencyE2eHarness.waitText(device, APP_TITLE)
        EmergencyE2eHarness.findOrScrollToText(device, IDENTITY_SECTION)
        EmergencyE2eHarness.findOrScrollToText(device, MEDICAL_SECTION)
        assertEquals(packageName, device.currentPackageName)

        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.emergencyAssistanceAction(),
            componentClass = EmergencyE2eHarness.VIEW_INFO_ALIAS,
        )
        EmergencyE2eHarness.waitText(device, EMPTY_INFO)
        EmergencyE2eHarness.assertAbsentText(device, IDENTITY_SECTION)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun singleTaskOnNewIntent_switchesBetweenViewAndEditInPlace() {
        val device = EmergencyE2eHarness.device()
        val packageName = EmergencyE2eHarness.packageName()

        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.emergencyAssistanceAction(),
            clearTask = true,
        )
        EmergencyE2eHarness.waitText(device, EMPTY_INFO)

        // Reuse the singleTask MainActivity instance via onNewIntent -> EditInfo.
        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.editEmergencyInfoAction(),
            clearTask = false,
        )
        EmergencyE2eHarness.findOrScrollToText(device, IDENTITY_SECTION)
        EmergencyE2eHarness.findOrScrollToText(device, MEDICAL_SECTION)

        // Route back to ViewInfo in place via onNewIntent.
        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.emergencyAssistanceAction(),
            clearTask = false,
        )
        EmergencyE2eHarness.waitText(device, EMPTY_INFO)
        EmergencyE2eHarness.assertAbsentText(device, IDENTITY_SECTION)
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        const val APP_TITLE = "Emergency"
        const val EMPTY_INFO = "No emergency info"
        const val IDENTITY_SECTION = "Your identity"
        const val MEDICAL_SECTION = "Medical info"
        const val CONTACTS_SECTION = "Emergency contacts"
    }
}
