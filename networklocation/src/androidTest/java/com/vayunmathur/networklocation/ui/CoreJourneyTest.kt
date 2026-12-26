package com.vayunmathur.networklocation.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey e2e for `:networklocation`: drives the app's primary Setup,
 * Setup -> Status transition (including back-stack reset), and adaptive
 * portrait/landscape Status flows with merged-semantics-safe UiDevice selectors.
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    @Before
    fun setUp() {
        NetworkLocationE2eFixtures.resetAppState()
    }

    @After
    fun tearDown() {
        NetworkLocationE2eHarness.restoreNaturalOrientationBestEffort()
        NetworkLocationE2eFixtures.resetAppState()
    }

    @Test
    fun setupExplainsOfflineDatabases_coreJourney() {
        val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)

        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.APP_TITLE)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_TITLE)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_SUMMARY)

        // Each FileProgressItem is wrapped in semantics(mergeDescendants = true),
        // so assert on the merged row text rather than brittle exact-label lookups.
        NetworkLocationE2eHarness.assertMergedGroupContains(
            device,
            NetworkLocationE2eHarness.DB_GEOCODER,
            NetworkLocationE2eHarness.ROW_STATUS_DOWNLOADING,
            NetworkLocationE2eHarness.PERCENT_ZERO,
        )
        NetworkLocationE2eHarness.assertMergedGroupContains(
            device,
            NetworkLocationE2eHarness.DB_WIFI,
            NetworkLocationE2eHarness.ROW_STATUS_DOWNLOADING,
            NetworkLocationE2eHarness.PERCENT_ZERO,
        )
        NetworkLocationE2eHarness.assertMergedGroupContains(
            device,
            NetworkLocationE2eHarness.DB_CELL,
            NetworkLocationE2eHarness.ROW_STATUS_DOWNLOADING,
            NetworkLocationE2eHarness.PERCENT_ZERO,
        )

        val downloadBtn =
            NetworkLocationE2eHarness.waitTextWithScroll(
                device,
                NetworkLocationE2eHarness.DOWNLOAD_BUTTON,
            )
        assertTrue(
            "Download button should be enabled on clean Setup",
            NetworkLocationE2eHarness.isNodeOrClickableParentEnabled(downloadBtn),
        )
        // Honest first-run state: databases are not installed, so neither installed nor Live check appears.
        assertNull(device.findObject(By.text(NetworkLocationE2eHarness.ALL_INSTALLED)))
        assertNull(device.findObject(By.text(NetworkLocationE2eHarness.LIVE_CHECK_TITLE)))
        assertEquals(NetworkLocationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun setupTransitionsToStatusOnResume_andBackDoesNotReturnToSetup() {
        val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)
        val pkg = NetworkLocationE2eHarness.packageName()

        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_TITLE)
        NetworkLocationE2eHarness.waitTextWithScroll(device, NetworkLocationE2eHarness.DOWNLOAD_BUTTON)
        assertNull(device.findObject(By.text(NetworkLocationE2eHarness.LIVE_CHECK_TITLE)))

        // Databases arrive on disk while the user is away; ON_RESUME triggers OfflineDatabaseSection
        // to re-check presence off-main and fire Navigation's onReady -> backStack.reset(Route.Status).
        NetworkLocationE2eFixtures.installAllDatabases()
        device.pressHome()
        val leaveDeadline = SystemClock.uptimeMillis() + HOME_LEAVE_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < leaveDeadline && device.currentPackageName == pkg) {
            SystemClock.sleep(NetworkLocationE2eHarness.POLL_INTERVAL_MS)
        }

        NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true, clearTask = false)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.LIVE_CHECK_TITLE)
        NetworkLocationE2eHarness.waitTextWithScroll(device, NetworkLocationE2eHarness.ALL_INSTALLED)
        assertNull(
            "Download button must be gone once navigated to Status",
            device.findObject(By.text(NetworkLocationE2eHarness.DOWNLOAD_BUTTON)),
        )

        // Navigation uses backStack.reset(Route.Status) so Back never returns to finished Setup.
        device.pressBack()
        SystemClock.sleep(NetworkLocationE2eHarness.SETTLE_MS)
        assertNull(
            "Back from Status must not return to Setup",
            device.findObject(By.text(NetworkLocationE2eHarness.DOWNLOAD_BUTTON)),
        )
    }

    @Test
    fun statusScreen_showsLiveCheckCardsAndSurvivesLandscapeTwoPaneRotation() {
        NetworkLocationE2eFixtures.installAllDatabases()
        val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)
        val pkg = NetworkLocationE2eHarness.packageName()

        try {
            NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.APP_TITLE)
            NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.LIVE_CHECK_TITLE)

            // FixCard and GeocodeCard merge descendants: verify each card shows either an honest
            // waiting state or a real coordinate/lookup result (never blank or fabricated).
            NetworkLocationE2eHarness.assertMergedCardMatches(
                device,
                NetworkLocationE2eHarness.PROVIDER_GPS,
                "waiting for GPS or formatted coordinates",
            ) { text ->
                text.contains(NetworkLocationE2eHarness.WAITING_FOR_GPS) || COORDS_REGEX.containsMatchIn(text)
            }
            NetworkLocationE2eHarness.assertMergedCardMatches(
                device,
                NetworkLocationE2eHarness.PROVIDER_NETWORK,
                "waiting for network fix or formatted coordinates",
            ) { text ->
                text.contains(NetworkLocationE2eHarness.WAITING_FOR_NETWORK) || COORDS_REGEX.containsMatchIn(text)
            }
            NetworkLocationE2eHarness.assertMergedCardMatches(
                device,
                NetworkLocationE2eHarness.PROVIDER_GEOCODER,
                "honest geocoder state",
            ) { text ->
                text.contains(NetworkLocationE2eHarness.GEOCODER_WAITING) ||
                    text.contains(NetworkLocationE2eHarness.GEOCODER_LOOKING) ||
                    text.contains(NetworkLocationE2eHarness.GEOCODER_NO_MATCH) ||
                    text.contains(NetworkLocationE2eHarness.GEOCODER_FAILED_PREFIX) ||
                    text.contains("m from GPS")
            }

            NetworkLocationE2eHarness.waitTextWithScroll(device, NetworkLocationE2eHarness.ALL_INSTALLED)

            // Rotate to landscape: triggers StatusScreen's two-pane layout on Medium_Phone
            // (isMediumWidth() && isCompactHeight()) and verifies config-change survival.
            device.setOrientationLeft()
            SystemClock.sleep(NetworkLocationE2eHarness.SETTLE_MS)
            NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.LIVE_CHECK_TITLE)
            NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_TITLE)
            NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.ALL_INSTALLED)
            assertEquals(pkg, device.currentPackageName)
        } finally {
            NetworkLocationE2eHarness.restoreNaturalOrientationBestEffort(device)
        }
    }

    private companion object {
        const val HOME_LEAVE_TIMEOUT_MS = 5_000L
        val COORDS_REGEX = Regex("""-?\d+\.\d{6}, -?\d+\.\d{6}""")
    }
}
