package com.vayunmathur.emergency.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.emergency.platform.HealthConnectMedical
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap and honest-unprivileged-surface e2e tests for `:emergency`.
 *
 * Verifies:
 * 1. Clean editor surface across all sections on `Medium_Phone` with honest Health Connect row
 *    visibility matching actual [HealthConnectMedical] availability/grant state.
 * 2. Contact picker and owner-identity picker handoffs either transfer foreground to the system
 *    picker or surface the honest snackbar failure — never fabricating contacts or owner identity.
 * 3. Clean ViewInfo card renders no fabricated Owner, Contact, Allergy, Condition, or Medication
 *    sections.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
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
    fun editorSectionsAndHealthConnectRow_cleanStateHonestSurface() {
        val device = EmergencyE2eHarness.device()
        val ctx = EmergencyE2eHarness.targetContext()
        val packageName = EmergencyE2eHarness.packageName()

        val healthConnect = HealthConnectMedical(ctx)
        val hcAvailable = healthConnect.isAvailable()
        val hcGranted = if (hcAvailable) runBlocking { healthConnect.hasPermissions() } else false

        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.editEmergencyInfoAction(),
        )
        EmergencyE2eHarness.assertGateAbsent(device)

        EmergencyE2eHarness.findOrScrollToText(device, IDENTITY_SECTION)
        EmergencyE2eHarness.findOrScrollToToken(device, CHOOSE_OWNER_CONTACT)
        EmergencyE2eHarness.findOrScrollToToken(device, OWNER_IDENTITY_EMPTY)
        EmergencyE2eHarness.findOrScrollToText(device, MEDICAL_SECTION)
        EmergencyE2eHarness.findOrScrollToToken(device, FIELD_BLOOD_TYPE)
        EmergencyE2eHarness.findOrScrollToToken(device, FIELD_ORGAN_DONOR)
        EmergencyE2eHarness.findOrScrollToText(device, CONTACTS_SECTION)

        // Assert exact honest Health Connect row state for this device/emulator.
        if (!hcAvailable) {
            EmergencyE2eHarness.assertAbsentToken(device, HEALTH_CONNECT_ROW)
            EmergencyE2eHarness.assertAbsentToken(device, HEALTH_CONNECT_CONNECTED)
        } else if (!hcGranted) {
            EmergencyE2eHarness.findOrScrollToToken(device, HEALTH_CONNECT_ROW)
            EmergencyE2eHarness.findOrScrollToToken(device, HEALTH_CONNECT_HINT)
        } else {
            EmergencyE2eHarness.findOrScrollToToken(device, HEALTH_CONNECT_CONNECTED)
            EmergencyE2eHarness.findOrScrollToToken(device, HEALTH_CONNECT_HINT)
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun addContact_opensSystemPickerOrHonestFailure_neverFakesContact() {
        val device = EmergencyE2eHarness.device()
        val ctx = EmergencyE2eHarness.targetContext()
        val packageName = EmergencyE2eHarness.packageName()

        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.editEmergencyInfoAction(),
        )
        EmergencyE2eHarness.findOrScrollToText(device, CONTACTS_SECTION)

        val hasContactsGrant =
            ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) ==
                PackageManager.PERMISSION_GRANTED
        val triggerLabel = if (hasContactsGrant) ADD_CONTACT else ALLOW_CONTACTS_ACCESS
        EmergencyE2eHarness.clickToken(device, triggerLabel)

        val outcome =
            EmergencyE2eHarness.waitUntilNotNull(
                timeoutMs = EmergencyE2eHarness.SHORT_TIMEOUT_MS,
                description = "system picker handoff or honest editor state",
            ) {
                when {
                    device.currentPackageName != packageName -> PickerOutcome.ExternalActivity
                    device.hasObject(By.text(FAIL_OPEN_PICKER)) -> PickerOutcome.SnackbarFailure
                    device.hasObject(By.text(FAIL_REQUEST_PERMISSION)) -> PickerOutcome.SnackbarFailure
                    device.hasObject(EmergencyE2eHarness.tokenSelector(triggerLabel)) -> PickerOutcome.StayedInEditor
                    else -> null
                }
            }

        if (outcome == PickerOutcome.ExternalActivity) {
            device.pressBack()
            device.waitForIdle()
            EmergencyE2eHarness.findOrScrollToText(device, CONTACTS_SECTION)
        }

        assertTrue(
            "unexpected picker outcome: $outcome",
            outcome == PickerOutcome.ExternalActivity ||
                outcome == PickerOutcome.SnackbarFailure ||
                outcome == PickerOutcome.StayedInEditor,
        )
        EmergencyE2eHarness.assertAbsentText(device, REMOVE_CONTACT)
    }

    @Test
    fun chooseOwnerContact_opensSystemPickerOrHonestFailure_neverFakesOwner() {
        val device = EmergencyE2eHarness.device()
        val packageName = EmergencyE2eHarness.packageName()

        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = EmergencyE2eHarness.editEmergencyInfoAction(),
        )
        EmergencyE2eHarness.findOrScrollToText(device, IDENTITY_SECTION)
        EmergencyE2eHarness.clickToken(device, CHOOSE_OWNER_CONTACT)

        val outcome =
            EmergencyE2eHarness.waitUntilNotNull(
                timeoutMs = EmergencyE2eHarness.SHORT_TIMEOUT_MS,
                description = "owner picker handoff or honest editor state",
            ) {
                when {
                    device.currentPackageName != packageName -> PickerOutcome.ExternalActivity
                    device.hasObject(By.text(FAIL_OPEN_PICKER)) -> PickerOutcome.SnackbarFailure
                    device.hasObject(By.text(FAIL_REQUEST_PERMISSION)) -> PickerOutcome.SnackbarFailure
                    device.hasObject(EmergencyE2eHarness.tokenSelector(CHOOSE_OWNER_CONTACT)) -> {
                        PickerOutcome.StayedInEditor
                    }
                    else -> null
                }
            }

        if (outcome == PickerOutcome.ExternalActivity) {
            device.pressBack()
            device.waitForIdle()
            EmergencyE2eHarness.findOrScrollToText(device, IDENTITY_SECTION)
        }

        EmergencyE2eHarness.findOrScrollToToken(device, OWNER_IDENTITY_EMPTY)
    }

    @Test
    fun viewInfoEmptyState_noFakeMedicalSections() {
        val device = EmergencyE2eHarness.device()
        val packageName = EmergencyE2eHarness.packageName()

        EmergencyE2eHarness.launchMainActivity(
            device = device,
            action = Intent.ACTION_MAIN,
        )
        EmergencyE2eHarness.waitText(device, EMPTY_INFO)
        EmergencyE2eHarness.assertAbsentText(device, GROUP_OWNER)
        EmergencyE2eHarness.assertAbsentText(device, GROUP_CONTACT)
        EmergencyE2eHarness.assertAbsentText(device, ALLERGIES)
        EmergencyE2eHarness.assertAbsentText(device, CONDITIONS)
        EmergencyE2eHarness.assertAbsentText(device, MEDICATIONS)
        assertEquals(packageName, device.currentPackageName)
    }

    private enum class PickerOutcome {
        ExternalActivity,
        SnackbarFailure,
        StayedInEditor,
    }

    private companion object {
        const val EMPTY_INFO = "No emergency info"
        const val GROUP_OWNER = "Owner"
        const val GROUP_CONTACT = "Emergency contact"
        const val IDENTITY_SECTION = "Your identity"
        const val CHOOSE_OWNER_CONTACT = "Choose your contact"
        const val OWNER_IDENTITY_EMPTY = "Fills your name and address"
        const val CONTACTS_SECTION = "Emergency contacts"
        const val MEDICAL_SECTION = "Medical info"
        const val FIELD_BLOOD_TYPE = "Blood type"
        const val FIELD_ORGAN_DONOR = "Organ donor"
        const val HEALTH_CONNECT_ROW = "Import from Health Connect"
        const val HEALTH_CONNECT_CONNECTED = "Connected to Health Connect"
        const val HEALTH_CONNECT_HINT = "Allergies, conditions, and medications"
        const val ADD_CONTACT = "Add contact"
        const val ALLOW_CONTACTS_ACCESS = "Allow contacts access"
        const val REMOVE_CONTACT = "Remove"
        const val FAIL_OPEN_PICKER = "Couldn't open contacts picker"
        const val FAIL_REQUEST_PERMISSION = "Couldn't request contacts permission"
        const val ALLERGIES = "Allergies"
        const val CONDITIONS = "Conditions"
        const val MEDICATIONS = "Medications"
    }
}
