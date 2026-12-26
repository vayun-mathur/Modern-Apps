package com.vayunmathur.everysync.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e smoke test: launches the app from clean state, grants every requested
 * permission, verifies the permission gate never appears, checks the empty
 * accounts list, opens Settings to verify its controls, and returns cleanly.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    private val harness = EverySyncE2eHarness()

    @Before
    fun setUp() {
        harness.resetAppState()
        harness.installRelay()
    }

    @After
    fun tearDown() {
        harness.resetAppState()
        harness.uninstallRelay()
    }

    @Test
    fun launch_grantsPermissions_showsAccountsList() {
        harness.launch()

        // Past the permission screen: the accounts-list empty state is showing.
        harness.waitText(NO_ACCOUNTS_TEXT, CONTENT_TIMEOUT_MS)

        // Core interaction: open Settings from the accounts list, verify
        // its fixed controls, then return without mutating state.
        harness.clickDesc(SETTINGS_DESC)
        harness.waitText(SETTINGS_TITLE, CONTENT_TIMEOUT_MS)
        harness.waitText(INTERVAL_LABEL, CONTENT_TIMEOUT_MS)
        harness.waitText(WIFI_ONLY_LABEL, CONTENT_TIMEOUT_MS)
        harness.waitText(CONFLICT_LABEL, CONTENT_TIMEOUT_MS)

        harness.device.pressBack()
        assertNotNull(
            "accounts list never reappeared after Back",
            harness.device.wait(Until.findObject(By.text(NO_ACCOUNTS_TEXT)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        const val CONTENT_TIMEOUT_MS = 15_000L
        const val NO_ACCOUNTS_TEXT = "No accounts yet"
        const val SETTINGS_DESC = "Settings"
        const val SETTINGS_TITLE = "Settings"
        const val INTERVAL_LABEL = "Sync interval (minutes)"
        const val WIFI_ONLY_LABEL = "Sync on Wi-Fi only"
        const val CONFLICT_LABEL = "Conflict resolution"
    }
}
