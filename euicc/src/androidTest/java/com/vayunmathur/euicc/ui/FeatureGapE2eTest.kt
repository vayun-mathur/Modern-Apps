package com.vayunmathur.euicc.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.euicc.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for the live unprivileged `AddEsimActivity` path:
 * - Unprivileged / no-hardware home state (no false empty-state assumption when
 *   `EuiccChannelManager` surfaces an error) and profile/dialog gate verification
 * - Device info unavailable EID + unknown SGP.22 + empty notifications state
 * - QR scanner honest camera/permission state + Cancel fallback to manual entry
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Before
    fun setUp() {
        EuiccE2eSupport.clearSnapshotCache()
    }

    @After
    fun tearDown() {
        EuiccE2eSupport.clearSnapshotCache()
    }

    @Test
    fun homeScreen_unprivilegedWithoutCache_blocksProfileDetailAndDialogs() {
        val device = EuiccE2eSupport.launchAddEsim()
        device.pressBack()

        // Wait for Home to settle: on an unprivileged/no-hardware emulator
        // `EuiccHomeScreen` renders AppScaffold(title = "EUICC") with an error
        // message plus Add SIM / Device info; on an empty privileged eUICC it
        // renders SetupScaffold("Set up an eSIM"). Both expose Device info.
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.device_info_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.add_profile_title))

        // Without any installed profile, neither ProfileDetail nor any
        // ICCID-keyed profile dialog may render.
        assertNull(
            "profile detail must not render without a profile",
            device.findObject(By.text(EuiccE2eSupport.str(R.string.profile_status))),
        )
        assertNull(
            "profile ICCID must not render without a profile",
            device.findObject(By.text(EuiccE2eSupport.str(R.string.profile_iccid))),
        )
        assertNull(
            "rename dialog must not be reachable without a profile",
            device.findObject(By.text(EuiccE2eSupport.str(R.string.rename_profile_title))),
        )
        assertNull(
            "enable dialog must not be reachable without a profile",
            device.findObject(By.text(EuiccE2eSupport.str(R.string.enable_carrier_dialog_title))),
        )
        assertNull(
            "disable dialog must not be reachable without a profile",
            device.findObject(By.text(EuiccE2eSupport.str(R.string.disable_carrier_dialog_title))),
        )
        assertEquals(EuiccE2eSupport.packageName, device.currentPackageName)
    }

    @Test
    fun deviceInfo_showsEuiccInfoAndNotificationsState() {
        val device = EuiccE2eSupport.launchAddEsim()
        device.pressBack()

        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.device_info_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.euicc_info_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.eid_number))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.sgp22_version))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.notifications_title))

        // On headless emulator without eUICC privilege, EID is absent, SGP.22
        // version is Unknown, and tapping the disabled EID row does not open
        // EidDialog.
        if (device.findObject(By.text(EuiccE2eSupport.str(R.string.eid_not_found))) != null) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.unknown))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.no_notifications))
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.eid_number))
            assertNull(
                "EID dialog must not open when EID is not found",
                device.findObject(By.text(EuiccE2eSupport.str(R.string.eid_qr_code_dialog_title))),
            )
        }
        assertEquals(EuiccE2eSupport.packageName, device.currentPackageName)
    }

    @Test
    fun scanQr_honestCameraState_cancelFallsBackToManualEntry() {
        val device = EuiccE2eSupport.launchAddEsim()

        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.scan_qr_button))

        // Wait on QrScannerScreen's own Cancel action first (avoiding matching
        // AddSimScreen's "Scan QR code" button text before navigation completes),
        // then confirm one of the honest scanner states renders.
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.cancel))
        EuiccE2eSupport.waitCondition("scanner never showed viewfinder, camera error, or permission wall") {
            device.findObject(By.desc(EuiccE2eSupport.str(R.string.qr_scanner_viewfinder_description))) != null ||
                device.findObject(By.text(EuiccE2eSupport.str(R.string.qr_scanner_camera_error))) != null ||
                device.findObject(By.text(EuiccE2eSupport.str(R.string.camera_permission_required))) != null
        }
        assertNull(
            "no download may start from an unscanned QR screen",
            device.findObject(By.text(EuiccE2eSupport.str(R.string.carrier_confirm_title))),
        )

        // Cancel returns to AddSimScreen so the user can fall back to manual entry.
        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.enter_code_button))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.activation_code_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.activation_code_hint))
        assertEquals(EuiccE2eSupport.packageName, device.currentPackageName)
    }
}
