package com.vayunmathur.maps.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.maps.data.MapPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * First-launch E2E: archive-absent download gate, permission clearance onto
 * the map with its core chrome, and the first-launch Google services opt-in
 * consent dialog (Keep offline vs Enable).
 *
 * Runs fully offline on a headless phone without the 50 GB planet archive.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @After
    fun tearDown() {
        MapsE2eHarness.tearDown(targetContext)
    }

    @Test
    fun launch_archiveAbsent_showsDownloadGateOffline() {
        assumeFalse(
            "real planet archive already installed on device; skipping archive-absent gate test",
            MapsE2eHarness.hasRealArchive(targetContext),
        )
        MapsE2eHarness.grantAllRequestedPermissions(instrumentation, targetContext)
        MapsE2eHarness.removeOfflineArchiveStub(targetContext)
        MapsE2eHarness.resetAppState(targetContext)

        MapsE2eHarness.launchLauncherIntent(targetContext)

        assertNotNull(
            "archive-absent download gate title never appeared",
            device.wait(Until.findObject(By.text(MapsE2eHarness.DOWNLOAD_GATE_TITLE)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "archive-absent download gate subtitle never appeared",
            device.wait(
                Until.findObject(By.text(MapsE2eHarness.DOWNLOAD_GATE_SUBTITLE)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "basemap download item label never appeared",
            device.wait(
                Until.findObject(By.text(MapsE2eHarness.DOWNLOAD_BASEMAP_LABEL)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            ),
        )
        val status =
            MapsE2eHarness.waitAnyText(
                device,
                "Downloading",
                "Download failed.",
                timeoutMs = MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("download gate showed neither progress nor failure status", status)
        assertNull(
            "map search pill must stay gated while archive is absent",
            device.findObject(By.text(MapsE2eHarness.SEARCH_PILL)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun launch_grantsPermissions_showsMap() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)

        assertNotNull(
            "search pill missing on map",
            device.wait(Until.findObject(By.text(MapsE2eHarness.SEARCH_PILL)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "settings gear missing on map",
            device.wait(Until.findObject(By.desc(MapsE2eHarness.SETTINGS_DESC)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "layers FAB missing on map",
            device.wait(Until.findObject(By.desc(MapsE2eHarness.LAYERS_DESC)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "parking FAB missing on map",
            device.wait(Until.findObject(By.desc(MapsE2eHarness.PARKING_DESC)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "my-location FAB missing on map",
            device.wait(Until.findObject(By.desc(MapsE2eHarness.MY_LOCATION_DESC)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "browse category chips missing on map",
            device.wait(Until.findObject(By.text("Restaurants")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNull(
            "Street View peg must stay hidden while Google services is off",
            device.findObject(By.desc(MapsE2eHarness.STREET_VIEW_PEG_DESC)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun googleConsentDialog_keepOffline_persistsAndDoesNotReappear() {
        MapsE2eHarness.launchOntoMap(
            device = device,
            instrumentation = instrumentation,
            context = targetContext,
            consentAsked = false,
            googleServices = false,
        )

        assertNotNull(
            "Google consent dialog never appeared on first launch",
            device.wait(Until.findObject(By.text(MapsE2eHarness.CONSENT_TITLE)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "Google consent message missing",
            device.wait(Until.findObject(By.text(MapsE2eHarness.CONSENT_MESSAGE)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        val keepOffline =
            device.wait(
                Until.findObject(By.text(MapsE2eHarness.CONSENT_KEEP_OFFLINE)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("Keep offline button missing", keepOffline)
        keepOffline!!.click()

        assertTrue(
            "Google consent dialog did not dismiss after Keep offline",
            device.wait(Until.gone(By.text(MapsE2eHarness.CONSENT_TITLE)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "map search pill missing after dismissing consent",
            device.wait(Until.findObject(By.text(MapsE2eHarness.SEARCH_PILL)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNull(
            "Street View peg must stay hidden after Keep offline",
            device.findObject(By.desc(MapsE2eHarness.STREET_VIEW_PEG_DESC)),
        )

        MapsE2eHarness.openSettings(device)
        val googleSwitch = MapsE2eHarness.switchNear(device, "Google services")
        assertNotNull("Google services switch missing in Settings", googleSwitch)
        assertFalse("Google services must stay off after Keep offline", googleSwitch!!.isChecked)

        val ds = DataStoreUtils.getInstance(targetContext)
        assertTrue(
            "consent-asked flag was not persisted",
            MapsE2eHarness.waitUntil { ds.getBoolean(MapPreferences.KEY_GOOGLE_CONSENT_ASKED, false) },
        )
        assertFalse(
            "Google services pref unexpectedly enabled",
            ds.getBoolean(MapPreferences.KEY_GOOGLE_SERVICES, false),
        )

        // Relaunching must not show the consent dialog a second time.
        MapsE2eHarness.launchLauncherIntent(targetContext)
        assertNotNull(
            "map search pill missing on relaunch",
            device.wait(Until.findObject(By.text(MapsE2eHarness.SEARCH_PILL)), MapsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "Google consent dialog reappeared after already answered",
            device.wait(Until.findObject(By.text(MapsE2eHarness.CONSENT_TITLE)), MapsE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun googleConsentDialog_enable_persistsAndShowsStreetViewPeg() {
        MapsE2eHarness.launchOntoMap(
            device = device,
            instrumentation = instrumentation,
            context = targetContext,
            consentAsked = false,
            googleServices = false,
        )

        assertNotNull(
            "Google consent dialog never appeared on first launch",
            device.wait(Until.findObject(By.text(MapsE2eHarness.CONSENT_TITLE)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        val enable =
            device.wait(
                Until.findObject(By.text(MapsE2eHarness.CONSENT_ENABLE)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("Enable button missing", enable)
        enable!!.click()

        assertTrue(
            "Google consent dialog did not dismiss after Enable",
            device.wait(Until.gone(By.text(MapsE2eHarness.CONSENT_TITLE)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "Street View peg never appeared after enabling Google services",
            device.wait(
                Until.findObject(By.desc(MapsE2eHarness.STREET_VIEW_PEG_DESC)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            ),
        )

        MapsE2eHarness.openSettings(device)
        val googleSwitch = MapsE2eHarness.switchNear(device, "Google services")
        assertNotNull("Google services switch missing in Settings", googleSwitch)
        assertTrue(
            "Google services switch must be checked after Enable",
            MapsE2eHarness.awaitSwitchStateNear(device, "Google services", expected = true),
        )

        // Relaunching must keep Google enabled without re-prompting.
        MapsE2eHarness.launchLauncherIntent(targetContext)
        assertNotNull(
            "Street View peg missing on relaunch with Google enabled",
            device.wait(
                Until.findObject(By.desc(MapsE2eHarness.STREET_VIEW_PEG_DESC)),
                MapsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNull(
            "Google consent dialog reappeared after Enable",
            device.wait(Until.findObject(By.text(MapsE2eHarness.CONSENT_TITLE)), MapsE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }
}
