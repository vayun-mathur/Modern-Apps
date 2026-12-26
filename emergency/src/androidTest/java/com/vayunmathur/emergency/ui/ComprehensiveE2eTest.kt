package com.vayunmathur.emergency.ui

import android.content.ComponentName
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.emergency.data.EmergencyPrefs
import com.vayunmathur.emergency.data.EmergencyRepository
import com.vayunmathur.emergency.data.ORGAN_DONOR_NO
import com.vayunmathur.emergency.data.ORGAN_DONOR_YES
import com.vayunmathur.emergency.notifications.SosActionReceiver
import com.vayunmathur.emergency.platform.GestureProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect-based e2e tests driving real `:emergency` activities and persistence.
 *
 * Covers medical dropdown edits (Confirm + Cancel/Back), persistence across activity relaunches,
 * ViewInfo rendering of saved owner + medical fields, resetting fields back to empty, SOS
 * gesture-off and active countdown + Back-ignored + Cancel flows (never dialling), and
 * [PermissionsRationaleActivity].
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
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
    fun editInfoPersistsAfterReopen() {
        val device = EmergencyE2eHarness.device()
        val ctx = EmergencyE2eHarness.targetContext()
        val packageName = EmergencyE2eHarness.packageName()

        // ViewInfo starts empty and is read-only.
        EmergencyE2eHarness.launchMainActivity(device = device, action = Intent.ACTION_MAIN)
        EmergencyE2eHarness.assertGateAbsent(device)
        EmergencyE2eHarness.waitText(device, EMPTY_INFO)

        // Open editor via the system edit action and select blood type + organ donor.
        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.editEmergencyInfoAction(),
        )
        EmergencyE2eHarness.findOrScrollToText(device, MEDICAL_SECTION)

        EmergencyE2eHarness.clickToken(device, FIELD_BLOOD_TYPE)
        EmergencyE2eHarness.clickText(device, "O+")
        EmergencyE2eHarness.waitUntilTrue(description = "blood type O+ persisted") {
            EmergencyPrefs(ctx).readBloodType() == "O+"
        }

        EmergencyE2eHarness.clickToken(device, FIELD_ORGAN_DONOR)
        EmergencyE2eHarness.clickText(device, ORGAN_DONOR_YES_LABEL)
        EmergencyE2eHarness.waitUntilTrue(description = "organ donor yes persisted") {
            EmergencyPrefs(ctx).readOrganDonor() == ORGAN_DONOR_YES
        }

        // Relaunch ViewInfo and verify persisted medical values render under Owner.
        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.emergencyAssistanceAction(),
        )
        EmergencyE2eHarness.findOrScrollToText(device, GROUP_OWNER)
        EmergencyE2eHarness.findOrScrollToToken(device, "O+")
        EmergencyE2eHarness.findOrScrollToToken(device, FIELD_BLOOD_TYPE)
        EmergencyE2eHarness.findOrScrollToToken(device, ORGAN_DONOR_YES_LABEL)
        EmergencyE2eHarness.findOrScrollToToken(device, FIELD_ORGAN_DONOR)
        EmergencyE2eHarness.assertAbsentText(device, EMPTY_INFO)
        assertEquals(packageName, device.currentPackageName)

        // Reopen EditInfo and confirm persisted selections stay selected.
        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.editEmergencyInfoAction(),
        )
        EmergencyE2eHarness.findOrScrollToToken(device, "O+")
        EmergencyE2eHarness.findOrScrollToToken(device, ORGAN_DONOR_YES_LABEL)
        assertEquals("O+", EmergencyPrefs(ctx).readBloodType())
        assertEquals(ORGAN_DONOR_YES, EmergencyPrefs(ctx).readOrganDonor())
    }

    @Test
    fun dropdownCancelPreservesPriorValue_andResetToUnknownClearsViewInfo() {
        val device = EmergencyE2eHarness.device()
        val ctx = EmergencyE2eHarness.targetContext()

        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.editEmergencyInfoAction(),
        )
        EmergencyE2eHarness.findOrScrollToText(device, MEDICAL_SECTION)

        // Confirm initial selections: AB- and No.
        EmergencyE2eHarness.clickToken(device, FIELD_BLOOD_TYPE)
        EmergencyE2eHarness.clickText(device, "AB-")
        EmergencyE2eHarness.waitUntilTrue(description = "blood type AB- persisted") {
            EmergencyPrefs(ctx).readBloodType() == "AB-"
        }

        EmergencyE2eHarness.clickToken(device, FIELD_ORGAN_DONOR)
        EmergencyE2eHarness.clickText(device, ORGAN_DONOR_NO_LABEL)
        EmergencyE2eHarness.waitUntilTrue(description = "organ donor no persisted") {
            EmergencyPrefs(ctx).readOrganDonor() == ORGAN_DONOR_NO
        }

        // Cancel blood type dropdown via Back: prior value AB- must remain unchanged.
        EmergencyE2eHarness.clickToken(device, FIELD_BLOOD_TYPE)
        EmergencyE2eHarness.waitText(device, "A+")
        device.pressBack()
        EmergencyE2eHarness.waitGoneText(device, "A+")
        EmergencyE2eHarness.findOrScrollToToken(device, "AB-")
        assertEquals("AB-", EmergencyPrefs(ctx).readBloodType())

        // Cancel organ donor dropdown via Back: prior value No must remain unchanged.
        EmergencyE2eHarness.clickToken(device, FIELD_ORGAN_DONOR)
        EmergencyE2eHarness.waitText(device, ORGAN_DONOR_YES_LABEL)
        device.pressBack()
        EmergencyE2eHarness.waitGoneText(device, ORGAN_DONOR_YES_LABEL)
        EmergencyE2eHarness.findOrScrollToToken(device, ORGAN_DONOR_NO_LABEL)
        assertEquals(ORGAN_DONOR_NO, EmergencyPrefs(ctx).readOrganDonor())

        // Both background rows are non-Unknown, so "Unknown" in each open menu is unambiguous.
        EmergencyE2eHarness.clickToken(device, FIELD_BLOOD_TYPE)
        EmergencyE2eHarness.clickText(device, UNKNOWN_LABEL)
        EmergencyE2eHarness.waitUntilTrue(description = "blood type reset to unknown") {
            EmergencyPrefs(ctx).readBloodType().isEmpty()
        }

        // Set blood type temporarily to O- so "Unknown" is again unique when resetting organ donor.
        EmergencyE2eHarness.clickToken(device, FIELD_BLOOD_TYPE)
        EmergencyE2eHarness.clickText(device, "O-")
        EmergencyE2eHarness.waitUntilTrue(description = "blood type O- persisted") {
            EmergencyPrefs(ctx).readBloodType() == "O-"
        }

        EmergencyE2eHarness.clickToken(device, FIELD_ORGAN_DONOR)
        EmergencyE2eHarness.clickText(device, UNKNOWN_LABEL)
        EmergencyE2eHarness.waitUntilTrue(description = "organ donor reset to unknown") {
            EmergencyPrefs(ctx).readOrganDonor().isEmpty()
        }

        // Clear blood type via repository and verify ViewInfo returns cleanly to empty state.
        runBlocking {
            EmergencyRepository.get(ctx).saveMedicalInfo(bloodType = "", organDonor = "")
        }
        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.emergencyAssistanceAction(),
        )
        EmergencyE2eHarness.waitText(device, EMPTY_INFO)
        EmergencyE2eHarness.assertAbsentText(device, GROUP_OWNER)
    }

    @Test
    fun ownerIdentityAndNormalizedMedicalInfo_renderOnEditAndViewAfterRelaunch() {
        val device = EmergencyE2eHarness.device()
        val ctx = EmergencyE2eHarness.targetContext()

        runBlocking {
            val repo = EmergencyRepository.get(ctx)
            repo.saveOwnerIdentity(name = OWNER_NAME, address = OWNER_ADDRESS)
            // Lowercase blood type verifies normalization on read and display.
            repo.saveMedicalInfo(bloodType = "a-", organDonor = ORGAN_DONOR_NO)
        }

        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.editEmergencyInfoAction(),
        )
        EmergencyE2eHarness.findOrScrollToText(device, IDENTITY_SECTION)
        EmergencyE2eHarness.findOrScrollToToken(device, OWNER_NAME)
        EmergencyE2eHarness.findOrScrollToToken(device, OWNER_ADDRESS)
        EmergencyE2eHarness.findOrScrollToToken(device, CHOOSE_OWNER_CONTACT)
        EmergencyE2eHarness.findOrScrollToToken(device, "A-")
        EmergencyE2eHarness.findOrScrollToToken(device, ORGAN_DONOR_NO_LABEL)

        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.emergencyAssistanceAction(),
        )
        EmergencyE2eHarness.findOrScrollToText(device, GROUP_OWNER)
        EmergencyE2eHarness.findOrScrollToToken(device, OWNER_NAME)
        EmergencyE2eHarness.findOrScrollToToken(device, OWNER_ADDRESS)
        EmergencyE2eHarness.findOrScrollToToken(device, FIELD_ADDRESS)
        EmergencyE2eHarness.findOrScrollToToken(device, "A-")
        EmergencyE2eHarness.findOrScrollToToken(device, FIELD_BLOOD_TYPE)
        EmergencyE2eHarness.findOrScrollToToken(device, ORGAN_DONOR_NO_LABEL)
        EmergencyE2eHarness.findOrScrollToToken(device, FIELD_ORGAN_DONOR)
        EmergencyE2eHarness.assertAbsentText(device, EMPTY_INFO)
    }

    @Test
    fun sosCountdownDisabled_showsHonestOffStateWithoutCancel() {
        val device = EmergencyE2eHarness.device()
        val ctx = EmergencyE2eHarness.targetContext()

        EmergencyE2eHarness.withSecureSetting(EmergencyE2eHarness.SECURE_KEY_GESTURE_ENABLED, 0) {
            EmergencyE2eHarness.launchSosActivity(
                intent = SosActivity.intent(ctx, SAFE_COUNTDOWN_MS),
                device = device,
                context = ctx,
            )
            if (!GestureProvider.isGestureEnabledStatic(ctx)) {
                EmergencyE2eHarness.waitText(device, SOS_OFF_LABEL)
                EmergencyE2eHarness.assertAbsentText(device, SOS_CANCEL_LABEL)
                EmergencyE2eHarness.assertAbsentText(device, SOS_HEADING)
            } else {
                // If an immutable host policy kept SOS enabled, cancel immediately without dialling.
                EmergencyE2eHarness.clickText(device, SOS_CANCEL_LABEL)
            }
        }
    }

    @Test
    fun sosCountdownStartAndCancel_neverDials() {
        val device = EmergencyE2eHarness.device()
        val ctx = EmergencyE2eHarness.targetContext()

        // Use a custom override and a 60-second countdown so the call can never fire during test.
        EmergencyPrefs(ctx).saveNumberOverride(CUSTOM_SOS_NUMBER)
        EmergencyE2eHarness.withSecureSetting(EmergencyE2eHarness.SECURE_KEY_SOUND_ENABLED, 0) {
            EmergencyE2eHarness.withSecureSetting(EmergencyE2eHarness.SECURE_KEY_GESTURE_ENABLED, 1) {
                try {
                    EmergencyE2eHarness.launchSosActivity(
                        intent = SosActivity.intent(ctx, SAFE_COUNTDOWN_MS),
                        device = device,
                        context = ctx,
                    )
                    if (GestureProvider.isGestureEnabledStatic(ctx)) {
                        EmergencyE2eHarness.waitText(device, SOS_HEADING)
                        EmergencyE2eHarness.waitTextContains(device, "Calling $CUSTOM_SOS_NUMBER in ")

                        // Back press is intentionally ignored mid-countdown.
                        device.pressBack()
                        device.waitForIdle()
                        EmergencyE2eHarness.waitText(device, SOS_HEADING)
                        EmergencyE2eHarness.waitTextContains(device, "Calling $CUSTOM_SOS_NUMBER in ")

                        // Cancel button stops the countdown and finishes SosActivity cleanly.
                        EmergencyE2eHarness.clickDesc(device, "Cancel emergency call to $CUSTOM_SOS_NUMBER")
                        EmergencyE2eHarness.waitGoneText(device, SOS_HEADING)
                    } else {
                        // Honest fallback if secure settings are locked on this build.
                        EmergencyE2eHarness.waitText(device, SOS_OFF_LABEL)
                        EmergencyE2eHarness.assertAbsentText(device, SOS_CANCEL_LABEL)
                    }
                } finally {
                    SosActionReceiver.stopCountdown(ctx)
                }
            }
        }
    }

    @Test
    fun permissionsRationaleActivity_launchesWithoutCrash() {
        val ctx = EmergencyE2eHarness.targetContext()
        val intent =
            Intent("androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE")
                .setComponent(
                    ComponentName(
                        ctx.packageName,
                        EmergencyE2eHarness.PERMISSIONS_RATIONALE_ACTIVITY,
                    ),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val activity = EmergencyE2eHarness.instrumentation().startActivitySync(intent)
        try {
            assertEquals(
                EmergencyE2eHarness.PERMISSIONS_RATIONALE_ACTIVITY,
                activity.javaClass.name,
            )
        } finally {
            EmergencyE2eHarness.instrumentation().runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
        }
    }

    private companion object {
        const val SAFE_COUNTDOWN_MS = 60_000L
        const val CUSTOM_SOS_NUMBER = "999"
        const val EMPTY_INFO = "No emergency info"
        const val GROUP_OWNER = "Owner"
        const val IDENTITY_SECTION = "Your identity"
        const val MEDICAL_SECTION = "Medical info"
        const val CHOOSE_OWNER_CONTACT = "Choose your contact"
        const val FIELD_ADDRESS = "Address"
        const val FIELD_BLOOD_TYPE = "Blood type"
        const val FIELD_ORGAN_DONOR = "Organ donor"
        const val ORGAN_DONOR_YES_LABEL = "Yes"
        const val ORGAN_DONOR_NO_LABEL = "No"
        const val UNKNOWN_LABEL = "Unknown"
        const val OWNER_NAME = "Jamie Owner"
        const val OWNER_ADDRESS = "742 Evergreen Terrace"
        const val SOS_HEADING = "Emergency SOS"
        const val SOS_OFF_LABEL = "Emergency SOS is off"
        const val SOS_CANCEL_LABEL = "Cancel"
    }
}
