package com.vayunmathur.home.network

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothProfile
import com.vayunmathur.home.protocol.HubBleCodec
import com.vayunmathur.home.protocol.HubBleContract
import com.vayunmathur.home.protocol.HubProvisionStatus
import com.vayunmathur.home.protocol.HubWifiProvision
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Regression tests for BLE GATT provisioning state transitions, races, and error handling. */
class HubBleProvisionerTest {
    private class FakeBleGattLink(
        private val mtuResult: Boolean = true,
        private val discoverResult: Boolean = true,
        private val hasProvisionChar: Boolean = true,
        private val enableNotifyResult: Boolean? = true,
        private val writePayloadResult: Boolean = true,
    ) : BleGattLink {
        var mtuRequested: Boolean = false
        var servicesDiscovered: Boolean = false
        var discoverCount: Int = 0
        var notifyEnabled: Boolean = false
        var writtenPayload: ByteArray? = null
        var writeCount: Int = 0
        var disconnected: Boolean = false
        var closed: Boolean = false

        override fun requestMtu(mtu: Int): Boolean {
            mtuRequested = true
            return mtuResult
        }

        override fun discoverServices(): Boolean {
            servicesDiscovered = true
            discoverCount++
            return discoverResult
        }

        override fun hasProvisionCharacteristic(
            serviceUuid: UUID,
            provisionCharUuid: UUID,
        ): Boolean = hasProvisionChar

        override fun enableStatusNotifications(
            serviceUuid: UUID,
            statusCharUuid: UUID,
            cccdUuid: UUID,
        ): Boolean? {
            notifyEnabled = true
            return enableNotifyResult
        }

        override fun writeProvisionPayload(
            serviceUuid: UUID,
            provisionCharUuid: UUID,
            payload: ByteArray,
        ): Boolean {
            writtenPayload = payload
            writeCount++
            return writePayloadResult
        }

        override fun disconnect() {
            disconnected = true
        }

        override fun close() {
            closed = true
        }
    }

    private val payload = HubBleCodec.encodeProvision(HubWifiProvision("HomeWiFi", "supersecret", "Hallway Hub"))
    private val statusUuid = UUID.fromString(HubBleContract.CHAR_STATUS_UUID)

    @Test
    fun staleDisconnectFromPreviousAttemptDoesNotCloseNewAttempt() {
        val controller = BleProvisionController()
        val link1 = FakeBleGattLink()
        val link2 = FakeBleGattLink()
        var gen1 = 0L
        var gen2 = 0L

        controller.startProvision(payload) { gen ->
            gen1 = gen
            link1
        }
        controller.startProvision(payload) { gen ->
            gen2 = gen
            link2
        }
        assertTrue(link1.closed)
        assertFalse(link2.closed)

        // Late Binder disconnect callback from attempt 1 must not touch attempt 2.
        controller.onConnectionStateChange(gen1, link1, status = 133, newState = BluetoothProfile.STATE_DISCONNECTED)
        assertFalse(link2.closed)
        assertEquals(HubBleContract.STATE_CONNECTING, controller.provisionStatus.value?.state)

        // Attempt 2 completes cleanly.
        controller.onConnectionStateChange(gen2, link2, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        assertTrue(link2.mtuRequested)
        controller.onMtuChanged(gen2, link2)
        assertTrue(link2.servicesDiscovered)
        controller.onServicesDiscovered(gen2, link2, BluetoothGatt.GATT_SUCCESS)
        assertTrue(link2.notifyEnabled)
        controller.onDescriptorWrite(gen2, link2, BluetoothGatt.GATT_SUCCESS)
        assertTrue(link2.writtenPayload != null)
        controller.onCharacteristicWrite(gen2, link2, BluetoothGatt.GATT_SUCCESS)
        val connected =
            HubProvisionStatus(
                state = HubBleContract.STATE_CONNECTED,
                hubId = "hub-01",
                ip = "192.168.1.42",
                port = 55400,
            )
        controller.onStatusBytes(gen2, link2, statusUuid, HubBleCodec.encodeStatus(connected))
        assertEquals(connected, controller.provisionStatus.value)
        assertTrue(link2.closed)
    }

    @Test
    fun disconnectAfterHubFailurePreservesHubDiagnosticDetail() {
        val controller = BleProvisionController()
        val link = FakeBleGattLink()
        var gen = 0L
        controller.startProvision(payload) { g ->
            gen = g
            link
        }
        val hubFailure = HubProvisionStatus(state = HubBleContract.STATE_FAILED, detail = "Wrong Wi-Fi password")
        controller.onStatusBytes(gen, link, statusUuid, HubBleCodec.encodeStatus(hubFailure))
        assertEquals(hubFailure, controller.provisionStatus.value)
        assertTrue(link.closed)

        // Subsequent Binder disconnect must not overwrite the hub's real error message.
        controller.onConnectionStateChange(gen, link, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_DISCONNECTED)
        assertEquals(hubFailure, controller.provisionStatus.value)
    }

    @Test
    fun gattStartAndWriteFailuresTransitionImmediatelyToFailed() {
        val controller = BleProvisionController()

        // Null return from connectGatt must not wedge in STATE_CONNECTING.
        controller.startProvision(payload) { null }
        assertEquals(HubBleContract.STATE_FAILED, controller.provisionStatus.value?.state)

        // Failed discoverServices after MTU must fail immediately.
        val badDiscover = FakeBleGattLink(discoverResult = false)
        var gen = 0L
        controller.startProvision(payload) { g ->
            gen = g
            badDiscover
        }
        controller.onMtuChanged(gen, badDiscover)
        assertEquals(HubBleContract.STATE_FAILED, controller.provisionStatus.value?.state)
        assertTrue(badDiscover.closed)

        // Failed CCCD write start must fail immediately.
        val badNotify = FakeBleGattLink(enableNotifyResult = false)
        controller.startProvision(payload) { g ->
            gen = g
            badNotify
        }
        controller.onServicesDiscovered(gen, badNotify, BluetoothGatt.GATT_SUCCESS)
        assertEquals(HubBleContract.STATE_FAILED, controller.provisionStatus.value?.state)
        assertTrue(badNotify.closed)

        // Non-success onDescriptorWrite status must fail instead of writing credentials blind.
        val badCccdStatus = FakeBleGattLink()
        controller.startProvision(payload) { g ->
            gen = g
            badCccdStatus
        }
        controller.onDescriptorWrite(gen, badCccdStatus, status = 133)
        assertEquals(HubBleContract.STATE_FAILED, controller.provisionStatus.value?.state)
        assertTrue(badCccdStatus.writtenPayload == null)
        assertTrue(badCccdStatus.closed)

        // Failed characteristic write start must fail immediately.
        val badWrite = FakeBleGattLink(writePayloadResult = false)
        controller.startProvision(payload) { g ->
            gen = g
            badWrite
        }
        controller.onDescriptorWrite(gen, badWrite, BluetoothGatt.GATT_SUCCESS)
        assertEquals(HubBleContract.STATE_FAILED, controller.provisionStatus.value?.state)
        assertTrue(badWrite.closed)
    }

    @Test
    fun lateCharacteristicWriteAckDoesNotRegressTerminalConnectedStatus() {
        val controller = BleProvisionController()
        val link = FakeBleGattLink()
        var gen = 0L
        controller.startProvision(payload) { g ->
            gen = g
            link
        }
        val connected = HubProvisionStatus(state = HubBleContract.STATE_CONNECTED, hubId = "hub-01", ip = "192.168.1.9")
        controller.onStatusBytes(gen, link, statusUuid, HubBleCodec.encodeStatus(connected))
        controller.onCharacteristicWrite(gen, link, BluetoothGatt.GATT_SUCCESS)
        assertEquals(connected, controller.provisionStatus.value)
    }

    @Test
    fun duplicateMtuAndDiscoveryCallbacksDoNotAbortOrDoubleWrite() {
        val controller = BleProvisionController()
        val link = FakeBleGattLink()
        var gen = 0L
        controller.startProvision(payload) { g ->
            gen = g
            link
        }
        controller.onConnectionStateChange(gen, link, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        controller.onMtuChanged(gen, link)
        controller.onServicesDiscovered(gen, link, BluetoothGatt.GATT_SUCCESS)
        // Unsolicited second MTU callback from peripheral must not restart discovery or fail.
        controller.onMtuChanged(gen, link)
        controller.onServicesDiscovered(gen, link, BluetoothGatt.GATT_SUCCESS)
        controller.onDescriptorWrite(gen, link, BluetoothGatt.GATT_SUCCESS)
        // Duplicate descriptor callback must not write Wi-Fi credentials twice.
        controller.onDescriptorWrite(gen, link, BluetoothGatt.GATT_SUCCESS)

        assertEquals(1, link.discoverCount)
        assertEquals(1, link.writeCount)
        assertFalse(link.closed)
        assertEquals(HubBleContract.STATE_CONNECTING, controller.provisionStatus.value?.state)
    }

    @Test
    fun staleConnectedCallbackClosesStaleLinkWithoutTouchingActiveAttempt() {
        val controller = BleProvisionController()
        val link1 = FakeBleGattLink()
        val link2 = FakeBleGattLink()
        var gen1 = 0L
        controller.startProvision(payload) { g ->
            gen1 = g
            link1
        }
        controller.startProvision(payload) { link2 }
        link1.closed = false
        controller.onConnectionStateChange(gen1, link1, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        assertTrue(link1.closed)
        assertFalse(link2.closed)
        assertEquals(HubBleContract.STATE_CONNECTING, controller.provisionStatus.value?.state)
    }
}
