package com.vayunmathur.euicc.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.euicc.R
import com.vayunmathur.euicc.Route
import com.vayunmathur.library.util.NavBackStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Deterministic on-device E2E coverage for `AddSimScreen`, `ActivationCodeScreen`
 * (validation, trimming, optional IMEI/confirmation code, `$1` flag, Back/Cancel),
 * and `QrScannerScreen` fallback bodies (`QrPermissionDeniedBody` and
 * `QrScannerGrantedBody` camera-unavailable state).
 */
@RunWith(AndroidJUnit4::class)
class ActivationAndQrE2eTest {
    @Test
    fun addSimScreen_routesToScanQrActivationCodeAndBack() {
        val backStack = NavBackStack<Route>(arrayOf(Route.Home, Route.AddSim))

        EuiccE2eSupport.withComposeHost(
            content = { AddSimScreen(backStack = backStack) },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.add_profile_title))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.add_sim_body))

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.scan_qr_button))
            assertEquals(Route.ScanQr, backStack.last())
            backStack.pop()

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.enter_code_button))
            assertEquals(Route.ActivationCode, backStack.last())
            backStack.pop()

            EuiccE2eSupport.clickDesc(EuiccE2eSupport.DESC_BACK)
            assertEquals(Route.Home, backStack.last())
        }
    }

    @Test
    fun activationCodeScreen_validatesTrimsAndSubmitsWithOptionalFields() {
        val backStack = NavBackStack<Route>(arrayOf(Route.Home, Route.AddSim, Route.ActivationCode))
        val continueLabel = EuiccE2eSupport.str(R.string.continue_label)

        EuiccE2eSupport.withComposeHost(
            content = { ActivationCodeScreen(backStack = backStack) },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.activation_code_title))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.activation_code_text))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.activation_code_hint))
            assertFalse(EuiccE2eSupport.isControlEnabled(EuiccE2eSupport.waitText(continueLabel)))

            // Malformed codes keep Continue disabled.
            val badCodes =
                listOf(
                    "not-a-code",
                    "2\$smdp.example.invalid\$ID",
                    "1\$nodot\$ID",
                    "1\$smdp.example.invalid\$",
                )
            for (bad in badCodes) {
                EuiccE2eSupport.fillField(0, bad)
                EuiccE2eSupport.waitCondition("Continue must remain disabled for '$bad'") {
                    !EuiccE2eSupport.isControlEnabled(EuiccE2eSupport.device.findObject(By.text(continueLabel)))
                }
            }

            // Valid padded $1 code enables Continue, flips CC hint, and trims on submit.
            EuiccE2eSupport.fillField(0, "  ${EuiccE2eSupport.VALID_LPA_CODE_WITH_CC}  ")
            EuiccE2eSupport.waitCondition("Continue must enable for valid padded LPA code") {
                EuiccE2eSupport.isControlEnabled(EuiccE2eSupport.device.findObject(By.text(continueLabel)))
            }
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.confirmation_code_title))

            EuiccE2eSupport.fillField(1, "  ${EuiccE2eSupport.FIXED_IMEI}  ")
            EuiccE2eSupport.fillField(2, "  ${EuiccE2eSupport.FIXED_CONFIRMATION_CODE}  ")

            EuiccE2eSupport.clickText(continueLabel)
            val route = backStack.last() as Route.Download
            assertEquals(EuiccE2eSupport.VALID_LPA_CODE_WITH_CC, route.activationCode)
            assertEquals(EuiccE2eSupport.FIXED_IMEI, route.imei)
            assertEquals(EuiccE2eSupport.FIXED_CONFIRMATION_CODE, route.confirmationCode)
        }
    }

    @Test
    fun activationCodeScreen_scanInsteadAndBackNavigation() {
        val backStack = NavBackStack<Route>(arrayOf(Route.Home, Route.AddSim, Route.ActivationCode))

        EuiccE2eSupport.withComposeHost(
            content = { ActivationCodeScreen(backStack = backStack) },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.activation_code_title))

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.activation_code_scan_button))
            assertEquals(Route.ScanQr, backStack.last())
            backStack.pop()

            EuiccE2eSupport.clickDesc(EuiccE2eSupport.DESC_BACK)
            assertEquals(Route.AddSim, backStack.last())
        }
    }

    @Test
    fun qrPermissionDeniedBody_exposesGrantSettingsAndCancelFallback() {
        var requests = 0
        var settingsOpens = 0
        var cancels = 0

        EuiccE2eSupport.withComposeHost(
            content = {
                QrPermissionDeniedBody(
                    modifier = Modifier.fillMaxSize(),
                    onRequest = { requests++ },
                    onOpenSettings = { settingsOpens++ },
                    onCancel = { cancels++ },
                )
            },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.camera_permission_required))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.camera_permission_rationale))

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.camera_permission_grant))
            assertEquals(1, requests)

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.camera_permission_settings))
            assertEquals(1, settingsOpens)

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
            assertEquals(1, cancels)
        }
    }

    @Test
    fun qrScannerGrantedBody_cameraUnavailableFallback_showsErrorAndCancelReturnsSafely() {
        var results = 0
        var cancels = 0

        EuiccE2eSupport.withComposeHost(
            content = {
                QrScannerGrantedBody(
                    modifier = Modifier.fillMaxSize(),
                    onResult = { results++ },
                    onCancel = { cancels++ },
                    initialCameraFailed = true,
                )
            },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.qr_scanner_camera_error))
            EuiccE2eSupport.waitDesc(EuiccE2eSupport.str(R.string.qr_scanner_viewfinder_description))
            assertTrue(EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.cancel)).isEnabled)

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
            assertEquals(1, cancels)
            assertEquals(0, results)
        }
    }
}
