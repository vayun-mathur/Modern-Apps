package com.vayunmathur.networklocation.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.networklocation.platform.OfflineDatabases
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for `:networklocation`: deterministic offline download states,
 * stale-file pruning, WorkManager persistence across relaunch, deterministic
 * failure + Retry flow, partial database progress/speed rendering, corrupt/legacy
 * geocoder header rejection, and out-of-range DataStore metric sanitization.
 *
 * Every test is 100% offline-reliable: no test ever attempts to download the
 * multi-GB production databases from the internet, and every test resets
 * WorkManager, device-protected files, DataStore metrics, and airplane mode.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Before
    fun setUp() {
        NetworkLocationE2eHarness.restoreAirplaneModeOffBestEffort()
        NetworkLocationE2eFixtures.resetAppState()
    }

    @After
    fun tearDown() {
        NetworkLocationE2eFixtures.resetAppState()
        NetworkLocationE2eHarness.restoreAirplaneModeOffBestEffort()
    }

    @Test
    fun offlineDownloadAttempt_enqueuesUnmeteredWork_prunesStaleFiles_neverClaimsInstalled() {
        val staleFiles = NetworkLocationE2eFixtures.installSupersededStaleFiles()
        assertTrue("stale fixture files must exist before download tap", staleFiles.all { it.isFile })

        try {
            NetworkLocationE2eHarness.setAirplaneMode(on = true)
            assertTrue(
                "airplane mode did not engage",
                NetworkLocationE2eHarness
                    .readShell(command = NetworkLocationE2eHarness.AIRPLANE_GET)
                    .contains("1"),
            )

            val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)
            NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_TITLE)
            NetworkLocationE2eHarness.clickButton(device, NetworkLocationE2eHarness.DOWNLOAD_BUTTON)

            val outcome =
                NetworkLocationE2eHarness.waitAnyText(
                    device,
                    NetworkLocationE2eHarness.DOWNLOADING_BUTTON,
                    NetworkLocationE2eHarness.DOWNLOAD_FAILED,
                    NetworkLocationE2eHarness.START_FAILED,
                    NetworkLocationE2eHarness.RETRY_BUTTON,
                )
            if (outcome == NetworkLocationE2eHarness.DOWNLOADING_BUTTON) {
                val downloadingNode =
                    NetworkLocationE2eHarness.waitText(
                        device,
                        NetworkLocationE2eHarness.DOWNLOADING_BUTTON,
                    )
                assertFalse(
                    "Downloading button must be disabled while work is active",
                    NetworkLocationE2eHarness.isNodeOrClickableParentEnabled(downloadingNode),
                )
                assertTrue(
                    "WorkManager must hold an active ModelDownloadWorker job",
                    NetworkLocationE2eFixtures.hasActiveDownloadWork(),
                )
            }

            // OfflineDatabases.enqueueDownloads prunes superseded files on Dispatchers.IO before enqueueing.
            val pruneDeadline = SystemClock.uptimeMillis() + NetworkLocationE2eHarness.TIMEOUT_MS
            while (SystemClock.uptimeMillis() < pruneDeadline && staleFiles.any { it.exists() }) {
                SystemClock.sleep(NetworkLocationE2eHarness.POLL_INTERVAL_MS)
            }
            assertTrue(
                "superseded stale database files must be deleted when download is enqueued",
                staleFiles.none { it.exists() },
            )
            assertNull(
                "offline download must never claim databases are installed",
                device.findObject(By.text(NetworkLocationE2eHarness.ALL_INSTALLED)),
            )
            assertEquals(NetworkLocationE2eHarness.packageName(), device.currentPackageName)
        } finally {
            NetworkLocationE2eFixtures.cancelAndPruneDownloads()
            NetworkLocationE2eHarness.setAirplaneMode(on = false)
        }
        assertTrue(
            "airplane mode was not restored off",
            NetworkLocationE2eHarness
                .readShell(command = NetworkLocationE2eHarness.AIRPLANE_GET)
                .contains("0"),
        )
    }

    @Test
    fun downloadStatePersistsAcrossRelaunch_whileWorkEnqueuedOffline() {
        try {
            NetworkLocationE2eHarness.setAirplaneMode(on = true)
            val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)
            NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_TITLE)
            NetworkLocationE2eHarness.clickButton(device, NetworkLocationE2eHarness.DOWNLOAD_BUTTON)
            NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.DOWNLOADING_BUTTON)

            // Relaunch MainActivity with a fresh task: OfflineDatabaseSection observes WorkManager
            // across screen reopens and keeps showing the disabled "Downloading over Wi-Fi…" button.
            NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true, clearTask = true)
            val downloadingNode =
                NetworkLocationE2eHarness.waitTextWithScroll(
                    device,
                    NetworkLocationE2eHarness.DOWNLOADING_BUTTON,
                )
            assertFalse(
                "reopened Setup must keep the Download button disabled while WorkManager job is active",
                NetworkLocationE2eHarness.isNodeOrClickableParentEnabled(downloadingNode),
            )
            assertNull(device.findObject(By.text(NetworkLocationE2eHarness.DOWNLOAD_BUTTON)))
            assertNull(device.findObject(By.text(NetworkLocationE2eHarness.ALL_INSTALLED)))
            assertEquals(NetworkLocationE2eHarness.packageName(), device.currentPackageName)
        } finally {
            NetworkLocationE2eFixtures.cancelAndPruneDownloads()
            NetworkLocationE2eHarness.setAirplaneMode(on = false)
        }
    }

    @Test
    fun deterministicDownloadFailure_showsFailedMessage_andRetryReenqueuesOffline() {
        try {
            NetworkLocationE2eHarness.setAirplaneMode(on = true)
            NetworkLocationE2eFixtures.enqueueDeterministicFailedDownload()

            val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)
            NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_TITLE)
            NetworkLocationE2eHarness.waitTextWithScroll(device, NetworkLocationE2eHarness.DOWNLOAD_FAILED)
            val retryButton =
                NetworkLocationE2eHarness.waitTextWithScroll(
                    device,
                    NetworkLocationE2eHarness.RETRY_BUTTON,
                )
            assertTrue(
                "Retry download button must be enabled after failure",
                NetworkLocationE2eHarness.isNodeOrClickableParentEnabled(retryButton),
            )
            assertNull(device.findObject(By.text(NetworkLocationE2eHarness.ALL_INSTALLED)))

            // Tapping Retry download enqueues unmetered work with replaceExisting = true,
            // clearing the error text while the replacement job is active/pending Wi-Fi.
            NetworkLocationE2eHarness.clickButton(device, NetworkLocationE2eHarness.RETRY_BUTTON)
            val downloadingNode =
                NetworkLocationE2eHarness.waitTextWithScroll(
                    device,
                    NetworkLocationE2eHarness.DOWNLOADING_BUTTON,
                )
            assertFalse(
                "Retry tap must transition button into disabled Downloading over Wi-Fi… state",
                NetworkLocationE2eHarness.isNodeOrClickableParentEnabled(downloadingNode),
            )
            NetworkLocationE2eHarness.waitGone(device, NetworkLocationE2eHarness.DOWNLOAD_FAILED)
            assertNull(device.findObject(By.text(NetworkLocationE2eHarness.ALL_INSTALLED)))
            assertEquals(NetworkLocationE2eHarness.packageName(), device.currentPackageName)
        } finally {
            NetworkLocationE2eFixtures.cancelAndPruneDownloads()
            NetworkLocationE2eHarness.setAirplaneMode(on = false)
        }
    }

    @Test
    fun partialInstallAndPersistedMetrics_renderPerFileProgressAndSpeed() {
        NetworkLocationE2eFixtures.installValidGeocoderFixture()
        NetworkLocationE2eFixtures.seedDownloadMetrics(
            fileName = OfflineDatabases.WIFI,
            progress = WIFI_PARTIAL_PROGRESS,
            speedMbps = WIFI_PARTIAL_SPEED_MBPS,
        )

        val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_TITLE)

        NetworkLocationE2eHarness.assertMergedGroupContains(
            device,
            NetworkLocationE2eHarness.DB_GEOCODER,
            NetworkLocationE2eHarness.ROW_STATUS_COMPLETED,
            NetworkLocationE2eHarness.PERCENT_FULL,
        )
        NetworkLocationE2eHarness.assertMergedGroupContains(
            device,
            NetworkLocationE2eHarness.DB_WIFI,
            NetworkLocationE2eHarness.ROW_STATUS_DOWNLOADING,
            "42.0%",
            "18.4 Mbps",
        )
        NetworkLocationE2eHarness.assertMergedGroupContains(
            device,
            NetworkLocationE2eHarness.DB_CELL,
            NetworkLocationE2eHarness.ROW_STATUS_DOWNLOADING,
            NetworkLocationE2eHarness.PERCENT_ZERO,
        )
        assertNull(
            "partial install must stay on Setup and not claim all databases installed",
            device.findObject(By.text(NetworkLocationE2eHarness.ALL_INSTALLED)),
        )
        assertNull(device.findObject(By.text(NetworkLocationE2eHarness.LIVE_CHECK_TITLE)))
        assertEquals(NetworkLocationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun corruptAndLegacyGeocoderHeaders_areRejectedAndKeepSetupActive() {
        // Case 1: Wi-Fi + Cell valid, but geocoder.db has superseded v4 header.
        NetworkLocationE2eFixtures.installWifiFixture()
        NetworkLocationE2eFixtures.installCellFixture()
        NetworkLocationE2eFixtures.installLegacyGeocoderFixture()

        val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_TITLE)
        NetworkLocationE2eHarness.assertMergedGroupContains(
            device,
            NetworkLocationE2eHarness.DB_GEOCODER,
            NetworkLocationE2eHarness.ROW_STATUS_DOWNLOADING,
            NetworkLocationE2eHarness.PERCENT_ZERO,
        )
        NetworkLocationE2eHarness.assertMergedGroupContains(
            device,
            NetworkLocationE2eHarness.DB_WIFI,
            NetworkLocationE2eHarness.ROW_STATUS_COMPLETED,
            NetworkLocationE2eHarness.PERCENT_FULL,
        )
        NetworkLocationE2eHarness.assertMergedGroupContains(
            device,
            NetworkLocationE2eHarness.DB_CELL,
            NetworkLocationE2eHarness.ROW_STATUS_COMPLETED,
            NetworkLocationE2eHarness.PERCENT_FULL,
        )
        assertNull(device.findObject(By.text(NetworkLocationE2eHarness.ALL_INSTALLED)))
        assertNull(device.findObject(By.text(NetworkLocationE2eHarness.LIVE_CHECK_TITLE)))

        // Case 2: Non-MAGE corrupt bytes in geocoder.db are equally rejected.
        NetworkLocationE2eFixtures.installCorruptGeocoderFixture()
        NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true, clearTask = true)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_TITLE)
        NetworkLocationE2eHarness.assertMergedGroupContains(
            device,
            NetworkLocationE2eHarness.DB_GEOCODER,
            NetworkLocationE2eHarness.ROW_STATUS_DOWNLOADING,
            NetworkLocationE2eHarness.PERCENT_ZERO,
        )
        assertNull(device.findObject(By.text(NetworkLocationE2eHarness.ALL_INSTALLED)))
        assertEquals(NetworkLocationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun outOfRangeAndNonFiniteMetrics_areSanitizedWithoutCrashing() {
        NetworkLocationE2eFixtures.seedDownloadMetrics(
            fileName = OfflineDatabases.WIFI,
            progress = Double.NaN,
            speedMbps = NEGATIVE_SPEED_MBPS,
        )
        NetworkLocationE2eFixtures.seedDownloadMetrics(
            fileName = OfflineDatabases.CELL,
            progress = OVERFLOW_PROGRESS,
            speedMbps = Double.POSITIVE_INFINITY,
        )

        val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_TITLE)

        // NaN progress -> 0.0%, negative speed hidden; >1.0 progress clamped to 100.0% while disk
        // absence keeps status as "Downloading" and +Infinity speed sanitized to 0.0 Mbps.
        val wifiRow =
            NetworkLocationE2eHarness.assertMergedGroupContains(
                device,
                NetworkLocationE2eHarness.DB_WIFI,
                NetworkLocationE2eHarness.ROW_STATUS_DOWNLOADING,
                NetworkLocationE2eHarness.PERCENT_ZERO,
            )
        assertFalse("NaN must never appear in UI: $wifiRow", wifiRow.contains("NaN"))

        val cellRow =
            NetworkLocationE2eHarness.assertMergedGroupContains(
                device,
                NetworkLocationE2eHarness.DB_CELL,
                NetworkLocationE2eHarness.ROW_STATUS_DOWNLOADING,
                NetworkLocationE2eHarness.PERCENT_FULL,
            )
        assertFalse("Infinity must never appear in UI: $cellRow", cellRow.contains("Infinity"))
        assertFalse("unclamped percentage must never appear in UI: $cellRow", cellRow.contains("250"))
        assertNull(device.findObject(By.text(NetworkLocationE2eHarness.ALL_INSTALLED)))
        assertEquals(NetworkLocationE2eHarness.packageName(), device.currentPackageName)
    }

    private companion object {
        const val WIFI_PARTIAL_PROGRESS = 0.42
        const val WIFI_PARTIAL_SPEED_MBPS = 18.4
        const val NEGATIVE_SPEED_MBPS = -12.0
        const val OVERFLOW_PROGRESS = 2.5
    }
}
