package com.vayunmathur.web.platform

import android.content.Context
import android.util.Base64
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.web.domain.WebBluetoothCharacteristicInfo
import com.vayunmathur.web.domain.WebBluetoothCharacteristicProperties
import com.vayunmathur.web.domain.WebBluetoothDeviceInfo
import com.vayunmathur.web.domain.WebBluetoothServiceInfo
import com.vayunmathur.web.domain.WebMidiPortInfo
import com.vayunmathur.web.domain.WebNfcCodec
import com.vayunmathur.web.domain.WebNfcMessage
import com.vayunmathur.web.domain.WebNfcRecord
import com.vayunmathur.web.domain.WebUsbAlternateDescriptor
import com.vayunmathur.web.domain.WebUsbConfigurationDescriptor
import com.vayunmathur.web.domain.WebUsbDeviceInfo
import com.vayunmathur.web.domain.WebUsbEndpointDescriptor
import com.vayunmathur.web.domain.WebUsbInterfaceDescriptor
import com.vayunmathur.web.ui.WebApiConsentSheetContent
import com.vayunmathur.web.ui.WebHardwarePickerSheetContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WebHardwareBridgesTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val json = Json { ignoreUnknownKeys = true }

    private class MemoryGrantStorage : WebHardwareGrantStorage {
        var map: Map<String, Map<String, Set<String>>> = emptyMap()
        var writes = 0
        override fun read() = map
        override fun write(grants: Map<String, Map<String, Set<String>>>) {
            writes++
            map = grants
        }
    }

    private class FakeUsbHandle : WebUsbDeviceHandle {
        override val rawDescriptors: ByteArray? = null
        val controls = mutableListOf<Pair<Int, Int>>()
        val bulkOut = mutableListOf<ByteArray>()
        var closed = false

        override fun setConfiguration(configurationValue: Int) = true
        override fun claimInterface(interfaceNumber: Int, alternateSetting: Int) = true
        override fun releaseInterface(interfaceNumber: Int) = true
        override fun setInterface(interfaceNumber: Int, alternateSetting: Int) = true
        override fun controlTransfer(
            requestType: Int,
            request: Int,
            value: Int,
            index: Int,
            buffer: ByteArray?,
            length: Int,
            timeoutMs: Int,
        ): Int {
            controls += requestType to request
            if (requestType == 0xA1 && request == 0x01 && buffer != null && length >= 2) {
                buffer[0] = 0x55
                buffer[1] = 0xAA.toByte()
                return 2
            }
            if (requestType == 0xC1 && request == 0x08 && buffer != null && length >= 1) {
                buffer[0] = 0x10 // CTS high
                return 1
            }
            return length
        }

        override fun bulkTransferIn(endpointNumber: Int, length: Int): WebUsbInResult {
            try {
                Thread.sleep(25)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            return WebUsbInResult("stall", ByteArray(0))
        }

        override fun bulkTransferOut(endpointNumber: Int, data: ByteArray): WebUsbOutResult {
            bulkOut += data
            return WebUsbOutResult("ok", data.size)
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeUsbBackend(
        private val devices: List<WebUsbDeviceInfo>,
        val handle: FakeUsbHandle = FakeUsbHandle(),
    ) : WebUsbBackend {
        override fun listDevices() = devices
        override fun findDevice(deviceId: Int) = devices.firstOrNull { it.deviceId == deviceId }
        override fun hasPermission(deviceId: Int) = true
        override fun openDevice(deviceId: Int) = handle
    }

    @Test
    fun `permission store isolates private sessions and clears on clearOrigin`() {
        val storage = MemoryGrantStorage()
        val store = WebHardwarePermissionStore(storage)
        store.grant(WebHardwarePermissionStore.NS_SERIAL, "https://esp.example.com", "dev1", isPrivate = false)
        store.grant(WebHardwarePermissionStore.NS_SERIAL, "https://esp.example.com", "priv1", isPrivate = true, sessionId = "s1")

        assertTrue(store.isGranted(WebHardwarePermissionStore.NS_SERIAL, "https://esp.example.com", "dev1", isPrivate = false))
        assertFalse(store.isGranted(WebHardwarePermissionStore.NS_SERIAL, "https://esp.example.com", "dev1", isPrivate = true, sessionId = "s1"))
        assertTrue(store.isGranted(WebHardwarePermissionStore.NS_SERIAL, "https://esp.example.com", "priv1", isPrivate = true, sessionId = "s1"))
        assertEquals(1, storage.writes) // private grant never persisted

        store.clearPrivateSession("s1")
        assertFalse(store.isGranted(WebHardwarePermissionStore.NS_SERIAL, "https://esp.example.com", "priv1", isPrivate = true, sessionId = "s1"))

        store.clearOrigin("https://esp.example.com")
        assertFalse(store.isGranted(WebHardwarePermissionStore.NS_SERIAL, "https://esp.example.com", "dev1", isPrivate = false))
    }

    @Test
    fun `WebSerialBridge requests port, opens CP210x, toggles signals, writes, and cleans up on navigation`() = runBlocking {
        val cp210x = WebUsbDeviceInfo(
            deviceKey = "4292:60000:s:ESP32",
            deviceId = 7,
            deviceName = "/dev/bus/usb/001/007",
            vendorId = 0x10C4,
            productId = 0xEA60,
            productName = "CP2102 UART",
            configurations = listOf(
                WebUsbConfigurationDescriptor(
                    configurationValue = 1,
                    interfaces = listOf(
                        WebUsbInterfaceDescriptor(
                            interfaceNumber = 0,
                            alternates = listOf(
                                WebUsbAlternateDescriptor(
                                    alternateSetting = 0,
                                    interfaceClass = 0xFF,
                                    interfaceSubclass = 0,
                                    interfaceProtocol = 0,
                                    endpoints = listOf(
                                        WebUsbEndpointDescriptor(1, "in", "bulk", 64, 0x81),
                                        WebUsbEndpointDescriptor(2, "out", "bulk", 64, 0x02),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val backend = FakeUsbBackend(listOf(cp210x))
        val store = WebHardwarePermissionStore(MemoryGrantStorage())
        val messages = java.util.concurrent.CopyOnWriteArrayList<String>()
        var picker: WebHardwarePickerPrompt? = null

        val bridge = WebSerialBridge(
            context = context,
            isPrivate = false,
            permissionStore = store,
            backend = backend,
            onPickerPrompt = { picker = it },
            osPermissionRequester = { true },
            ioDispatcher = Dispatchers.IO,
            mainDispatcher = Dispatchers.Unconfined,
        )

        suspend fun awaitMsg(id: Int): String {
            repeat(200) {
                messages.firstOrNull { it.contains("\"id\":$id") }?.let { return it }
                delay(10)
            }
            error("Timed out waiting for response id=$id in $messages")
        }

        // Reject insecure HTTP origin
        bridge.handleRawMessage("""{"id":1,"op":"getPorts"}""", "http://example.com", true) { messages += it }
        assertEquals("SecurityError", json.parseToJsonElement(awaitMsg(1)).jsonObject["error"]!!.jsonObject["name"]!!.jsonPrimitive.content)

        // Request port on secure origin
        bridge.handleRawMessage("""{"id":2,"op":"requestPort","filters":[{"usbVendorId":4292}]}""", "https://esp.example.com", true) { messages += it }
        val activePicker = assertNotNull(picker)
        assertEquals(WebHardwarePickerKind.SERIAL, activePicker.kind)
        activePicker.onSelect(activePicker.items.single().id)
        awaitMsg(2)

        // Open, setSignals, getSignals, write
        bridge.handleRawMessage(
            """{"id":3,"op":"open","deviceId":7,"deviceKey":"4292:60000:s:ESP32","options":{"baudRate":115200}}""",
            "https://esp.example.com", true,
        ) { messages += it }
        awaitMsg(3)
        assertTrue(7 in bridge.openPortIds())

        bridge.handleRawMessage(
            """{"id":4,"op":"setSignals","deviceId":7,"deviceKey":"4292:60000:s:ESP32","dataTerminalReady":false,"requestToSend":true}""",
            "https://esp.example.com", true,
        ) { messages += it }
        awaitMsg(4)
        bridge.handleRawMessage(
            """{"id":5,"op":"getSignals","deviceId":7,"deviceKey":"4292:60000:s:ESP32"}""",
            "https://esp.example.com", true,
        ) { messages += it }
        val sigResp = awaitMsg(5)
        assertTrue(sigResp.contains("\"clearToSend\":true"))

        val payloadB64 = Base64.encodeToString("AT\r\n".toByteArray(), Base64.NO_WRAP)
        bridge.handleRawMessage(
            """{"id":6,"op":"write","deviceId":7,"deviceKey":"4292:60000:s:ESP32","data":"$payloadB64"}""",
            "https://esp.example.com", true,
        ) { messages += it }
        awaitMsg(6)
        assertContentEquals("AT\r\n".toByteArray(), backend.handle.bulkOut.single())

        bridge.onNavigationStarted(null, "https://other.example.com")
        assertTrue(bridge.openPortIds().isEmpty())
        assertTrue(backend.handle.closed)
        bridge.dispose()
    }

    @Test
    fun `WebHidBridge opens HID interface, sends output and receives feature reports`() = runBlocking {
        val hidUsb = WebUsbDeviceInfo(
            deviceKey = "1111:2222:s:HID1",
            deviceId = 9,
            deviceName = "/dev/bus/usb/001/009",
            vendorId = 0x1111,
            productId = 0x2222,
            productName = "Custom Keypad",
            configurations = listOf(
                WebUsbConfigurationDescriptor(
                    configurationValue = 1,
                    interfaces = listOf(
                        WebUsbInterfaceDescriptor(
                            interfaceNumber = 0,
                            alternates = listOf(
                                WebUsbAlternateDescriptor(
                                    alternateSetting = 0,
                                    interfaceClass = 0x03,
                                    interfaceSubclass = 0,
                                    interfaceProtocol = 0,
                                    endpoints = listOf(
                                        WebUsbEndpointDescriptor(1, "in", "interrupt", 64, 0x81),
                                        WebUsbEndpointDescriptor(2, "out", "interrupt", 64, 0x02),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val backend = FakeUsbBackend(listOf(hidUsb))
        val store = WebHardwarePermissionStore(MemoryGrantStorage())
        val messages = java.util.concurrent.CopyOnWriteArrayList<String>()
        var picker: WebHardwarePickerPrompt? = null

        val bridge = WebHidBridge(
            context = context,
            isPrivate = false,
            permissionStore = store,
            backend = backend,
            onPickerPrompt = { picker = it },
            osPermissionRequester = { true },
            ioDispatcher = Dispatchers.IO,
            mainDispatcher = Dispatchers.Unconfined,
        )

        suspend fun awaitMsg(id: Int): String {
            repeat(200) {
                messages.firstOrNull { it.contains("\"id\":$id") }?.let { return it }
                delay(10)
            }
            error("Timed out waiting for response id=$id in $messages")
        }

        bridge.handleRawMessage("""{"id":1,"op":"requestDevice","filters":[{"vendorId":4369}]}""", "https://via.example.com", true) { messages += it }
        val p = assertNotNull(picker)
        p.onSelect(p.items.single().id)
        awaitMsg(1)

        val devKey = "1111:2222:s:HID1:hid:0"
        bridge.handleRawMessage("""{"id":2,"op":"open","deviceId":9,"deviceKey":"$devKey","interfaceNumber":0}""", "https://via.example.com", true) { messages += it }
        awaitMsg(2)
        assertTrue(devKey in bridge.openDeviceKeys())

        val outB64 = Base64.encodeToString(byteArrayOf(0x01, 0x02), Base64.NO_WRAP)
        bridge.handleRawMessage("""{"id":3,"op":"sendReport","deviceId":9,"deviceKey":"$devKey","interfaceNumber":0,"reportId":1,"data":"$outB64"}""", "https://via.example.com", true) { messages += it }
        awaitMsg(3)
        assertContentEquals(byteArrayOf(0x01, 0x01, 0x02), backend.handle.bulkOut.single())

        bridge.handleRawMessage("""{"id":4,"op":"receiveFeatureReport","deviceId":9,"deviceKey":"$devKey","interfaceNumber":0,"reportId":0}""", "https://via.example.com", true) { messages += it }
        val featResp = json.parseToJsonElement(awaitMsg(4)).jsonObject["result"]!!.jsonObject["data"]!!.jsonPrimitive.content
        assertContentEquals(byteArrayOf(0x55, 0xAA.toByte()), Base64.decode(featResp, Base64.DEFAULT))

        bridge.dispose()
        assertTrue(backend.handle.closed)
    }

    @Test
    fun `WebBluetoothBridge scans, connects GATT, reads, writes, and streams notifications`() = runBlocking {
        var notifyCb: ((String, String, ByteArray) -> Unit)? = null
        var scanStopped = false
        var gattClosed = false
        val written = mutableListOf<ByteArray>()

        val fakeGatt = object : WebBluetoothGattHandle {
            override suspend fun getPrimaryServices() = listOf(
                WebBluetoothServiceInfo("0000180f-0000-1000-8000-00805f9b34fb", true),
            )
            override suspend fun getCharacteristics(serviceUuid: String) = listOf(
                WebBluetoothCharacteristicInfo(
                    uuid = "00002a19-0000-1000-8000-00805f9b34fb",
                    serviceUuid = serviceUuid,
                    properties = WebBluetoothCharacteristicProperties(read = true, write = true, notify = true),
                ),
            )
            override suspend fun readCharacteristic(serviceUuid: String, characteristicUuid: String) = byteArrayOf(87)
            override suspend fun writeCharacteristic(serviceUuid: String, characteristicUuid: String, data: ByteArray, withResponse: Boolean) {
                written += data
            }
            override suspend fun setNotifications(serviceUuid: String, characteristicUuid: String, enabled: Boolean) {}
            override fun disconnectAndClose() {
                gattClosed = true
            }
        }
        val fakeBackend = object : WebBluetoothBackend {
            override fun isAvailable() = true
            override fun hasScanAndConnectPermissions() = true
            override fun startScan(onResult: (WebBluetoothDeviceInfo) -> Unit): () -> Unit {
                onResult(
                    WebBluetoothDeviceInfo(
                        id = "AA:BB:CC:00:00:01",
                        name = "Battery Beacon",
                        rssi = -48,
                        advertisedServices = listOf("0000180f-0000-1000-8000-00805f9b34fb"),
                    ),
                )
                return { scanStopped = true }
            }
            override suspend fun connectGatt(
                deviceId: String,
                onDisconnected: () -> Unit,
                onCharacteristicChanged: (String, String, ByteArray) -> Unit,
            ): WebBluetoothGattHandle {
                notifyCb = onCharacteristicChanged
                return fakeGatt
            }
        }

        val store = WebHardwarePermissionStore(MemoryGrantStorage())
        val messages = java.util.concurrent.CopyOnWriteArrayList<String>()
        var picker: WebHardwarePickerPrompt? = null
        val bridge = WebBluetoothBridge(
            context = context,
            isPrivate = false,
            permissionStore = store,
            backend = fakeBackend,
            onPickerPrompt = { picker = it },
            mainDispatcher = Dispatchers.Unconfined,
        )

        bridge.handleRawMessage(
            """{"id":1,"op":"requestDevice","filters":[{"services":["battery_service"]}]}""",
            "https://ble.example.com", true,
        ) { messages += it }
        val activePicker = assertNotNull(picker)
        assertEquals(WebHardwarePickerKind.BLUETOOTH, activePicker.kind)
        activePicker.onSelect("AA:BB:CC:00:00:01")
        assertTrue(scanStopped)

        bridge.handleRawMessage("""{"id":2,"op":"connect","deviceId":"AA:BB:CC:00:00:01"}""", "https://ble.example.com", true) { messages += it }
        assertTrue("AA:BB:CC:00:00:01" in bridge.connectedDeviceIds())

        bridge.handleRawMessage(
            """{"id":3,"op":"readCharacteristic","deviceId":"AA:BB:CC:00:00:01","serviceUuid":"battery_service","characteristicUuid":"battery_level"}""",
            "https://ble.example.com", true,
        ) { messages += it }
        val readB64 = json.parseToJsonElement(messages.last { it.contains("\"id\":3") }).jsonObject["result"]!!.jsonObject["data"]!!.jsonPrimitive.content
        assertContentEquals(byteArrayOf(87), Base64.decode(readB64, Base64.DEFAULT))

        notifyCb!!.invoke("0000180f-0000-1000-8000-00805f9b34fb", "00002a19-0000-1000-8000-00805f9b34fb", byteArrayOf(85))
        assertTrue(messages.any { it.contains("characteristicvaluechanged") })

        bridge.dispose()
        assertTrue(gattClosed)
    }

    @Test
    fun `WebNfcBridge requests consent, reads NDEF tag, writes tag, and disables reader mode on pause`() = runBlocking {
        var tagCb: ((WebNfcDiscoveredTag) -> Unit)? = null
        var disabledCount = 0
        val fakeBackend = object : WebNfcBackend {
            override fun isAvailable() = true
            override fun enableReaderMode(onTagDiscovered: (WebNfcDiscoveredTag) -> Unit): Boolean {
                tagCb = onTagDiscovered
                return true
            }
            override fun disableReaderMode() {
                disabledCount++
            }
        }
        val messages = java.util.concurrent.CopyOnWriteArrayList<String>()
        var consent: WebApiConsentPrompt? = null
        val bridge = WebNfcBridge(
            context = context,
            isPrivate = false,
            permissionStore = WebHardwarePermissionStore(MemoryGrantStorage()),
            backend = fakeBackend,
            onConsentPrompt = { consent = it },
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )

        bridge.handleRawMessage("""{"id":1,"op":"scan"}""", "https://nfc.example.com", true) { messages += it }
        val prompt = assertNotNull(consent)
        assertEquals(WebApiConsentKind.NFC, prompt.kind)
        prompt.onAllow()
        assertTrue(bridge.isReaderEnabled())

        val sampleBytes = WebNfcCodec.encodeMessage(
            WebNfcMessage(
                listOf(WebNfcRecord(recordType = "url", dataBase64 = Base64.encodeToString("https://example.com".toByteArray(), Base64.NO_WRAP))),
            ),
        )
        tagCb!!.invoke(
            object : WebNfcDiscoveredTag {
                override val serialNumber = "04:aa:bb"
                override fun readNdefBytes() = sampleBytes
                override fun writeNdefBytes(bytes: ByteArray, overwrite: Boolean) = true
                override fun makeReadOnly() = true
            },
        )
        assertTrue(messages.any { it.contains("\"type\":\"reading\"") && it.contains("04:aa:bb") })

        bridge.onPause()
        assertFalse(bridge.isReaderEnabled())
        assertTrue(disabledCount >= 1)
        bridge.dispose()
    }

    @Test
    fun `WebMidiBridge enforces SysEx consent and forwards MIDI input and output messages`() = runBlocking {
        var inputCb: ((ByteArray) -> Unit)? = null
        val sent = mutableListOf<ByteArray>()
        var closedAll = false
        val fakeBackend = object : WebMidiBackend {
            override fun isAvailable() = true
            override fun listPorts() = listOf(
                WebMidiPortInfo(id = "input:1:0", name = "Synth In", type = "input"),
                WebMidiPortInfo(id = "output:1:0", name = "Synth Out", type = "output"),
            )
            override fun registerDeviceListener(onPortChanged: (WebMidiPortInfo) -> Unit): () -> Unit = {}
            override suspend fun openPort(portId: String, onMessage: (ByteArray) -> Unit): WebMidiPortInfo {
                if (portId.startsWith("input:")) inputCb = onMessage
                return WebMidiPortInfo(id = portId, name = "Synth", type = portId.substringBefore(':'), connection = "open")
            }
            override fun closePort(portId: String) {}
            override fun send(portId: String, data: ByteArray, timestampMs: Double) {
                sent += data
            }
            override fun closeAll() {
                closedAll = true
            }
        }
        val messages = java.util.concurrent.CopyOnWriteArrayList<String>()
        var consent: WebApiConsentPrompt? = null
        val bridge = WebMidiBridge(
            context = context,
            isPrivate = false,
            permissionStore = WebHardwarePermissionStore(MemoryGrantStorage()),
            backend = fakeBackend,
            onConsentPrompt = { consent = it },
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )

        bridge.handleRawMessage("""{"id":1,"op":"requestMIDIAccess","sysex":false}""", "https://midi.example.com", true) { messages += it }
        assertEquals(WebApiConsentKind.MIDI, assertNotNull(consent).kind)
        consent!!.onAllow()

        val resp1 = json.parseToJsonElement(messages.last { it.contains("\"id\":1") }).jsonObject["result"]!!.jsonObject
        assertEquals(1, resp1["inputs"]!!.jsonArray.size)
        assertEquals(1, resp1["outputs"]!!.jsonArray.size)

        // SysEx send must be rejected when sysex was not granted
        val sysexB64 = Base64.encodeToString(byteArrayOf(0xF0.toByte(), 0x7E, 0xF7.toByte()), Base64.NO_WRAP)
        bridge.handleRawMessage("""{"id":2,"op":"send","portId":"output:1:0","data":"$sysexB64"}""", "https://midi.example.com", true) { messages += it }
        assertEquals("InvalidAccessError", json.parseToJsonElement(messages.last { it.contains("\"id\":2") }).jsonObject["error"]!!.jsonObject["name"]!!.jsonPrimitive.content)

        // Normal Note On succeeds
        val noteB64 = Base64.encodeToString(byteArrayOf(0x90.toByte(), 0x3C, 0x64), Base64.NO_WRAP)
        bridge.handleRawMessage("""{"id":3,"op":"send","portId":"output:1:0","data":"$noteB64"}""", "https://midi.example.com", true) { messages += it }
        assertContentEquals(byteArrayOf(0x90.toByte(), 0x3C, 0x64), sent.single())

        bridge.handleRawMessage("""{"id":4,"op":"openPort","portId":"input:1:0"}""", "https://midi.example.com", true) { messages += it }
        inputCb!!.invoke(byteArrayOf(0x80.toByte(), 0x3C, 0x00))
        assertTrue(messages.any { it.contains("\"type\":\"midimessage\"") })

        bridge.dispose()
        assertTrue(closedAll)
    }

    @Test
    fun `hardware picker sheet renders and invokes onSelect`() {
        var selected: String? = null
        rule.setContent {
            WebHardwarePickerSheetContent(
                kind = WebHardwarePickerKind.BLUETOOTH,
                origin = "https://ble.example.com",
                host = "ble.example.com",
                items = listOf(WebHardwarePickerItem("id-1", "Heart Rate Sensor", "AA:BB:CC • -50 dBm")),
                isScanning = true,
                onSelect = { selected = it },
                onCancel = {},
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Heart Rate Sensor").assertIsDisplayed().performClick()
        assertEquals("id-1", selected)
    }

    @Test
    fun `consent sheet renders and invokes onAllow`() {
        var allowed = false
        rule.setContent {
            WebApiConsentSheetContent(
                kind = WebApiConsentKind.MIDI_SYSEX,
                origin = "https://synth.example.com",
                host = "synth.example.com",
                onAllow = { allowed = true },
                onDeny = {},
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Allow").assertIsDisplayed().performClick()
        assertTrue(allowed)
    }
}
