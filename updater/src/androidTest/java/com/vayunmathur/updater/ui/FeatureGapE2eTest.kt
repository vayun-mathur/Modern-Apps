package com.vayunmathur.updater.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.updater.platform.UpdaterPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E for Updater: Settings/about surface + deterministic check.
 *
 * Entry is `android.settings.SYSTEM_UPDATE_SETTINGS` — there is no launcher
 * intent and no separate Settings/About route (`Route` is only `Loading` and
 * `Home`). "Settings/about" is therefore the Home screen itself: the status
 * card's current-build line (`Current build …` / `Current build unknown`) plus
 * the `Update preferences` section (`Install updates automatically`,
 * `Use mobile data`).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Before
    fun setUp() {
        UpdaterE2eFixture.resetState()
    }

    @After
    fun tearDown() {
        UpdaterE2eFixture.resetState()
    }

    @Test
    fun settingsAbout_showsCurrentBuildAndUpdatePreferences() {
        val device = UpdaterE2eFixture.launchUpdater()
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.APP_NAME)
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_NOW)
        // About: the running build is named, or honestly unknown.
        UpdaterE2eFixture.waitAny(
            device,
            UpdaterE2eFixture.CURRENT_BUILD_PREFIX,
            UpdaterE2eFixture.BUILD_UNKNOWN,
        )
        // Settings: the preferences section and both switch rows with descriptions.
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.PREFERENCES)
        UpdaterE2eFixture.waitTextOrContains(device, UpdaterE2eFixture.AUTO_INSTALL)
        UpdaterE2eFixture.waitTextOrContains(device, UpdaterE2eFixture.AUTO_INSTALL_DESC)
        UpdaterE2eFixture.waitTextOrContains(device, UpdaterE2eFixture.METERED)
        UpdaterE2eFixture.waitTextOrContains(device, UpdaterE2eFixture.METERED_DESC)
        assertEquals(UpdaterE2eFixture.packageName(), device.currentPackageName)
    }

    @Test
    fun settingsAbout_autoInstallRow_togglesStateAndGatesMobileData() {
        val device = UpdaterE2eFixture.launchUpdater()
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.AUTO_INSTALL,
            expectedChecked = true,
            expectedEnabled = true,
        )
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.METERED,
            expectedChecked = false,
            expectedEnabled = true,
        )

        // Turning auto-install OFF flips the switch, persists false, and disables Use mobile data.
        UpdaterE2eFixture.clickText(device, UpdaterE2eFixture.AUTO_INSTALL)
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.AUTO_INSTALL,
            expectedChecked = false,
            expectedEnabled = true,
        )
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.METERED,
            expectedChecked = false,
            expectedEnabled = false,
        )
        UpdaterE2eFixture.awaitDataStoreBoolean(UpdaterPreferences.AUTO_INSTALL, default = true, expected = false)

        // Turning auto-install back ON restores enabled state on Use mobile data.
        UpdaterE2eFixture.clickText(device, UpdaterE2eFixture.AUTO_INSTALL)
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.AUTO_INSTALL,
            expectedChecked = true,
            expectedEnabled = true,
        )
        UpdaterE2eFixture.awaitSwitchState(
            device,
            UpdaterE2eFixture.METERED,
            expectedChecked = false,
            expectedEnabled = true,
        )
        UpdaterE2eFixture.awaitDataStoreBoolean(UpdaterPreferences.AUTO_INSTALL, default = true, expected = true)
        assertEquals(UpdaterE2eFixture.packageName(), device.currentPackageName)
    }

    @Test
    fun checkUpdate_online_honestTerminalState() {
        // Deterministic fixture response so the test never depends on live internet.
        UpdaterE2eFixture.installBodyOverride(UpdaterE2eFixture.upToDateMetadataLine())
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
        // Terminal headline reached; pre-check label must not remain the headline.
        assertNull(
            "check left the pre-check headline in place",
            device.findObject(By.text(UpdaterE2eFixture.NOT_CHECKED)),
        )
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_NOW)
        assertEquals(UpdaterE2eFixture.packageName(), device.currentPackageName)
    }
}
