package com.vayunmathur.setupwizard.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.setupwizard.platform.SetupIntents
import com.vayunmathur.setupwizard.platform.SystemSetup
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.ACCESSIBILITY
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.CANCEL
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.CHOOSE_LANGUAGE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.CLICK_SETTLE_MS
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.CONTINUE_UNLOCKED
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.CONTINUE_UNLOCKED_PREFIX
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.EMERGENCY_CALL
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.FINISH_PRIMARY_SUBTITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.FINISH_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.GESTURES_DESC
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.GESTURES_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.LOCATION_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.NEXT
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_LOCK_GUIDE_INTRO
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_LOCK_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_LOCK_URL
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_UNLOCKED_WARNING
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_UNLOCK_ACK_RISKS
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_UNLOCK_COUNTDOWN_READY
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_UNLOCK_DESC
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.POLL_INTERVAL_MS
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.REBOOT_FAILED_MESSAGE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.REBOOT_TO_BOOTLOADER
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.RESTORE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.RESTORE_DESC
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.RESTORE_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.SHORT_TIMEOUT_MS
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.SKIP
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.START
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.TRY_IT
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.USE_LOCATION
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.USE_LOCATION_DESC
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.WELCOME_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.WIFI_SCANNING
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.WIFI_SCANNING_DESC
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.assertNoText
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.clickText
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.expectedLanguageLabel
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.isEffectivelyChecked
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.isEffectivelyEnabled
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.launchWizard
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.packageName
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.resetWizardState
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.targetContext
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.trySkipExternalHandoff
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.waitAnyText
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.waitText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-level E2E coverage across every step and dialog in `:setupwizard`'s
 * real [com.vayunmathur.setupwizard.MainActivity] + [com.vayunmathur.setupwizard.Navigation]:
 * Welcome (language picker, accessibility, emergency call), OEM unlock warning
 * (countdown, consent checkbox, unprivileged reboot failure, continue, back),
 * Location (switches + unprivileged honesty), Security handoff, Migration
 * (available vs auto-skip), Gestures (Skip + Try it), Finish, and debug-flag
 * gating.
 *
 * Uses seeded `Settings.Secure` progress (`setupwizard_progress`) where steps
 * follow external system handoffs so each step is verified deterministically
 * on an offline headless `Medium_Phone` emulator.
 *
 * UiDevice polling, not compose-test (see [SetupWizardE2eHarness] for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun languagePicker_opensFromWelcome_cancelsAndDismissesOnBack() {
        val pkg = packageName()
        val ctx = targetContext()
        val device = launchWizard()
        val languageLabel = expectedLanguageLabel(ctx)

        waitText(device, WELCOME_TITLE)
        clickText(device, languageLabel)
        waitText(device, CHOOSE_LANGUAGE)

        val locales = SystemSetup(ctx).availableLocales()
        assertTrue("system asset locales should not be empty", locales.isNotEmpty())
        val firstLocaleLabel = locales.first().let { it.getDisplayName(it) }
        waitText(device, firstLocaleLabel)

        clickText(device, CANCEL)
        assertNoText(device, CHOOSE_LANGUAGE)
        waitText(device, WELCOME_TITLE)

        // Reopen and verify system Back also dismisses the dialog route.
        clickText(device, languageLabel)
        waitText(device, CHOOSE_LANGUAGE)
        device.pressBack()
        assertNoText(device, CHOOSE_LANGUAGE)
        waitText(device, WELCOME_TITLE)
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun welcome_accessibilityAndEmergencyCall_behaveHonestly() {
        val pkg = packageName()
        val ctx = targetContext()
        val device = launchWizard()
        waitText(device, WELCOME_TITLE)

        val canCall =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_CALLING)
            } else {
                ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
            }
        if (canCall) {
            waitText(device, EMERGENCY_CALL)
        } else {
            assertNoText(device, EMERGENCY_CALL)
        }

        // Accessibility opens system setup accessibility or degrades cleanly without crashing.
        clickText(device, ACCESSIBILITY)
        if (device.currentPackageName != pkg) {
            device.pressBack()
            Thread.sleep(CLICK_SETTLE_MS)
        }
        waitText(device, WELCOME_TITLE)
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun oemUnlock_countdownGatesContinue_rebootFailsHonestly_andBackReturnsToWelcome() {
        val pkg = packageName()
        val ctx = targetContext()
        val device = launchWizard(progress = "welcome,oem-unlock")

        waitText(device, OEM_LOCK_TITLE)
        waitText(device, OEM_UNLOCKED_WARNING)
        waitText(device, OEM_UNLOCK_DESC)
        waitText(device, OEM_LOCK_GUIDE_INTRO)
        waitText(device, OEM_LOCK_URL)
        waitText(device, REBOOT_TO_BOOTLOADER)
        waitText(device, OEM_UNLOCK_ACK_RISKS)

        // While the 10s countdown is active, ticking consent alone must not enable Continue.
        val countdownButton = device.wait(Until.findObject(By.textContains(CONTINUE_UNLOCKED_PREFIX)), SHORT_TIMEOUT_MS)
        if (countdownButton != null) {
            assertFalse("Continue must be disabled during countdown", isEffectivelyEnabled(countdownButton))
            clickText(device, OEM_UNLOCK_ACK_RISKS)
            val stillCounting = device.findObject(By.textContains(CONTINUE_UNLOCKED_PREFIX))
            if (stillCounting != null) {
                assertFalse(
                    "Continue must stay disabled during countdown even when ticked",
                    isEffectivelyEnabled(stillCounting),
                )
            }
            // Untick so we also exercise the countdown-ready live announcement at 0s.
            clickText(device, OEM_UNLOCK_ACK_RISKS)
        }

        // Wait for countdown completion (10s timer + margin).
        val readyContinue = waitText(device, CONTINUE_UNLOCKED, timeoutMs = OEM_COUNTDOWN_WAIT_MS)
        waitText(device, OEM_UNLOCK_COUNTDOWN_READY)
        assertFalse("Continue must stay disabled at 0s until consent is ticked", isEffectivelyEnabled(readyContinue))

        // On an unprivileged emulator without REBOOT permission, Reboot shows an honest error.
        if (ctx.checkSelfPermission(Manifest.permission.REBOOT) != PackageManager.PERMISSION_GRANTED) {
            clickText(device, REBOOT_TO_BOOTLOADER)
            waitText(device, OEM_LOCK_TITLE)
            // Snackbar may auto-dismiss quickly under slow CI, so accept either visible or clean stay.
            device.wait(Until.findObject(By.text(REBOOT_FAILED_MESSAGE)), SHORT_TIMEOUT_MS)
            assertEquals(pkg, device.currentPackageName)
        }

        // Ticking consent enables Continue and dismisses the countdown-ready prompt.
        clickText(device, OEM_UNLOCK_ACK_RISKS)
        assertNoText(device, OEM_UNLOCK_COUNTDOWN_READY)
        val enabledContinue = waitText(device, CONTINUE_UNLOCKED)
        assertTrue("Continue must be enabled after countdown + consent", isEffectivelyEnabled(enabledContinue))

        // Clicking Continue replaces OemUnlock with the post-Welcome step (Wifi handoff / Location).
        clickText(device, CONTINUE_UNLOCKED)
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        var leftOemUnlock = false
        while (System.currentTimeMillis() < deadline) {
            if (device.currentPackageName != pkg || device.findObject(By.text(OEM_LOCK_TITLE)) == null) {
                leftOemUnlock = true
                break
            }
            Thread.sleep(POLL_INTERVAL_MS)
        }
        assertTrue("Continue unlocked must advance off OemUnlock", leftOemUnlock)

        // Back from OemUnlock returns to Welcome.
        val backDevice = launchWizard(progress = "welcome,oem-unlock")
        waitText(backDevice, OEM_LOCK_TITLE)
        backDevice.pressBack()
        waitText(backDevice, WELCOME_TITLE)
        assertEquals(pkg, backDevice.currentPackageName)
    }

    @Test
    fun location_rendersBothSwitches_andTogglesHonestlyWhenUnprivileged() {
        val pkg = packageName()
        val ctx = targetContext()
        val system = SystemSetup(ctx)
        val device = launchWizard(progress = "welcome,location")

        waitText(device, LOCATION_TITLE)
        val useLocation = waitText(device, USE_LOCATION)
        waitText(device, USE_LOCATION_DESC)
        val wifiScanning = waitText(device, WIFI_SCANNING)
        waitText(device, WIFI_SCANNING_DESC)
        waitText(device, NEXT)

        assertEquals(system.isLocationEnabled(), isEffectivelyChecked(useLocation))
        clickText(device, USE_LOCATION)
        waitText(device, LOCATION_TITLE)
        assertEquals(system.isLocationEnabled(), isEffectivelyChecked(waitText(device, USE_LOCATION)))

        if (isEffectivelyEnabled(wifiScanning)) {
            clickText(device, WIFI_SCANNING)
            waitText(device, LOCATION_TITLE)
            assertEquals(
                system.isWifiScanningAlwaysAvailable(),
                isEffectivelyChecked(waitText(device, WIFI_SCANNING)),
            )
        }
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun securityHandoff_launchesOrAutoSkipsHonestly() {
        val pkg = packageName()
        val device = launchWizard(progress = "welcome,location")

        waitText(device, LOCATION_TITLE)
        clickText(device, NEXT)

        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        var leftLocation = false
        while (System.currentTimeMillis() < deadline) {
            if (device.currentPackageName != pkg ||
                POST_SECURITY_MARKERS.any { device.findObject(By.text(it)) != null }
            ) {
                leftLocation = true
                break
            }
            Thread.sleep(POLL_INTERVAL_MS)
        }
        assertTrue("Location Next never launched Security handoff or auto-skipped", leftLocation)

        if (device.currentPackageName != pkg) {
            // System lock/biometric enrolment opened (may include a "Skip" -> "Skip anyway"
            // confirmation dialog): dismiss external handoff screens cleanly until back in-app.
            repeat(5) {
                if (device.currentPackageName == pkg) return@repeat
                if (!trySkipExternalHandoff(device)) {
                    device.pressBack()
                    Thread.sleep(CLICK_SETTLE_MS)
                }
            }
            val recovered = waitAnyText(device, listOf(LOCATION_TITLE) + POST_SECURITY_MARKERS)
            assertTrue("expected Location or post-Security step after handoff, got $recovered", recovered != null)
        } else {
            val landed = waitAnyText(device, POST_SECURITY_MARKERS)
            assertTrue("expected post-Security step in-app, got $landed", landed != null)
        }
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun migration_showsRestoreScreenOrAutoSkipsHonestly() {
        val pkg = packageName()
        val ctx = targetContext()
        val hasRestoreHandler = SetupIntents.restoreBackup(ctx) != null
        val device = launchWizard(progress = "welcome,location,migration")

        if (hasRestoreHandler) {
            waitText(device, RESTORE_TITLE)
            waitText(device, RESTORE_DESC)
            waitText(device, RESTORE)
            waitText(device, SKIP)
            clickText(device, SKIP)
            waitText(device, GESTURES_TITLE)
        } else {
            // Honest auto-skip when com.vayunmathur.backup.RESTORE_BACKUP is absent.
            waitText(device, GESTURES_TITLE)
            assertNoText(device, RESTORE_TITLE)
        }
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun gestures_skipAdvancesToFinish_andTryItHandlesUnavailableHonestly() {
        val pkg = packageName()
        val skipDevice = launchWizard(progress = "welcome,location,gestures")

        waitText(skipDevice, GESTURES_TITLE)
        waitText(skipDevice, GESTURES_DESC)
        waitText(skipDevice, TRY_IT)
        waitText(skipDevice, SKIP)
        clickText(skipDevice, SKIP)
        waitText(skipDevice, FINISH_TITLE)
        assertEquals(pkg, skipDevice.currentPackageName)

        // Exercise "Try it": either external GESTURE_SANDBOX opens or missing handler advances cleanly.
        val tryDevice = launchWizard(progress = "welcome,location,gestures")
        waitText(tryDevice, GESTURES_TITLE)
        clickText(tryDevice, TRY_IT)
        if (tryDevice.currentPackageName != pkg) {
            tryDevice.pressBack()
            Thread.sleep(CLICK_SETTLE_MS)
            val recovered = waitAnyText(tryDevice, listOf(GESTURES_TITLE, FINISH_TITLE))
            assertTrue("expected Gestures or Finish after tutorial Back, got $recovered", recovered != null)
        } else {
            waitText(tryDevice, FINISH_TITLE)
        }
        assertEquals(pkg, tryDevice.currentPackageName)
    }

    @Test
    fun finish_reachedWithStartPresent_neverTapped() {
        val pkg = packageName()
        val device = launchWizard(progress = "welcome,location,gestures,finish")

        waitText(device, FINISH_TITLE)
        waitText(device, FINISH_PRIMARY_SUBTITLE)
        val start = waitText(device, START)
        assertTrue("Start button must be enabled on Finish", isEffectivelyEnabled(start))
        // Start is intentionally not tapped: it provisions the device and disables this wizard.
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun debugFlags_divertWelcomeToOemUnlockOnlyOnDebuggableOs() {
        val pkg = packageName()
        val ctx = targetContext()
        val debuggableOs = SystemSetup(ctx).isOsDebuggable
        try {
            val device =
                launchWizard(
                    debugFlags = "isDeviceOemUnlocked_override=true,enableUnlockedBootloaderHandling=true",
                )
            waitText(device, WELCOME_TITLE)
            if (debuggableOs) {
                waitText(device, OEM_UNLOCKED_WARNING)
                waitText(device, OEM_LOCK_URL)
                clickText(device, NEXT)
                waitText(device, OEM_LOCK_TITLE)
                assertEquals(pkg, device.currentPackageName)
            } else {
                assertNoText(device, OEM_UNLOCKED_WARNING)
            }
        } finally {
            resetWizardState()
        }
    }

    private companion object {
        const val OEM_COUNTDOWN_WAIT_MS = 18_000L
        val POST_SECURITY_MARKERS = listOf(RESTORE_TITLE, GESTURES_TITLE, FINISH_TITLE)
    }
}
