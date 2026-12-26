package com.vayunmathur.networklocation.ui

import android.content.ContentResolver
import android.content.ContentValues
import android.os.SystemClock
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.networklocation.platform.hasFineLocation
import com.vayunmathur.networklocation.provider.DatabaseStatusContract
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect e2e for `:networklocation`: verifies real effects in the
 * accessibility tree, on disk, and over the `DatabaseStatusProvider` content
 * provider across offline/unprivileged, missing-database, and installed states.
 *
 * All WorkManager jobs, fixture files, DataStore metrics, and airplane mode are
 * cleanly reset around every test so runs are deterministic and offline-safe.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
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
    fun downloadWithAirplaneModeOn_neverClaimsInstalled_restoresAirplaneOff() {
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

            // Honest offline effect: failure/start-failure surfaces or the unmetered job
            // stays pending Wi-Fi. Installed success must never appear while offline.
            NetworkLocationE2eHarness.waitAnyText(
                device,
                NetworkLocationE2eHarness.DOWNLOAD_FAILED,
                NetworkLocationE2eHarness.START_FAILED,
                NetworkLocationE2eHarness.DOWNLOADING_BUTTON,
                NetworkLocationE2eHarness.RETRY_BUTTON,
            )
            assertNull(
                "offline download must not claim the databases are installed",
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
    fun statusPage_showsDatabaseStateAndProviderState() {
        // Phase 1: Clean disk -> Setup route lists all three databases and the Download action.
        val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.APP_TITLE)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_TITLE)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_SUMMARY)
        NetworkLocationE2eHarness.waitTextContains(device, NetworkLocationE2eHarness.DB_GEOCODER)
        NetworkLocationE2eHarness.waitTextContains(device, NetworkLocationE2eHarness.DB_WIFI)
        NetworkLocationE2eHarness.waitTextContains(device, NetworkLocationE2eHarness.DB_CELL)
        NetworkLocationE2eHarness.waitTextWithScroll(device, NetworkLocationE2eHarness.DOWNLOAD_BUTTON)
        assertNull(device.findObject(By.text(NetworkLocationE2eHarness.ALL_INSTALLED)))

        // Phase 2: All valid DBs installed -> Status route shows Live check cards + Installed text.
        NetworkLocationE2eFixtures.installAllDatabases()
        NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true, clearTask = true)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.APP_TITLE)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.LIVE_CHECK_TITLE)
        NetworkLocationE2eHarness.waitTextContains(device, NetworkLocationE2eHarness.PROVIDER_GPS)
        NetworkLocationE2eHarness.waitTextContains(device, NetworkLocationE2eHarness.PROVIDER_NETWORK)
        NetworkLocationE2eHarness.waitTextContains(device, NetworkLocationE2eHarness.PROVIDER_GEOCODER)
        NetworkLocationE2eHarness.waitTextWithScroll(device, NetworkLocationE2eHarness.OFFLINE_TITLE)
        NetworkLocationE2eHarness.waitTextWithScroll(device, NetworkLocationE2eHarness.ALL_INSTALLED)
        assertNull(device.findObject(By.text(NetworkLocationE2eHarness.DOWNLOAD_BUTTON)))
        assertEquals(NetworkLocationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun databaseStatusProvider_tracksDiskStateAndRejectsInvalidUriAndWrites() {
        val resolver = NetworkLocationE2eHarness.targetContext().contentResolver

        // Absent on disk -> all_present = 0.
        assertEquals(0, queryAllPresent(resolver))

        // Partial install (missing geocoder) -> all_present = 0.
        NetworkLocationE2eFixtures.installWifiFixture()
        NetworkLocationE2eFixtures.installCellFixture()
        assertEquals(0, queryAllPresent(resolver))

        // Legacy v4 geocoder header -> all_present = 0.
        NetworkLocationE2eFixtures.installLegacyGeocoderFixture()
        assertEquals(0, queryAllPresent(resolver))

        // Valid v5 geocoder + Wi-Fi + Cell -> all_present = 1.
        NetworkLocationE2eFixtures.installValidGeocoderFixture()
        assertEquals(1, queryAllPresent(resolver))

        // Unknown URI and read-only mutations return null / 0.
        val unknownUri = "content://${DatabaseStatusContract.AUTHORITY}/unknown".toUri()
        assertNull(resolver.query(unknownUri, null, null, null, null))
        assertNull(resolver.getType(DatabaseStatusContract.DATABASES))
        assertNull(resolver.insert(DatabaseStatusContract.DATABASES, ContentValues()))
        assertEquals(0, resolver.update(DatabaseStatusContract.DATABASES, ContentValues(), null, null))
        assertEquals(0, resolver.delete(DatabaseStatusContract.DATABASES, null, null))
    }

    @Test
    fun liveLocationSection_handlesUnprivilegedPermissionAndResumeGrant() {
        val ctx = NetworkLocationE2eHarness.targetContext()
        val pkg = ctx.packageName
        NetworkLocationE2eFixtures.installAllDatabases()

        if (!hasFineLocation(ctx)) {
            // Ungranted runtime permission: honest prompt shown without fabricating fix cards.
            val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = false)
            NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.LIVE_CHECK_TITLE)
            NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.LOCATION_PERMISSION_NEEDED)
            NetworkLocationE2eHarness.waitTextWithScroll(device, NetworkLocationE2eHarness.ALL_INSTALLED)
            assertNull(device.findObject(By.textContains(NetworkLocationE2eHarness.WAITING_FOR_GPS)))

            // Grant runtime permission (never pm revoke, which kills the instrumentation process)
            // and trigger ON_RESUME so LiveLocationSection switches live to the provider cards.
            NetworkLocationE2eHarness.grantAllRuntimePermissions()
            device.pressHome()
            val leaveDeadline = SystemClock.uptimeMillis() + HOME_LEAVE_TIMEOUT_MS
            while (SystemClock.uptimeMillis() < leaveDeadline && device.currentPackageName == pkg) {
                SystemClock.sleep(NetworkLocationE2eHarness.POLL_INTERVAL_MS)
            }
            NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true, clearTask = false)
            NetworkLocationE2eHarness.waitGone(device, NetworkLocationE2eHarness.LOCATION_PERMISSION_NEEDED)
            NetworkLocationE2eHarness.waitTextContains(device, NetworkLocationE2eHarness.PROVIDER_GPS)
            NetworkLocationE2eHarness.waitTextContains(device, NetworkLocationE2eHarness.PROVIDER_NETWORK)
            NetworkLocationE2eHarness.waitTextContains(device, NetworkLocationE2eHarness.PROVIDER_GEOCODER)
            assertEquals(pkg, device.currentPackageName)
        } else {
            // Permission already granted (e.g. runner installed with -g or earlier test granted):
            // verify the granted live-check cards render honestly without calling pm revoke.
            val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)
            NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.LIVE_CHECK_TITLE)
            assertNull(device.findObject(By.text(NetworkLocationE2eHarness.LOCATION_PERMISSION_NEEDED)))
            NetworkLocationE2eHarness.waitTextContains(device, NetworkLocationE2eHarness.PROVIDER_GPS)
            NetworkLocationE2eHarness.waitTextContains(device, NetworkLocationE2eHarness.PROVIDER_NETWORK)
            NetworkLocationE2eHarness.waitTextContains(device, NetworkLocationE2eHarness.PROVIDER_GEOCODER)
            NetworkLocationE2eHarness.waitTextWithScroll(device, NetworkLocationE2eHarness.ALL_INSTALLED)
            assertEquals(pkg, device.currentPackageName)
        }
    }

    private fun queryAllPresent(resolver: ContentResolver): Int {
        val cursor = resolver.query(DatabaseStatusContract.DATABASES, null, null, null, null)
        assertNotNull("DatabaseStatusProvider must return a cursor for DATABASES", cursor)
        return cursor!!.use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals(DatabaseStatusContract.COLUMN_ALL_PRESENT, c.getColumnName(0))
            c.getInt(0)
        }
    }

    private companion object {
        const val HOME_LEAVE_TIMEOUT_MS = 5_000L
    }
}
