package com.vayunmathur.auto.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.auto.network.WifiDirectConnector
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Auto: PinnedApps add/remove, honest phone-side car
 * display boundaries, Car dock picker, and Pairing USB/wireless/transport/role
 * cards.
 *
 * Honest limits: `Route.LauncherHome` and the hosted-app drawer (`Route.App`)
 * live on the car display via `LauncherRoot` (`CarPresentation`), not on the
 * phone — `Navigation` only hosts `Loading`/`Home`/`Pairing`/`PinnedApps`.
 * Reaching a real car launcher requires a head unit or `./dhu`; from the phone
 * the honest assertions are the disconnected `Connection` state, absence of
 * car-display navigation rail controls, and the `Car dock` pin picker.
 *
 * UiDevice polling, not compose-test (see [FullE2eTest] for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Before
    fun setUp() {
        AutoE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        AutoE2eHarness.resetAppState()
    }

    @Test
    fun pinnedApps_addRemove_togglesPinnedLabelDeterministically() {
        val device = AutoE2eHarness.launchHome()
        AutoE2eHarness.openCarDock(device)
        assertNull(
            "fresh dock should have no Pinned label",
            device.findObject(By.textContains("Pinned")),
        )
        AutoE2eHarness.clickTextContains(device, "Phone")
        AutoE2eHarness.waitTextContains(device, "Pinned 1")
        AutoE2eHarness.clickTextContains(device, "Phone")
        AutoE2eHarness.waitGoneTextContains(device, "Pinned 1")
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun launcherHome_carDisplayRequired_phoneShowsHonestDisconnectedState() {
        val device = AutoE2eHarness.launchHome()
        AutoE2eHarness.waitAnyText(
            device,
            "Not connected to a car",
            "Connecting…",
            "Projecting to",
            "Car rejected this phone",
        )
        assertNull(
            "car launcher home appeared on the phone without a head unit (DHU_REQUIRED)",
            device.findObject(By.desc("Car launcher home")),
        )
        assertNull(
            "car app launcher appeared on the phone without a head unit (DHU_REQUIRED)",
            device.findObject(By.desc("App launcher")),
        )
        assertNull(
            "empty car-apps grid claimed on phone home without a head unit (CAR_REQUIRED)",
            device.findObject(By.text("No car apps installed")),
        )
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun appDrawer_carDisplayRequired_phoneProxyIsCarDockPicker() {
        val device = AutoE2eHarness.launchHome()
        AutoE2eHarness.openCarDock(device)
        // Phone-side drawer proxy loads discovered car apps (always at least built-in Phone).
        AutoE2eHarness.waitText(device, "Pin up to 5 apps to the car dock")
        AutoE2eHarness.waitTextContains(device, "Phone")
        device.pressBack()
        AutoE2eHarness.waitText(device, "Connection")
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun pairing_wirelessUsbCards_showHonestNoCarStates() {
        val device = AutoE2eHarness.launchHome()
        AutoE2eHarness.openPairing(device)
        AutoE2eHarness.assertRowContains(device, "USB cable", "No cable connected", maxSwipes = 4)
        AutoE2eHarness.assertRowContains(device, "Wireless", "Not looking for cars", maxSwipes = 4)
        AutoE2eHarness.clickText(device, "Look for cars")
        val afterSearch =
            AutoE2eHarness.waitAnyText(
                device,
                "Looking for cars…",
                "Stop",
                "Wireless connection lost",
                "Nearby devices permission required",
                "Car found — connecting…",
                "Connected wirelessly",
            )
        assertTrue(afterSearch.isNotEmpty())
        if (device.findObject(By.text("Stop")) != null) {
            AutoE2eHarness.clickText(device, "Stop")
            AutoE2eHarness.waitText(device, "Not looking for cars")
        } else {
            WifiDirectConnector.cancel()
        }
        AutoE2eHarness.scrollToTextContains(device, "Active transport", maxSwipes = 6)
        AutoE2eHarness.scrollToTextContains(device, "System role", maxSwipes = 6)
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }
}
