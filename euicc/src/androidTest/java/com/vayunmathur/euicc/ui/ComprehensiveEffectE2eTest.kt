package com.vayunmathur.euicc.ui

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.euicc.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect e2e for the eUICC LPA on live activities (`AddEsimActivity`
 * and `LuiActivity`): assertions verify real UI effects in the accessibility tree
 * after user interactions, intent handoffs, and `EuiccSnapshotCache`-seeded startup.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Before
    fun setUp() {
        EuiccE2eSupport.clearSnapshotCache()
    }

    @After
    fun tearDown() {
        EuiccE2eSupport.clearSnapshotCache()
    }

    @Test
    fun activationCodeInvalidFormat_rejectedAndNoProfileAdded() {
        val device = EuiccE2eSupport.launchAddEsim()

        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.enter_code_button))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.activation_code_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.activation_code_hint))

        EuiccE2eSupport.fillField(0, "not-a-code")

        val continueButton = EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.continue_label))
        assertFalse(
            "Continue must stay disabled for an invalid activation code",
            EuiccE2eSupport.isControlEnabled(continueButton),
        )

        // Tapping where Continue sits must not start a download or leave the screen.
        val bounds = continueButton.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(500)
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.activation_code_title))
        assertNull(
            "download flow must not start for an invalid code",
            device.findObject(By.text(EuiccE2eSupport.str(R.string.carrier_confirm_title))),
        )
        assertNull(
            "download flow must not start for an invalid code",
            device.findObject(By.text(EuiccE2eSupport.str(R.string.installing_title))),
        )
        assertEquals(EuiccE2eSupport.packageName, device.currentPackageName)
    }

    @Test
    fun activationCodeValidationMatrix_trimmingAndCcFlag_toggleContinueAndHint() {
        val device = EuiccE2eSupport.launchAddEsim()
        val continueLabel = EuiccE2eSupport.str(R.string.continue_label)

        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.enter_code_button))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.activation_code_title))

        val invalidSamples =
            listOf(
                "",
                "   ",
                "2\$smdp.example.invalid\$MATCH",
                "1\$nodot\$MATCH",
                "1\$smdp.example.invalid\$",
                "1\$smdp.example.invalid\$BAD MATCH!",
            )
        for (sample in invalidSamples) {
            EuiccE2eSupport.fillField(0, sample)
            EuiccE2eSupport.waitCondition("Continue must remain disabled for '$sample'") {
                !EuiccE2eSupport.isControlEnabled(device.findObject(By.text(continueLabel)))
            }
        }

        // Valid raw code with surrounding whitespace trims and enables Continue.
        EuiccE2eSupport.fillField(0, "  ${EuiccE2eSupport.VALID_RAW_CODE}  ")
        EuiccE2eSupport.waitCondition("Continue must enable for padded valid raw code") {
            EuiccE2eSupport.isControlEnabled(device.findObject(By.text(continueLabel)))
        }
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.wizard_confirmation_code_hint))

        // Valid LPA code with $1 confirmation-code flag flips the supporting hint.
        EuiccE2eSupport.fillField(0, EuiccE2eSupport.VALID_LPA_CODE_WITH_CC)
        EuiccE2eSupport.waitCondition("Continue must stay enabled for $1 LPA code") {
            EuiccE2eSupport.isControlEnabled(device.findObject(By.text(continueLabel)))
        }
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.confirmation_code_title))

        // Clearing back to blank disables Continue again.
        EuiccE2eSupport.fillField(0, "")
        EuiccE2eSupport.waitCondition("Continue must disable when input is cleared") {
            !EuiccE2eSupport.isControlEnabled(device.findObject(By.text(continueLabel)))
        }
        assertEquals(EuiccE2eSupport.packageName, device.currentPackageName)
    }

    @Test
    fun addEsimActivity_invalidIntents_fallBackToChooser() {
        val invalidUris =
            listOf(
                Uri.parse("lpa:not-a-valid-code"),
                Uri.parse(
                    "https://evil.example.invalid/esim_qrcode_provisioning?carddata=${EuiccE2eSupport.VALID_LPA_CODE}",
                ),
                Uri.parse("https://esimsetup.android.com/esim_qrcode_provisioning?carddata=bad"),
            )
        for (uri in invalidUris) {
            val intent = Intent(Intent.ACTION_VIEW, uri)
            val device = EuiccE2eSupport.launchAddEsim(intent = intent, expectChooser = true)
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.add_profile_title))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.enter_code_button))
            assertEquals(EuiccE2eSupport.packageName, device.currentPackageName)
        }
    }

    @Test
    fun addEsimActivity_validLpaAndUniversalLink_settleOfflineToFailedAndCancelHome() {
        val validUris =
            listOf(
                Uri.parse("lpa:${EuiccE2eSupport.VALID_RAW_CODE}"),
                Uri.parse(
                    "https://esimsetup.android.com/esim_qrcode_provisioning?carddata=${EuiccE2eSupport.VALID_LPA_CODE}",
                ),
            )
        for (uri in validUris) {
            val intent = Intent(Intent.ACTION_VIEW, uri)
            val device = EuiccE2eSupport.launchAddEsim(intent = intent, expectChooser = false)

            // Offline & unprivileged without eUICC hardware: channel open fails fast
            // without any network request and renders FailedContent cleanly.
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.download_fail_dialog_title))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.download_fail_generic))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.try_again))

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.device_info_title))
            assertEquals(EuiccE2eSupport.packageName, device.currentPackageName)
        }
    }

    @Test
    fun luiActivity_unprivilegedNoCache_showsHomeAndUnavailableDeviceInfo() {
        val device = EuiccE2eSupport.launchLui()

        // Home settles out of Route.Loading into EuiccHomeScreen (with error or empty state).
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.device_info_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.add_profile_title))

        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.device_info_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.euicc_info_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.eid_number))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.sgp22_version))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.notifications_title))

        if (device.findObject(By.text(EuiccE2eSupport.str(R.string.eid_not_found))) != null) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.eid_not_found))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.unknown))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.no_notifications))
            assertNull(
                "EID dialog must not open when no EID is readable",
                device.findObject(By.text(EuiccE2eSupport.str(R.string.eid_qr_code_dialog_title))),
            )
        } else {
            EuiccE2eSupport.clickTextContains(EuiccE2eSupport.str(R.string.eid_number))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.eid_qr_code_dialog_title))
            assertTrue(
                "EID dialog must render the EID QR code",
                device.findObject(By.desc(EuiccE2eSupport.str(R.string.eid_qr_content_description))) != null,
            )
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.done))
            EuiccE2eSupport.waitGone(EuiccE2eSupport.str(R.string.eid_qr_code_dialog_title))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.sgp22_version))
        }
        assertEquals(EuiccE2eSupport.packageName, device.currentPackageName)
    }

    @Test
    fun luiActivity_seededSnapshotCache_drivesProfilesDialogsAndEidDialog() {
        EuiccE2eSupport.seedSnapshotCache()
        val device = EuiccE2eSupport.launchLui()

        // Seeded snapshot hydrates Route.Home immediately while live reload settles
        // (preserving cached profiles/EID/notifications when hardware is unavailable).
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.esim_enabled))
        EuiccE2eSupport.waitTextContains(EuiccE2eSupport.ENABLED_PROFILE.displayName)
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.available_carriers))
        EuiccE2eSupport.waitTextContains(EuiccE2eSupport.DISABLED_PROFILE.displayName)

        // Wait until live reload settles (`Add` toolbar button enabled => loading == false).
        EuiccE2eSupport.waitCondition("initial reload must settle so profile actions are enabled") {
            EuiccE2eSupport.isControlEnabled(
                device.findObject(By.pkg(EuiccE2eSupport.packageName).desc(EuiccE2eSupport.DESC_ADD)),
            )
        }

        // Open enabled profile -> verify detail + Rename/Disable/Erase dialogs -> cancel each.
        EuiccE2eSupport.clickTextContains(EuiccE2eSupport.ENABLED_PROFILE.displayName)
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.profile_status_enabled))
        EuiccE2eSupport.waitText(EuiccE2eSupport.ENABLED_PROFILE.iccidDisplay)

        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.rename))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.rename_profile_title))
        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
        EuiccE2eSupport.waitGone(EuiccE2eSupport.str(R.string.rename_profile_title))

        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.disable_profile_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.disable_carrier_dialog_title))
        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
        EuiccE2eSupport.waitGone(EuiccE2eSupport.str(R.string.disable_carrier_dialog_title))

        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.erase_sim_confirm_button))
        val eraseTitle =
            EuiccE2eSupport.str(R.string.erase_sim_dialog_title, EuiccE2eSupport.ENABLED_PROFILE.displayName)
        EuiccE2eSupport.waitText(eraseTitle)
        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
        EuiccE2eSupport.waitGone(eraseTitle)

        // Back to home -> open disabled profile -> Enable dialog shows current carrier switch copy.
        EuiccE2eSupport.clickDesc(EuiccE2eSupport.DESC_BACK)
        EuiccE2eSupport.clickTextContains(EuiccE2eSupport.DISABLED_PROFILE.displayName)
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.profile_status_disabled))
        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.enable_profile_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.enable_carrier_dialog_title))
        EuiccE2eSupport.waitText(
            EuiccE2eSupport.str(
                R.string.enable_carrier_dialog_text,
                EuiccE2eSupport.DISABLED_PROFILE.displayName,
                EuiccE2eSupport.ENABLED_PROFILE.displayName,
            ),
        )
        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
        EuiccE2eSupport.waitGone(EuiccE2eSupport.str(R.string.enable_carrier_dialog_title))

        // Back to home -> Device Info -> verify seeded EID, SVN, notifications, and EidDialog.
        EuiccE2eSupport.clickDesc(EuiccE2eSupport.DESC_BACK)
        EuiccE2eSupport.scrollToText(EuiccE2eSupport.str(R.string.device_info_title))
        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.device_info_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.FIXED_SVN)
        EuiccE2eSupport.waitText(
            EuiccE2eSupport.str(
                R.string.notification_title,
                EuiccE2eSupport.NOTIFICATION_INSTALL.seqNumber,
                EuiccE2eSupport.NOTIFICATION_INSTALL.operation,
            ),
        )

        EuiccE2eSupport.clickTextContains(EuiccE2eSupport.FIXED_EID)
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.eid_qr_code_dialog_title))
        EuiccE2eSupport.waitDesc(EuiccE2eSupport.str(R.string.eid_qr_content_description))
        EuiccE2eSupport.waitText(EuiccE2eSupport.FIXED_EID_GROUPED)
        EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.done))
        EuiccE2eSupport.waitGone(EuiccE2eSupport.str(R.string.eid_qr_code_dialog_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.FIXED_SVN)
        assertEquals(EuiccE2eSupport.packageName, device.currentPackageName)
    }
}
