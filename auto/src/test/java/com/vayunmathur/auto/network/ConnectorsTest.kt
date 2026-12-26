package com.vayunmathur.auto.network

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.net.wifi.p2p.WifiP2pDevice
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.auto.platform.TransportState
import com.vayunmathur.auto.protocol.UsbSessionState
import com.vayunmathur.auto.protocol.WirelessSessionState
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ConnectorsTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun `usb unrelated and missing-accessory intents are not consumed`() {
        assertFalse(UsbConnector.onAccessoryIntent(ctx, Intent("com.example.OTHER")))
        assertFalse(UsbConnector.onAccessoryIntent(ctx, Intent(UsbManager.ACTION_USB_ACCESSORY_ATTACHED)))
    }

    @Test fun `usb detach is consumed and publishes detached`() {
        assertTrue(UsbConnector.onAccessoryIntent(ctx, Intent(UsbManager.ACTION_USB_ACCESSORY_DETACHED)))
        assertEquals(UsbSessionState.DETACHED, TransportState.usbState.value)
    }

    @Test fun `usb force start with no accessory and permission edge cases`() {
        UsbConnector.forceStart(ctx) // no accessory seen: ignored, no crash
        assertFalse(UsbConnector.onPermissionResult(ctx, Intent("com.example.OTHER")))
        assertTrue(UsbConnector.onPermissionResult(ctx, Intent(UsbConnector.ACTION_USB_PERMISSION)))
        // denied / no accessory publishes denied-or-detached state without opening
        assertTrue(
            TransportState.usbState.value == UsbSessionState.DETACHED ||
                TransportState.usbState.value == UsbSessionState.PERMISSION_DENIED,
        )
        UsbConnector.retryPermission(ctx) // no accessory: no-op
    }

    @Test fun `wifi cancel when idle resets wireless state`() {
        WifiDirectConnector.cancel()
        assertEquals(WirelessSessionState.IDLE, TransportState.wirelessState.value)
        // connection-changed with no network info is ignored
        WifiDirectConnector.onConnectionChanged(Intent("x"))
        assertEquals(WirelessSessionState.IDLE, TransportState.wirelessState.value)
    }

    @Test fun `wifi request hidden network without start is safe`() {
        WifiDirectConnector.requestHiddenNetwork("CarSSID", "secret-pass")
        // appContext is set only via start(); without it this is a no-op, with it a framework request
        WifiDirectConnector.cancel()
        assertEquals(WirelessSessionState.IDLE, TransportState.wirelessState.value)
    }

    @Test fun `wifi connect config rejects blank device address`() {
        assertNull(WifiDirectConnector.buildConnectConfig(null))
        assertNull(WifiDirectConnector.buildConnectConfig(""))
        assertNull(WifiDirectConnector.buildConnectConfig("   "))

        val config = WifiDirectConnector.buildConnectConfig("  aa:bb:cc:dd:ee:ff  ")
        assertNotNull(config)
        assertEquals("aa:bb:cc:dd:ee:ff", config.deviceAddress)
    }

    @Test fun `wifi peer picker skips blank and unavailable peers and honors preferred address`() {
        fun peer(
            address: String?,
            status: Int,
        ): WifiP2pDevice =
            WifiP2pDevice().apply {
                deviceAddress = address
                this.status = status
            }

        assertNull(WifiDirectConnector.pickPeerAddress(emptyList(), preferredAddress = null))
        assertNull(
            WifiDirectConnector.pickPeerAddress(
                listOf(
                    peer("", WifiP2pDevice.AVAILABLE),
                    peer("   ", WifiP2pDevice.AVAILABLE),
                    peer("02:00:00:00:00:01", WifiP2pDevice.UNAVAILABLE),
                    peer("02:00:00:00:00:02", WifiP2pDevice.FAILED),
                ),
                preferredAddress = null,
            ),
        )

        val connected = peer("02:00:00:00:00:10", WifiP2pDevice.CONNECTED)
        val available = peer("02:00:00:00:00:20", WifiP2pDevice.AVAILABLE)
        val preferred = peer("AA:BB:CC:DD:EE:FF", WifiP2pDevice.AVAILABLE)

        assertEquals(
            "02:00:00:00:00:20",
            WifiDirectConnector.pickPeerAddress(listOf(connected, available), preferredAddress = null),
        )
        assertEquals(
            "AA:BB:CC:DD:EE:FF",
            WifiDirectConnector.pickPeerAddress(
                listOf(connected, available, preferred),
                preferredAddress = "aa:bb:cc:dd:ee:ff",
            ),
        )
    }

    @Test fun `wifi peers changed when idle is a safe no-op`() {
        WifiDirectConnector.cancel()
        WifiDirectConnector.onPeersChanged()
        assertEquals(WirelessSessionState.IDLE, TransportState.wirelessState.value)
    }
}
