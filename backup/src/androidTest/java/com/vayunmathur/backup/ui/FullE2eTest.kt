package com.vayunmathur.backup.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Launch E2E smoke tests: verifies cold launch into both primary startup routes
 * (`Route.Loading` → `Route.Onboarding` when unconfigured, and `Route.Loading` →
 * `Route.Dashboard` when already onboarded) without permission gates or crashes.
 *
 * Backup has no launcher intent by design — it is opened from Settings via the
 * transport's explicit `MainActivity` intent — so [BackupTestHarness.launchMainActivity]
 * starts `MainActivity` directly.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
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
    fun launch_showsOnboardingWithoutCrash() {
        harness.launchMainActivity()
        harness.waitText("Set up Backup")
        harness.waitText("Backup destination")
        harness.waitText("No destination selected")
        harness.assertTextAbsent("What to back up")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun launch_whenOnboarded_showsDashboardWithoutCrash() {
        harness.seedOnboardedSaf()
        harness.launchMainActivity()
        harness.waitText("Backup")
        harness.waitText("Status")
        harness.waitText("Folder: MyBackups")
        harness.waitText("What to back up")
        harness.assertTextAbsent("Set up Backup")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
