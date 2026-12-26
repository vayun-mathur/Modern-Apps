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
 * Comprehensive effect e2e for Auto (phone-side only; car display needs DHU).
 *
 * `PairingScreen` has no pairing-code field in `src/main` (it renders USB,
 * wireless, active-transport, and system-role cards only), so the pairing
 * journey verifies no code `EditText` exists and that tapping "Look for cars"
 * drives an honest wireless state transition (searching, lost/disconnected on
 * headless WiFi P2P hardware, permission-required, ready, or connected).
 *
 * `PinnedAppsScreen` always discovers at least the built-in Phone app
 * (`builtin:phone`) via `CarAppDiscovery.queryAll`, so toggling it from a
 * reset dock deterministically surfaces and clears "Pinned 1".
 *
 * UiDevice polling, not compose-test (see [FullE2eTest] for why).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Before
    fun setUp() {
        AutoE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        AutoE2eHarness.resetAppState()
    }

    @Test
    fun pairing_noCodeField_searchChangesWirelessState() {
        val device = AutoE2eHarness.launchHome()
        AutoE2eHarness.openPairing(device)
        AutoE2eHarness.waitText(device, "USB cable")
        // There is no pairing-code text field on PairingScreen.
        val fields = device.findObjects(By.clazz("android.widget.EditText"))
        assertTrue(
            "pairing screen unexpectedly exposes a code/text field: ${fields.size}",
            fields.isEmpty(),
        )
        // Tapping Look for cars must leave IDLE ("Not looking for cars") into a real
        // wireless state (searching/Stop, immediate WiFi P2P failure -> lost on headless
        // emulators, permission denied, ready, or connected).
        AutoE2eHarness.clickText(device, "Look for cars")
        val changed =
            AutoE2eHarness.waitAnyText(
                device,
                "Looking for cars…",
                "Stop",
                "Wireless connection lost",
                "Nearby devices permission required",
                "Car found — connecting…",
                "Connected wirelessly",
            )
        assertTrue(changed.isNotEmpty())
        if (device.findObject(By.text("Stop")) != null) {
            AutoE2eHarness.clickText(device, "Stop")
            AutoE2eHarness.waitText(device, "Not looking for cars")
        } else {
            WifiDirectConnector.cancel()
        }
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun pinnedApps_pinToggleChangesPinnedLabelAndUnpinsCleanly() {
        val device = AutoE2eHarness.launchHome()
        AutoE2eHarness.openCarDock(device)
        assertNull(
            "reset dock must not start with a pinned app",
            device.findObject(By.textContains("Pinned 1")),
        )
        AutoE2eHarness.clickTextContains(device, "Phone")
        AutoE2eHarness.waitTextContains(device, "Pinned 1")
        // Toggle off again and confirm Pinned 1 disappears.
        AutoE2eHarness.clickTextContains(device, "Phone")
        AutoE2eHarness.waitGoneTextContains(device, "Pinned 1")
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }
}
