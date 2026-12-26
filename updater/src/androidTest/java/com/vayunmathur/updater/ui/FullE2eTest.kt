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
 * Full E2E smoke test: launches the updater via `android.settings.SYSTEM_UPDATE_SETTINGS`,
 * grants every headlessly grantable requested permission, and asserts it resolves
 * `Route.Loading` -> `Route.Home` with its status card and preferences section rather
 * than a permission gate.
 *
 * There is no launcher intent to launch: MainActivity deliberately shows no launcher
 * icon and only answers `android.settings.SYSTEM_UPDATE_SETTINGS`.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on hidden
 * InputManager APIs that no longer exist on current releases.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Before
    fun setUp() {
        UpdaterE2eFixture.resetState()
    }

    @After
    fun tearDown() {
        UpdaterE2eFixture.resetState()
    }

    @Test
    fun launch_grantsPermissions_showsUpdaterScreen() {
        val device = UpdaterE2eFixture.launchUpdater()

        assertNull(
            "permission gate is showing; :updater must not render a permission gate",
            device.findObject(By.text(UpdaterE2eFixture.PERMISSION_GATE_TITLE)),
        )
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.APP_NAME)
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.NOT_CHECKED)
        UpdaterE2eFixture.waitAny(
            device,
            UpdaterE2eFixture.CURRENT_BUILD_PREFIX,
            UpdaterE2eFixture.BUILD_UNKNOWN,
        )
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_NOW)
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.PREFERENCES)
        assertEquals(UpdaterE2eFixture.packageName(), device.currentPackageName)
    }
}
