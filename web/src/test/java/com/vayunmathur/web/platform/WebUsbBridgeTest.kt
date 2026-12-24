package com.vayunmathur.web.platform

import android.content.Context
import android.os.Looper
import android.util.Base64
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.web.data.WebDatabase
import com.vayunmathur.web.domain.WebUsbAlternateDescriptor
import com.vayunmathur.web.domain.WebUsbConfigurationDescriptor
import com.vayunmathur.web.domain.WebUsbDeviceInfo
import com.vayunmathur.web.domain.WebUsbEndpointDescriptor
import com.vayunmathur.web.domain.WebUsbInterfaceDescriptor
import com.vayunmathur.web.ui.WebUsbDevicePickerSheetContent
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class WebUsbBridgeTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val json = Json { ignoreUnknownKeys = true }

    private class InMemoryGrantStorage : WebUsbGrantStorage {
        var stored: Map<String, Set<String>> = emptyMap()
        var writeCount = 0
        override fun read(): Map<String, Set<String>> = stored
        override fun write(grants: Map<String, Set<String>>) {
            writeCount++
            stored = grants
        }
    }

    private class FakeDeviceHandle : WebUsbDeviceHandle {
        override val rawDescriptors: ByteArray = ByteArray(18).apply {
            this[2] = 0x10; this[3] = 0x02
            this[12] = 0x34; this[13] = 0x01
        }
        var closed = false
        var selectedConfig: Int? = null
        val claimedInterfaces = mutableSetOf<Int>()
        val releasedInterfaces = mutableListOf<Int>()
        val selectedAlternates = mutableMapOf<Int, Int>()
        var lastControlRequestType: Int = -1
        var lastControlRequest: Int = -1
        var lastControlValue: Int = -1
        var lastControlIndex: Int = -1
        var lastBulkOut: ByteArray = ByteArray(0)
        var bulkInResponse: ByteArray = byteArrayOf(0x41, 0x44, 0x42)

        override fun setConfiguration(configurationValue: Int): Boolean {
            selectedConfig = configurationValue
            claimedInterfaces.clear()
            return true
        }

        override fun claimInterface(interfaceNumber: Int, alternateSetting: Int): Boolean {
            claimedInterfaces.add(interfaceNumber)
            selectedAlternates[interfaceNumber] = alternateSetting
            return true
        }

        override fun releaseInterface(interfaceNumber: Int): Boolean {
            claimedInterfaces.remove(interfaceNumber)
            releasedInterfaces.add(interfaceNumber)
            return true
        }

        override fun setInterface(interfaceNumber: Int, alternateSetting: Int): Boolean {
            if (interfaceNumber !in claimedInterfaces) return false
            selectedAlternates[interfaceNumber] = alternateSetting
            return true
        }

        override fun controlTransfer(
            requestType: Int,
            request: Int,
            value: Int,
            index: Int,
            buffer: ByteArray?,
            length: Int,
            timeoutMs: Int,
        ): Int {
            lastControlRequestType = requestType
            lastControlRequest = request
            lastControlValue = value
            lastControlIndex = index
            if ((requestType and 0x80) != 0 && buffer != null) {
                val fill = minOf(length, 2)
                if (fill > 0) buffer[0] = 0x12
                if (fill > 1) buffer[1] = 0x34
                return fill
            }
            return length
        }

        override fun bulkTransferIn(endpointNumber: Int, length: Int): WebUsbInResult {
            val out = bulkInResponse.copyOf(minOf(length, bulkInResponse.size))
            return WebUsbInResult("ok", out)
        }

        override fun bulkTransferOut(endpointNumber: Int, data: ByteArray): WebUsbOutResult {
            lastBulkOut = data.copyOf()
            return WebUsbOutResult("ok", data.size)
        }

        override fun close() {
            closed = true
            releasedInterfaces.addAll(claimedInterfaces)
            claimedInterfaces.clear()
        }
    }

    private class FakeUsbBackend(
        var devices: MutableList<WebUsbDeviceInfo> = mutableListOf(),
    ) : WebUsbBackend {
        val permitted = mutableSetOf<Int>()
        val handles = mutableMapOf<Int, FakeDeviceHandle>()

        override fun listDevices(): List<WebUsbDeviceInfo> = devices.toList()
        override fun findDevice(deviceId: Int): WebUsbDeviceInfo? = devices.firstOrNull { it.deviceId == deviceId }
        override fun hasPermission(deviceId: Int): Boolean = deviceId in permitted
        override fun openDevice(deviceId: Int): WebUsbDeviceHandle? {
            if (findDevice(deviceId) == null) return null
            return FakeDeviceHandle().also { handles[deviceId] = it }
        }
    }

    private fun sampleDevice(
        id: Int = 1,
        vendorId: Int = 0x18D1,
        productId: Int = 0x4EE7,
        serial: String? = "SER123",
    ) = WebUsbDeviceInfo(
        deviceKey = "$vendorId:$productId:s:${serial ?: "none"}",
        deviceId = id,
        deviceName = "/dev/bus/usb/001/00$id",
        vendorId = vendorId,
        productId = productId,
        manufacturerName = "Google",
        productName = "Pixel 9",
        serialNumber = serial,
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
                                interfaceSubclass = 0x42,
                                interfaceProtocol = 0x01,
                                endpoints = listOf(
                                    WebUsbEndpointDescriptor(1, "in", "bulk", 512, 0x81),
                                    WebUsbEndpointDescriptor(2, "out", "bulk", 512, 0x02),
                                ),
                            ),
                            WebUsbAlternateDescriptor(
                                alternateSetting = 1,
                                interfaceClass = 0xFF,
                                interfaceSubclass = 0x42,
                                interfaceProtocol = 0x01,
                            ),
                        ),
                    ),
                ),
            ),
        ),
    )

    private val createdBridges = mutableListOf<WebUsbBridge>()

    @AfterTest
    fun tearDown() {
        createdBridges.forEach { it.dispose() }
        createdBridges.clear()
    }

    private fun awaitReply(replies: List<JsonObject>, id: Int): JsonObject {
        runBlocking {
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                if (replies.any { it["id"]?.jsonPrimitive?.int == id }) return@runBlocking
                delay(5)
            }
        }
        return replies.first { it["id"]?.jsonPrimitive?.int == id }
    }

    private fun newBridge(
        isPrivate: Boolean = false,
        store: WebUsbPermissionStore = WebUsbPermissionStore(InMemoryGrantStorage()),
        backend: FakeUsbBackend = FakeUsbBackend(),
        onPrompt: (WebUsbPickerPrompt?) -> Unit = {},
        osPerm: suspend (Int) -> Boolean = { true },
    ): WebUsbBridge = WebUsbBridge(
        context = context,
        isPrivate = isPrivate,
        permissionStore = store,
        backend = backend,
        onPromptChange = onPrompt,
        osPermissionRequester = osPerm,
        ioDispatcher = Dispatchers.Unconfined,
        mainDispatcher = Dispatchers.Unconfined,
    ).also { createdBridges += it }

    @Test
    fun `insecure origin and subframes are rejected with SecurityError`() {
        val bridge = newBridge()
        val replies = mutableListOf<JsonObject>()
        val send: (String) -> Unit = { replies += json.parseToJsonElement(it).jsonObject }

        bridge.handleRawMessage("""{"id":1,"op":"getDevices"}""", "http://example.com", true, send)
        val r1 = awaitReply(replies, 1)
        assertEquals("SecurityError", r1["error"]?.jsonObject?.get("name")?.jsonPrimitive?.content)

        bridge.handleRawMessage("""{"id":2,"op":"getDevices"}""", "file:///sdcard/a.html", true, send)
        val r2 = awaitReply(replies, 2)
        assertEquals("SecurityError", r2["error"]?.jsonObject?.get("name")?.jsonPrimitive?.content)

        bridge.handleRawMessage("""{"id":3,"op":"getDevices"}""", "https://flash.android.com", false, send)
        val r3 = awaitReply(replies, 3)
        assertEquals("SecurityError", r3["error"]?.jsonObject?.get("name")?.jsonPrimitive?.content)
    }

    @Test
    fun `requestDevice grants per-origin permission isolates origins and supports forget`() {
        val storage = InMemoryGrantStorage()
        val store = WebUsbPermissionStore(storage)
        val dev = sampleDevice()
        val backend = FakeUsbBackend(mutableListOf(dev))
        var prompt: WebUsbPickerPrompt? = null
        val bridge = newBridge(
            isPrivate = false,
            store = store,
            backend = backend,
            onPrompt = { prompt = it },
            osPerm = { id ->
                backend.permitted += id
                true
            },
        )
        val replies = mutableListOf<JsonObject>()
        val send: (String) -> Unit = { replies += json.parseToJsonElement(it).jsonObject }

        bridge.handleRawMessage(
            """{"id":1,"op":"requestDevice","filters":[{"vendorId":6353}]}""",
            "https://flash.android.com",
            true,
            send,
        )
        assertNotNull(prompt)
        assertEquals("flash.android.com", prompt!!.host)
        assertEquals(1, prompt!!.devices.size)

        // User selects the device.
        prompt!!.onSelect(dev)
        val reqReply = awaitReply(replies, 1)
        assertEquals(0x18D1, reqReply["result"]?.jsonObject?.get("device")?.jsonObject?.get("vendorId")?.jsonPrimitive?.int)
        assertNull(prompt)
        assertTrue(storage.writeCount > 0)

        // Origin A sees the granted device in getDevices().
        bridge.handleRawMessage("""{"id":2,"op":"getDevices"}""", "https://flash.android.com", true, send)
        val getA = awaitReply(replies, 2)
        assertEquals(1, getA["result"]?.jsonObject?.get("devices")?.jsonArray?.size)

        // Origin B does NOT see Origin A's grant.
        bridge.handleRawMessage("""{"id":3,"op":"getDevices"}""", "https://other.example", true, send)
        val getB = awaitReply(replies, 3)
        assertEquals(0, getB["result"]?.jsonObject?.get("devices")?.jsonArray?.size)

        // Origin A calls forget() -> revoked and no longer returned.
        bridge.handleRawMessage(
            """{"id":4,"op":"forget","deviceId":1,"deviceKey":"${dev.deviceKey}"}""",
            "https://flash.android.com",
            true,
            send,
        )
        awaitReply(replies, 4)
        bridge.handleRawMessage("""{"id":5,"op":"getDevices"}""", "https://flash.android.com", true, send)
        val getAfterForget = awaitReply(replies, 5)
        assertEquals(0, getAfterForget["result"]?.jsonObject?.get("devices")?.jsonArray?.size)
    }

    @Test
    fun `requestDevice cancel or OS denial rejects with NotFoundError`() {
        val dev = sampleDevice()
        val backend = FakeUsbBackend(mutableListOf(dev))
        var prompt: WebUsbPickerPrompt? = null
        val bridge = newBridge(
            backend = backend,
            onPrompt = { prompt = it },
            osPerm = { false },
        )
        val replies = mutableListOf<JsonObject>()
        val send: (String) -> Unit = { replies += json.parseToJsonElement(it).jsonObject }

        // User cancels picker.
        bridge.handleRawMessage("""{"id":1,"op":"requestDevice","filters":[]}""", "https://flash.android.com", true, send)
        prompt!!.onCancel()
        val cancelReply = awaitReply(replies, 1)
        assertEquals("NotFoundError", cancelReply["error"]?.jsonObject?.get("name")?.jsonPrimitive?.content)

        // User picks device but OS UsbManager permission dialog is denied.
        bridge.handleRawMessage("""{"id":2,"op":"requestDevice","filters":[]}""", "https://flash.android.com", true, send)
        prompt!!.onSelect(dev)
        val denyReply = awaitReply(replies, 2)
        assertEquals("NotFoundError", denyReply["error"]?.jsonObject?.get("name")?.jsonPrimitive?.content)
    }

    @Test
    fun `private tab grants never persist and are cleared on dispose`() {
        val storage = InMemoryGrantStorage()
        val store = WebUsbPermissionStore(storage)
        val dev = sampleDevice()
        val backend = FakeUsbBackend(mutableListOf(dev)).apply { permitted += dev.deviceId }

        // Pre-grant in normal mode: private tab must not inherit it.
        store.grant("https://flash.android.com", dev.deviceKey, isPrivate = false)
        val writesBeforePrivate = storage.writeCount

        var prompt: WebUsbPickerPrompt? = null
        val privateBridge = newBridge(
            isPrivate = true,
            store = store,
            backend = backend,
            onPrompt = { prompt = it },
        )
        val replies = mutableListOf<JsonObject>()
        val send: (String) -> Unit = { replies += json.parseToJsonElement(it).jsonObject }

        privateBridge.handleRawMessage("""{"id":1,"op":"getDevices"}""", "https://flash.android.com", true, send)
        assertEquals(0, awaitReply(replies, 1)["result"]?.jsonObject?.get("devices")?.jsonArray?.size)

        // Grant inside private tab -> stays purely in memory, never writes to storage.
        privateBridge.handleRawMessage("""{"id":2,"op":"requestDevice","filters":[]}""", "https://flash.android.com", true, send)
        prompt!!.onSelect(dev)
        awaitReply(replies, 2)
        assertEquals(writesBeforePrivate, storage.writeCount)

        privateBridge.handleRawMessage("""{"id":3,"op":"getDevices"}""", "https://flash.android.com", true, send)
        assertEquals(1, awaitReply(replies, 3)["result"]?.jsonObject?.get("devices")?.jsonArray?.size)

        privateBridge.dispose()
        assertEquals(writesBeforePrivate, storage.writeCount)
    }

    @Test
    fun `full USB transfer flow and lifecycle cleanup on origin change and dispose`() {
        val store = WebUsbPermissionStore(InMemoryGrantStorage())
        val dev = sampleDevice()
        val backend = FakeUsbBackend(mutableListOf(dev)).apply { permitted += dev.deviceId }
        store.grant("https://flash.android.com", dev.deviceKey, isPrivate = false)

        val bridge = newBridge(store = store, backend = backend)
        val replies = mutableListOf<JsonObject>()
        val send: (String) -> Unit = { replies += json.parseToJsonElement(it).jsonObject }

        bridge.handleRawMessage("""{"id":1,"op":"open","deviceId":1,"deviceKey":"${dev.deviceKey}"}""", "https://flash.android.com", true, send)
        awaitReply(replies, 1)
        val handle = backend.handles[1]!!
        assertFalse(handle.closed)

        bridge.handleRawMessage("""{"id":2,"op":"selectConfiguration","deviceId":1,"deviceKey":"${dev.deviceKey}","configurationValue":1}""", "https://flash.android.com", true, send)
        awaitReply(replies, 2)
        assertEquals(1, handle.selectedConfig)

        bridge.handleRawMessage("""{"id":3,"op":"claimInterface","deviceId":1,"deviceKey":"${dev.deviceKey}","interfaceNumber":0}""", "https://flash.android.com", true, send)
        awaitReply(replies, 3)
        assertTrue(0 in handle.claimedInterfaces)

        bridge.handleRawMessage("""{"id":4,"op":"selectAlternateInterface","deviceId":1,"deviceKey":"${dev.deviceKey}","interfaceNumber":0,"alternateSetting":1}""", "https://flash.android.com", true, send)
        awaitReply(replies, 4)
        assertEquals(1, handle.selectedAlternates[0])

        bridge.handleRawMessage(
            """{"id":5,"op":"controlTransferIn","deviceId":1,"deviceKey":"${dev.deviceKey}","requestType":"vendor","recipient":"interface","request":5,"value":1,"index":0,"length":2}""",
            "https://flash.android.com",
            true,
            send,
        )
        val ctrlIn = awaitReply(replies, 5)["result"]!!.jsonObject
        assertEquals("ok", ctrlIn["status"]?.jsonPrimitive?.content)
        assertContentEquals(byteArrayOf(0x12, 0x34), Base64.decode(ctrlIn["data"]!!.jsonPrimitive.content, Base64.DEFAULT))
        assertEquals(0xC1, handle.lastControlRequestType)

        val outPayload = Base64.encodeToString(byteArrayOf(1, 2, 3, 4), Base64.NO_WRAP)
        bridge.handleRawMessage(
            """{"id":6,"op":"transferOut","deviceId":1,"deviceKey":"${dev.deviceKey}","endpointNumber":2,"data":"$outPayload"}""",
            "https://flash.android.com",
            true,
            send,
        )
        val bulkOut = awaitReply(replies, 6)["result"]!!.jsonObject
        assertEquals(4, bulkOut["bytesWritten"]?.jsonPrimitive?.int)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), handle.lastBulkOut)

        bridge.handleRawMessage(
            """{"id":7,"op":"transferIn","deviceId":1,"deviceKey":"${dev.deviceKey}","endpointNumber":1,"length":8}""",
            "https://flash.android.com",
            true,
            send,
        )
        val bulkIn = awaitReply(replies, 7)["result"]!!.jsonObject
        assertContentEquals(byteArrayOf(0x41, 0x44, 0x42), Base64.decode(bulkIn["data"]!!.jsonPrimitive.content, Base64.DEFAULT))

        bridge.handleRawMessage(
            """{"id":8,"op":"clearHalt","deviceId":1,"deviceKey":"${dev.deviceKey}","direction":"in","endpointNumber":1}""",
            "https://flash.android.com",
            true,
            send,
        )
        awaitReply(replies, 8)
        assertEquals(0x02, handle.lastControlRequestType)
        assertEquals(0x01, handle.lastControlRequest)
        assertEquals(0x81, handle.lastControlIndex)

        // Navigating to a new origin must release claimed interfaces and close the USB handle.
        bridge.onNavigationStarted(null, "https://another.example/")
        assertTrue(handle.closed)
        assertTrue(0 in handle.releasedInterfaces)
        assertTrue(bridge.openDeviceIds().isEmpty())

        // Re-open on original origin, then verify disconnect event + close on dispose.
        bridge.handleRawMessage("""{"id":9,"op":"open","deviceId":1,"deviceKey":"${dev.deviceKey}"}""", "https://flash.android.com", true, send)
        awaitReply(replies, 9)
        val handle2 = backend.handles[1]!!
        assertFalse(handle2.closed)
        bridge.notifyDeviceDetachedForTest(dev)
        assertTrue(handle2.closed)
        assertTrue(replies.any { it["type"]?.jsonPrimitive?.content == "event" && it["event"]?.jsonPrimitive?.content == "disconnect" })

        bridge.notifyDeviceAttachedForTest(dev)
        assertTrue(replies.any { it["type"]?.jsonPrimitive?.content == "event" && it["event"]?.jsonPrimitive?.content == "connect" })
    }

    @Test
    fun `clearSiteData and clearAllSiteData wipe persisted WebUSB grants`() {
        val db = Room.inMemoryDatabaseBuilder(context, WebDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val stores = TestStores(db)
        val vm = WebViewModel(stores, context, windowId = "usb-clear", incognito = false)
        try {
            vm.webUsbPermissionStore.clearAll()
            vm.webUsbPermissionStore.grant("https://flash.android.com", "k1", isPrivate = false)
            vm.webUsbPermissionStore.grant("https://esp.example", "k2", isPrivate = false)

            vm.clearSiteData("https://flash.android.com")
            runBlocking {
                repeat(100) {
                    shadowOf(Looper.getMainLooper()).idle()
                    if (!vm.webUsbPermissionStore.isGranted("https://flash.android.com", "k1", isPrivate = false)) {
                        return@runBlocking
                    }
                    delay(10)
                }
            }
            assertFalse(vm.webUsbPermissionStore.isGranted("https://flash.android.com", "k1", isPrivate = false))
            assertTrue(vm.webUsbPermissionStore.isGranted("https://esp.example", "k2", isPrivate = false))

            vm.clearAllSiteData()
            runBlocking {
                repeat(100) {
                    shadowOf(Looper.getMainLooper()).idle()
                    if (!vm.webUsbPermissionStore.isGranted("https://esp.example", "k2", isPrivate = false)) {
                        return@runBlocking
                    }
                    delay(10)
                }
            }
            assertFalse(vm.webUsbPermissionStore.isGranted("https://esp.example", "k2", isPrivate = false))
        } finally {
            val m = androidx.lifecycle.ViewModel::class.java.getDeclaredMethod("onCleared")
            m.isAccessible = true
            runCatching { m.invoke(vm) }
            db.close()
        }
    }

    @Test
    fun `picker sheet displays devices and empty state and handles selection and cancel`() {
        val dev = sampleDevice()
        var selected: WebUsbDeviceInfo? = null
        var cancelled = false
        rule.setContent {
            WebUsbDevicePickerSheetContent(
                origin = "https://flash.android.com",
                host = "flash.android.com",
                devices = listOf(dev),
                onSelect = { selected = it },
                onCancel = { cancelled = true },
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Pixel 9").assertIsDisplayed()
        rule.onNodeWithText("Google • 18D1:4EE7").assertIsDisplayed()
        rule.onNodeWithText("Pixel 9").performClick()
        assertEquals(dev, selected)
        rule.onNodeWithText("Cancel").performClick()
        assertTrue(cancelled)
    }
}
