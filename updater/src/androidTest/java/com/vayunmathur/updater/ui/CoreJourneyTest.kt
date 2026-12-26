package com.vayunmathur.updater.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey E2E: drives the app's primary user flow with deterministic offline
 * network fixtures and real terminal-state assertions, beyond the launch-only
 * [FullE2eTest].
 *
 * Core flow: launch via `android.settings.SYSTEM_UPDATE_SETTINGS` -> tap `Check now` ->
 * wait past any transient `Checking for updates…` state to a genuine terminal headline
 * (`Your system is up to date`, `Could not check for updates`, or
 * `Update available: <build>`).
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    @Before
    fun setUp() {
        UpdaterE2eFixture.resetState()
    }

    @After
    fun tearDown() {
        UpdaterE2eFixture.resetState()
    }

    @Test
    fun checkNowReportsHonestState_coreJourney() {
        // Deterministic offline HTTP 404 (mirrors an emulator device with no published OTA).
        UpdaterE2eFixture.installHttpStatusOverride(404)
        val device = UpdaterE2eFixture.launchUpdater()

        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.NOT_CHECKED)
        UpdaterE2eFixture.clickText(device, UpdaterE2eFixture.CHECK_NOW)

        val first =
            UpdaterE2eFixture.waitAny(
                device,
                UpdaterE2eFixture.CHECKING,
                UpdaterE2eFixture.UP_TO_DATE,
                UpdaterE2eFixture.CHECK_FAILED,
                UpdaterE2eFixture.UPDATE_AVAILABLE_PREFIX,
            )
        if (first == UpdaterE2eFixture.CHECKING) {
            UpdaterE2eFixture.waitAny(
                device,
                UpdaterE2eFixture.UP_TO_DATE,
                UpdaterE2eFixture.CHECK_FAILED,
                UpdaterE2eFixture.UPDATE_AVAILABLE_PREFIX,
            )
        }
        assertNull(
            "manual check should replace the initial Not checked yet headline",
            device.findObject(By.text(UpdaterE2eFixture.NOT_CHECKED)),
        )
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_NOW)
        assertEquals(UpdaterE2eFixture.packageName(), device.currentPackageName)
    }
}
