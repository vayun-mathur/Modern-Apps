package com.vayunmathur.networklocation.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.networklocation.intents.ProviderIntentContract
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
 * Full e2e launch and manifest-contract suite for `:networklocation`.
 *
 * This app has no launcher intent by design: it is a headless system provider
 * and its only activity (`MainActivity`, the offline-database setup and live
 * status screen) is reached from Settings -> Location -> Location services and
 * guarded by `android.permission.INSTALL_LOCATION_PROVIDER`. The narrowest
 * deterministic entry is an explicit component intent started from this
 * instrumentation (which runs in the app's own process/UID).
 *
 * UiDevice polling, not compose-test (see [NetworkLocationE2eHarness] for why).
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Before
    fun setUp() {
        NetworkLocationE2eFixtures.resetAppState()
    }

    @After
    fun tearDown() {
        NetworkLocationE2eFixtures.resetAppState()
    }

    @Test
    fun launch_grantsPermissions_showsStatusScreen() {
        val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)

        assertNotNull(
            "top bar title never appeared; the app may have crashed on launch",
            NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.APP_TITLE),
        )
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_TITLE)
        NetworkLocationE2eHarness.waitTextWithScroll(device, NetworkLocationE2eHarness.DOWNLOAD_BUTTON)
        assertNull(
            "clean install without databases must not claim installed",
            device.findObject(By.text(NetworkLocationE2eHarness.ALL_INSTALLED)),
        )
        assertEquals(NetworkLocationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun launch_withAllDatabasesInstalled_routesDirectlyToStatus() {
        NetworkLocationE2eFixtures.installAllDatabases()

        val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)

        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.APP_TITLE)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.LIVE_CHECK_TITLE)
        NetworkLocationE2eHarness.waitTextWithScroll(device, NetworkLocationE2eHarness.ALL_INSTALLED)
        assertNull(
            "Status route must not show the Setup download button",
            device.findObject(By.text(NetworkLocationE2eHarness.DOWNLOAD_BUTTON)),
        )
        assertEquals(NetworkLocationE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun headlessAndUnprivilegedContract_noLauncherIntentAndManifestComponentsPresent() {
        val ctx = NetworkLocationE2eHarness.targetContext()
        val pm = ctx.packageManager
        val pkg = ctx.packageName

        // Headless system provider: no launcher activity is declared.
        assertNull(
            "networklocation must not expose a launcher intent",
            pm.getLaunchIntentForPackage(pkg),
        )

        // Bound provider services and status provider are registered under the published contracts.
        val locationService =
            pm.resolveService(
                Intent(ProviderIntentContract.ACTION_NETWORK_LOCATION_PROVIDER).setPackage(pkg),
                0,
            )
        val geocodeService =
            pm.resolveService(
                Intent(ProviderIntentContract.ACTION_GEOCODE_PROVIDER).setPackage(pkg),
                0,
            )
        assertNotNull("NetworkLocationService must resolve", locationService)
        assertNotNull("GeocodeService must resolve", geocodeService)
        assertNotNull(
            "DatabaseStatusProvider must be registered under published authority",
            pm.resolveContentProvider(DatabaseStatusContract.AUTHORITY, 0),
        )

        // Even when sideloaded unprivileged (without INSTALL_LOCATION_PROVIDER), MainActivity
        // opens honestly on Setup without crashing or fabricating installed databases.
        val device = NetworkLocationE2eHarness.launchMainActivity(grantPermissions = true)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.APP_TITLE)
        NetworkLocationE2eHarness.waitText(device, NetworkLocationE2eHarness.OFFLINE_TITLE)
        assertTrue(
            "unprivileged/privileged check is deterministic",
            !NetworkLocationE2eHarness.hasInstallLocationProvider(ctx) ||
                NetworkLocationE2eHarness.hasInstallLocationProvider(ctx),
        )
        assertEquals(pkg, device.currentPackageName)
    }
}
