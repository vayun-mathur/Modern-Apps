package com.vayunmathur.updater.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.updater.platform.UpdaterPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect E2E for Updater.
 *
 * Real strings (`UpdaterScreen.kt` / `strings.xml`): headline cycles
 * `Not checked yet` -> `Checking for updates…` -> `Your system is up to date`,
 * `Update available: <build>`, or `Could not check for updates` (with the
 * verbatim failure reason shown underneath).
 *
 * Uses deterministic [UpdaterE2eFixture] HTTPS overrides instead of mutating
 * global airplane-mode settings or sending protected `AIRPLANE_MODE`
 * broadcasts, so tests are 100% offline-reliable on headless `Medium_Phone`.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Before
    fun setUp() {
        UpdaterE2eFixture.resetState()
    }

    @After
    fun tearDown() {
        UpdaterE2eFixture.resetState()
    }

    @Test
    fun checkNow_statusChangesToTerminalState() {
        UpdaterE2eFixture.installBodyOverride(UpdaterE2eFixture.upToDateMetadataLine())
        val device = UpdaterE2eFixture.launchUpdater()

        val before =
            UpdaterE2eFixture.waitAny(
                device,
                UpdaterE2eFixture.NOT_CHECKED,
                UpdaterE2eFixture.UP_TO_DATE,
                UpdaterE2eFixture.CHECK_FAILED,
            )
        assertEquals(UpdaterE2eFixture.NOT_CHECKED, before)

        UpdaterE2eFixture.clickText(device, UpdaterE2eFixture.CHECK_NOW)
        val after =
            UpdaterE2eFixture.waitAny(
                device,
                UpdaterE2eFixture.CHECKING,
                UpdaterE2eFixture.UP_TO_DATE,
                UpdaterE2eFixture.CHECK_FAILED,
                UpdaterE2eFixture.UPDATE_AVAILABLE_PREFIX,
            )
        assertTrue(after.isNotEmpty())
        val terminal =
            if (after == UpdaterE2eFixture.CHECKING) {
                UpdaterE2eFixture.waitAny(
                    device,
                    UpdaterE2eFixture.UP_TO_DATE,
                    UpdaterE2eFixture.CHECK_FAILED,
                    UpdaterE2eFixture.UPDATE_AVAILABLE_PREFIX,
                )
            } else {
                after
            }
        assertTrue(
            "expected a terminal headline, got: $terminal",
            terminal == UpdaterE2eFixture.UP_TO_DATE ||
                terminal == UpdaterE2eFixture.CHECK_FAILED ||
                terminal == UpdaterE2eFixture.UPDATE_AVAILABLE_PREFIX,
        )
        assertNull(device.findObject(By.text(UpdaterE2eFixture.NOT_CHECKED)))
        assertEquals(UpdaterE2eFixture.packageName(), device.currentPackageName)
    }

    @Test
    fun checkNow_offlineFailure_showsHonestVerbatimReason_andDoesNotClaimUpToDate() {
        UpdaterE2eFixture.installOfflineOverride()
        val device = UpdaterE2eFixture.launchUpdater()

        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.NOT_CHECKED)
        UpdaterE2eFixture.clickText(device, UpdaterE2eFixture.CHECK_NOW)

        val result =
            UpdaterE2eFixture.waitAny(
                device,
                UpdaterE2eFixture.CHECK_FAILED,
                UpdaterE2eFixture.CHECKING,
            )
        if (result == UpdaterE2eFixture.CHECKING) {
            UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_FAILED)
        }

        // Assert the actual verbatim failure reason line (not the headline itself).
        val expectedReason =
            if (UpdaterE2eFixture.canReachNetworkCheck()) {
                UpdaterE2eFixture.REASON_COULD_NOT_REACH_PREFIX
            } else {
                UpdaterE2eFixture.REASON_CANNOT_READ_BUILD
            }
        UpdaterE2eFixture.waitTextContains(device, expectedReason)
        UpdaterE2eFixture.waitText(device, UpdaterE2eFixture.CHECK_NOW)

        // Failed check must not stamp LAST_CHECKED; relaunching returns to Not checked yet.
        UpdaterE2eFixture.awaitDataStoreLong(UpdaterPreferences.LAST_CHECKED, { it == 0L }, "== 0")
        val relaunched = UpdaterE2eFixture.launchUpdater()
        UpdaterE2eFixture.waitText(relaunched, UpdaterE2eFixture.NOT_CHECKED)
        assertNull(relaunched.findObject(By.text(UpdaterE2eFixture.UP_TO_DATE)))
        assertEquals(UpdaterE2eFixture.packageName(), relaunched.currentPackageName)
    }
}
