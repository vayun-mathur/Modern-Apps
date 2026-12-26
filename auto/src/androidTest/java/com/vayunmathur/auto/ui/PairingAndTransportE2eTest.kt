package com.vayunmathur.auto.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.auto.BuildConfig
import com.vayunmathur.auto.platform.TransportState
import com.vayunmathur.auto.protocol.UsbSession
import com.vayunmathur.auto.protocol.WirelessLinkParams
import com.vayunmathur.auto.protocol.WirelessSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for `PairingScreen`: entry/back navigation, every USB cable
 * lifecycle state, every wireless bring-up state (including Stop/Cancel),
 * active-transport priority (USB > Wireless > Developer loopback/None), and
 * system projection role status.
 */
@RunWith(AndroidJUnit4::class)
class PairingAndTransportE2eTest {
    @Before
    fun setUp() {
        AutoE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        AutoE2eHarness.resetAppState()
    }

    @Test
    fun pairing_entryViaButtonAndCardBody_andTopBarAndSystemBack() {
        val device = AutoE2eHarness.launchHome()

        // Entry via Pairing button, exit via top-bar Back arrow.
        AutoE2eHarness.openPairing(device)
        AutoE2eHarness.navigateUp(device)
        AutoE2eHarness.waitText(device, "Connection")

        // Entry via Connection card body, exit via system Back.
        AutoE2eHarness.clickText(device, "Not connected to a car")
        AutoE2eHarness.waitText(device, "Connect a car")
        device.pressBack()
        AutoE2eHarness.waitText(device, "Connection")
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun pairing_usbLifecycle_detachedAwaitingDeniedRetryConnectedLost() {
        val device = AutoE2eHarness.launchHome()
        AutoE2eHarness.openPairing(device)

        // Detached baseline.
        AutoE2eHarness.assertRowContains(device, "USB cable", "No cable connected", maxSwipes = 3)
        assertNull("Ask again should be hidden while detached", device.findObject(By.text("Ask again")))

        // Attached -> awaiting permission.
        val usb = UsbSession()
        usb.onAttached(manufacturer = "Pioneer", model = "DMH-W4660NEX")
        TransportState.publishUsb(usb)
        AutoE2eHarness.assertRowContains(
            device,
            "USB cable",
            "Waiting for permission Pioneer DMH-W4660NEX",
            maxSwipes = 3,
        )

        // Permission denied -> shows Ask again button.
        usb.onPermissionDenied()
        TransportState.publishUsb(usb)
        AutoE2eHarness.assertRowContains(device, "USB cable", "USB permission denied", maxSwipes = 3)
        AutoE2eHarness.clickText(device, "Ask again")
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)

        // Retry -> granted -> Connected <label>, winning Active transport = USB.
        usb.retryPermission()
        usb.onPermissionGranted()
        TransportState.publishUsb(usb)
        AutoE2eHarness.assertRowContains(device, "USB cable", "Connected Pioneer DMH-W4660NEX", maxSwipes = 3)
        assertNull("Ask again must disappear once connected", device.findObject(By.text("Ask again")))
        AutoE2eHarness.assertRowContains(device, "Active transport", "USB", maxSwipes = 6)

        // Open failed / disconnected -> Cable disconnected.
        usb.onOpenFailed("cable unplugged")
        TransportState.publishUsb(usb)
        AutoE2eHarness.scrollToTop(device, swipes = 3)
        AutoE2eHarness.assertRowContains(device, "USB cable", "Cable disconnected", maxSwipes = 3)
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun pairing_wirelessLifecycle_idleSearchingStopReadyConnectedLost() {
        val device = AutoE2eHarness.launchHome()
        AutoE2eHarness.openPairing(device)

        // Idle baseline shows Look for cars.
        AutoE2eHarness.assertRowContains(device, "Wireless", "Not looking for cars", maxSwipes = 3)
        AutoE2eHarness.waitText(device, "Look for cars")

        // Negotiating WiFi shows Looking for cars… + Stop button; tapping Stop cancels back to Idle.
        val wireless = WirelessSession()
        wireless.onBluetoothAssociated()
        TransportState.publishWireless(wireless)
        AutoE2eHarness.assertRowContains(device, "Wireless", "Looking for cars…", maxSwipes = 3)
        AutoE2eHarness.clickText(device, "Stop")
        AutoE2eHarness.assertRowContains(device, "Wireless", "Not looking for cars", maxSwipes = 3)
        AutoE2eHarness.waitText(device, "Look for cars")

        // WiFi ready shows Car found — connecting… + Stop button; tapping Stop cancels back to Idle.
        val readySession =
            WirelessSession().apply {
                onBluetoothAssociated()
                onWifiNegotiated(WirelessLinkParams(host = "192.168.49.1", port = 5277))
            }
        TransportState.publishWireless(readySession)
        AutoE2eHarness.assertRowContains(device, "Wireless", "Car found — connecting…", maxSwipes = 3)
        AutoE2eHarness.clickText(device, "Stop")
        AutoE2eHarness.assertRowContains(device, "Wireless", "Not looking for cars", maxSwipes = 3)

        // Connected wirelessly hides both action buttons and selects Wireless transport.
        val connectedSession =
            WirelessSession().apply {
                onBluetoothAssociated()
                onWifiNegotiated(WirelessLinkParams(host = "192.168.49.1", port = 5277))
                onSocketConnected()
            }
        TransportState.publishWireless(connectedSession)
        AutoE2eHarness.assertRowContains(device, "Wireless", "Connected wirelessly", maxSwipes = 3)
        assertNull("Look for cars should be hidden when connected", device.findObject(By.text("Look for cars")))
        assertNull("Stop should be hidden when connected", device.findObject(By.text("Stop")))
        AutoE2eHarness.assertRowContains(device, "Active transport", "Wireless", maxSwipes = 6)

        // Lost wireless shows Wireless connection lost and restores Look for cars.
        connectedSession.onDisconnected("link dropped")
        TransportState.publishWireless(connectedSession)
        AutoE2eHarness.scrollToTop(device, swipes = 3)
        AutoE2eHarness.assertRowContains(device, "Wireless", "Wireless connection lost", maxSwipes = 3)
        AutoE2eHarness.waitText(device, "Look for cars")
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun pairing_transportPriorityAndSystemRole_reflectLiveState() {
        val device = AutoE2eHarness.launchHome()
        AutoE2eHarness.openPairing(device)

        // Neither USB nor wireless connected: dev build falls back to Developer loopback; release shows None.
        val expectedIdleTransport = if (BuildConfig.DEV_BUILD) "Developer loopback" else "None"
        AutoE2eHarness.assertRowContains(device, "Active transport", expectedIdleTransport, maxSwipes = 6)

        // Wireless connected alone -> Wireless wins.
        val wireless =
            WirelessSession().apply {
                onBluetoothAssociated()
                onWifiNegotiated(WirelessLinkParams(host = "192.168.49.1", port = 5277))
                onSocketConnected()
            }
        TransportState.publishWireless(wireless)
        AutoE2eHarness.assertRowContains(device, "Active transport", "Wireless", maxSwipes = 6)

        // USB connected simultaneously -> physical USB wins over wireless.
        val usb =
            UsbSession().apply {
                onAttachedWithPermission("Alpine", "iLX-507", hasPermission = true)
            }
        TransportState.publishUsb(usb)
        AutoE2eHarness.assertRowContains(device, "Active transport", "USB", maxSwipes = 6)

        // Detach USB -> falls back cleanly to still-connected Wireless.
        usb.onDetached()
        TransportState.publishUsb(usb)
        AutoE2eHarness.assertRowContains(device, "Active transport", "Wireless", maxSwipes = 6)

        // System projection role toggles live between granted and missing.
        TransportState.publishRole(true)
        AutoE2eHarness.assertRowContains(device, "System role", "Projection role granted", maxSwipes = 6)
        TransportState.publishRole(false)
        AutoE2eHarness.assertRowContains(
            device,
            "System role",
            "No projection role (mirroring only)",
            maxSwipes = 6,
        )
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }
}
