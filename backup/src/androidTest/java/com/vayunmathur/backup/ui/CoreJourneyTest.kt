package com.vayunmathur.backup.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.backup.domain.crypto.Bip39
import com.vayunmathur.backup.platform.crypto.KeyManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey E2E: drives the full first-run setup flow end to end —
 * onboarding → generate 12-word BIP-39 recovery code → confirm saved →
 * configure WebDAV destination → automatic transition to Dashboard with
 * `reset()` back-stack semantics (Back never returns to Onboarding).
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    private val harness = BackupTestHarness()

    @Before
    fun setUp() {
        harness.resetAppState()
    }

    @After
    fun tearDown() {
        harness.resetAppState()
    }

    @Test
    fun generateRecoveryCode_andConfigureDestination_completesOnboardingToDashboard() {
        harness.launchMainActivity()
        harness.waitText("Set up Backup")
        harness.scrollToText("Recovery code")

        harness.clickText("Generate recovery code")
        val words = harness.parseNumberedRecoveryWords()
        assertTrue("generated recovery code must be valid BIP-39", Bip39.isValid(words))

        harness.clickText("I saved my code")
        harness.waitUntil(description = "master key persisted in KeyManager") {
            KeyManager(harness.targetContext).hasMasterKey()
        }
        harness.scrollToTop()
        harness.waitText("Recovery code saved")
        // Still on Onboarding until a destination is configured.
        harness.waitText("Set up Backup")

        harness.fillLabeledField("WebDAV URL", BackupTestHarness.TEST_WEBDAV_URL)
        harness.fillLabeledField("Username", BackupTestHarness.TEST_WEBDAV_USER)
        harness.fillLabeledField("Password", BackupTestHarness.TEST_WEBDAV_PASS)
        harness.clickText("Save WebDAV")

        // Key + destination now exist: Navigation resets directly to Dashboard.
        harness.waitText("Status")
        harness.waitText("WebDAV: ${BackupTestHarness.TEST_WEBDAV_URL}")
        harness.waitText("No backups yet")
        harness.scrollToText("What to back up")
        harness.assertTextAbsent("Set up Backup")
        assertEquals(harness.packageName, harness.device.currentPackageName)

        // Pressing Back from Dashboard must not return to Onboarding (reset(), not add()).
        harness.device.pressBack()
        harness.assertTextAbsent("Set up Backup")
    }
}
