package com.vayunmathur.euicc.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.euicc.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey e2e: drives the primary user journeys through the live
 * `AddEsimActivity` entry point:
 * - Add SIM chooser -> manual activation code entry -> validation enables Continue -> Back
 * - Add SIM chooser -> QR scanner -> honest camera/permission state -> Cancel back to chooser
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    @Before
    fun setUp() {
        EuiccE2eSupport.clearSnapshotCache()
    }

    @After
    fun tearDown() {
        EuiccE2eSupport.clearSnapshotCache()
    }

    @Test
    fun addSimToActivationCode_coreJourney() {
        val device = EuiccE2eSupport.launchAddEsim()

        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.enter_code_button))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.activation_code_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.activation_code_hint))

        // Continue starts disabled while the activation code field is empty.
        assertFalse(
            "Continue must start disabled on empty input",
            EuiccE2eSupport.isControlEnabled(EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.continue_label))),
        )

        EuiccE2eSupport.fillField(0, EuiccE2eSupport.VALID_LPA_CODE)
        EuiccE2eSupport.waitCondition("Continue should become enabled for valid LPA code") {
            EuiccE2eSupport.isControlEnabled(
                device.findObject(By.text(EuiccE2eSupport.str(R.string.continue_label))),
            )
        }
        assertTrue(
            EuiccE2eSupport.isControlEnabled(EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.continue_label))),
        )

        // Back returns cleanly to the Add SIM chooser without starting a download.
        EuiccE2eSupport.clickDesc(EuiccE2eSupport.DESC_BACK)
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.scan_qr_button))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.enter_code_button))
        assertEquals(EuiccE2eSupport.packageName, device.currentPackageName)
    }

    @Test
    fun addSimToScanQrAndCancel_coreJourney() {
        val device = EuiccE2eSupport.launchAddEsim()

        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.scan_qr_button))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.cancel))
        EuiccE2eSupport.waitCondition("scanner must display viewfinder, camera error, or permission wall") {
            device.findObject(By.desc(EuiccE2eSupport.str(R.string.qr_scanner_viewfinder_description))) != null ||
                device.findObject(By.text(EuiccE2eSupport.str(R.string.qr_scanner_camera_error))) != null ||
                device.findObject(By.text(EuiccE2eSupport.str(R.string.camera_permission_required))) != null
        }

        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.enter_code_button))
        assertEquals(EuiccE2eSupport.packageName, device.currentPackageName)
    }
}
