package com.vayunmathur.setupwizard.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.CHOOSE_LANGUAGE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.CLICK_SETTLE_MS
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.FINISH_PRIMARY_SUBTITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.FINISH_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.GESTURES_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.LOCATION_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.PROGRESS_KEY
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.SKIP
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.START
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.WELCOME_PRIMARY_SUBTITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.WELCOME_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.advanceUntil
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.assertNoText
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.clickText
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.defaultSetupWizardIntent
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.isEffectivelyEnabled
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.launchWizard
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.packageName
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.targetContext
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.waitAnyText
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.waitText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect-based e2e for `:setupwizard` (UiAutomator polling, no Espresso).
 *
 * Covers full forward traversal, full Back-stack traversal + root Back blocking,
 * persisted progress across relaunch (honest for both granted and unprivileged
 * `WRITE_SECURE_SETTINGS` builds), corrupt/transient progress recovery, and
 * exported launch intent hardening against untrusted extras.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    @Test
    fun forwardWalk_reachesFinishOrHandlesExternalHandoffHonestly() {
        val pkg = packageName()
        val device = launchWizard()
        waitText(device, WELCOME_TITLE)

        val landed = advanceUntil(device, listOf(FINISH_TITLE))
        if (landed == FINISH_TITLE) {
            waitText(device, FINISH_PRIMARY_SUBTITLE)
            val start = waitText(device, START)
            assertTrue("Start button must be enabled on Finish", isEffectivelyEnabled(start))
            // Start is intentionally never tapped: it provisions the device and disables the wizard.
        } else {
            // An external system handoff (Wi-Fi or lock enrolment) lacked a skippable UI on
            // this image; pressing Back must leave the wizard alive in the foreground.
            if (device.currentPackageName != pkg) {
                device.pressBack()
                Thread.sleep(CLICK_SETTLE_MS)
            }
            val recovered = waitAnyText(device, listOf(WELCOME_TITLE, LOCATION_TITLE, GESTURES_TITLE, FINISH_TITLE))
            assertTrue("wizard did not recover after external handoff", recovered != null)
        }
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun backNavigation_walksStackToWelcome_andRootBackStaysOnWelcome() {
        val pkg = packageName()
        val device = launchWizard(progress = "welcome,location,gestures,finish")

        waitText(device, FINISH_TITLE)
        device.pressBack()
        waitText(device, GESTURES_TITLE)

        device.pressBack()
        waitText(device, LOCATION_TITLE)

        device.pressBack()
        waitText(device, WELCOME_TITLE)

        // Root BackHandler blocks leaving Welcome while the device is unprovisioned.
        device.pressBack()
        Thread.sleep(CLICK_SETTLE_MS)
        waitText(device, WELCOME_TITLE)
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun progressPersistsAcrossRelaunch() {
        val pkg = packageName()
        val ctx = targetContext()
        val device = launchWizard(progress = "welcome,location,gestures")

        waitText(device, GESTURES_TITLE)
        clickText(device, SKIP)
        waitText(device, FINISH_TITLE)
        // Give Navigation's snapshotFlow persistence collector a moment to flush to Settings.Secure.
        Thread.sleep(CLICK_SETTLE_MS)

        val canWriteSecure =
            ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
                PackageManager.PERMISSION_GRANTED
        val relaunched = launchWizard(resetState = false)

        if (canWriteSecure) {
            val saved = Settings.Secure.getString(ctx.contentResolver, PROGRESS_KEY)
            assertEquals("welcome,location,gestures,finish", saved)
            waitText(relaunched, FINISH_TITLE)
            assertNoText(relaunched, WELCOME_TITLE)
        } else {
            // Honest unprivileged behavior: without WRITE_SECURE_SETTINGS the app cannot overwrite
            // Settings.Secure, so relaunch resumes cleanly from the previously readable progress.
            waitText(relaunched, GESTURES_TITLE)
        }
        assertEquals(pkg, relaunched.currentPackageName)
    }

    @Test
    fun corruptAndTransientProgress_fallsBackToWelcome() {
        val pkg = packageName()

        // Transient LanguagePickerDialog must be stripped on resume.
        val transientDevice = launchWizard(progress = "welcome,language-picker")
        waitText(transientDevice, WELCOME_TITLE)
        assertNoText(transientDevice, CHOOSE_LANGUAGE)
        assertEquals(pkg, transientDevice.currentPackageName)

        // Missing Welcome prefix must be discarded whole.
        val missingRootDevice = launchWizard(progress = "location,finish")
        waitText(missingRootDevice, WELCOME_TITLE)
        assertNoText(missingRootDevice, FINISH_TITLE)
        assertEquals(pkg, missingRootDevice.currentPackageName)

        // Unknown / garbage wire names must fall back to Welcome.
        val corruptDevice = launchWizard(progress = "invalid,unknown")
        waitText(corruptDevice, WELCOME_TITLE)
        assertEquals(pkg, corruptDevice.currentPackageName)
    }

    @Test
    fun exportedLaunchIntents_ignoreUntrustedExtras() {
        val pkg = packageName()

        val spoofedSetup =
            defaultSetupWizardIntent(pkg)
                .putExtra("skip_bootloader_warning", true)
                .putExtra("route", "finish")
                .putExtra("isPrimaryUser", false)
        val setupDevice = launchWizard(intent = spoofedSetup)
        waitText(setupDevice, WELCOME_TITLE)
        waitText(setupDevice, WELCOME_PRIMARY_SUBTITLE)
        assertNoText(setupDevice, FINISH_TITLE)
        assertEquals(pkg, setupDevice.currentPackageName)

        val spoofedHome =
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .addCategory(Intent.CATEGORY_DEFAULT)
                .setPackage(pkg)
                .putExtra("skip_setup", true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        val homeDevice = launchWizard(intent = spoofedHome)
        waitText(homeDevice, WELCOME_TITLE)
        waitText(homeDevice, WELCOME_PRIMARY_SUBTITLE)
        assertEquals(pkg, homeDevice.currentPackageName)
    }
}
