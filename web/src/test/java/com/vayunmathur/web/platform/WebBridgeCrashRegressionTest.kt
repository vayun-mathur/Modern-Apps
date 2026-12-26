package com.vayunmathur.web.platform

import android.content.Context
import android.graphics.Bitmap
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.web.data.FaviconStore
import com.vayunmathur.web.data.StorageInfo
import com.vayunmathur.web.data.WebDatabase
import com.vayunmathur.web.data.WebStorageStore
import com.vayunmathur.web.domain.WebBluetoothDeviceInfo
import com.vayunmathur.web.domain.WebMidiPortInfo
import com.vayunmathur.web.domain.WebUsbDeviceInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WebBridgeCrashRegressionTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private class MemoryHardwareStorage : WebHardwareGrantStorage {
        var map: Map<String, Map<String, Set<String>>> = emptyMap()
        override fun read() = map
        override fun write(grants: Map<String, Map<String, Set<String>>>) {
            map = grants
        }
    }

    private class MemoryUsbStorage : WebUsbGrantStorage {
        var map: Map<String, Set<String>> = emptyMap()
        override fun read() = map
        override fun write(grants: Map<String, Set<String>>) {
            map = grants
        }
    }

    @Test
    fun `all 7 Web API JS scripts guard window top and never postMessage op init at DOCUMENT_START`() {
        val scripts = mapOf(
            "WebUsbJs" to WebUsbJs.SCRIPT,
            "WebSerialJs" to WebSerialJs.SCRIPT,
            "WebHidJs" to WebHidJs.SCRIPT,
            "WebBluetoothJs" to WebBluetoothJs.SCRIPT,
            "WebNfcJs" to WebNfcJs.SCRIPT,
            "WebMidiJs" to WebMidiJs.SCRIPT,
            "WebPlatformJs" to WebPlatformJs.SCRIPT,
        )

        for ((name, script) in scripts) {
            val lines = script.lines()
            assertTrue(
                lines.take(5).any { it.contains("if (window !== window.top) return;") },
                "$name must guard main-frame execution with `if (window !== window.top) return;`",
            )
            // No top-level postMessage at IIFE scope (2-space indent inside `(function() { ... })();`).
            val topLevelPostMessages = lines.filter { line ->
                line.startsWith("  ") && !line.startsWith("    ") && line.contains("postMessage(")
            }
            assertTrue(
                topLevelPostMessages.isEmpty(),
                "$name must never call postMessage synchronously at top-level DOCUMENT_START: $topLevelPostMessages",
            )
            // Any lazy init must be deferred via setTimeout/DOMContentLoaded, never immediately before `})();`.
            val tail = lines.takeLast(5).joinToString("\n")
            assertFalse(
                tail.contains("postMessage("),
                "$name must not end with a top-level postMessage call",
            )
        }
    }

    @Test
    fun `WebPlatformBridge drops delayed init Room reply after same-origin navigation`() = runBlocking {
        val gate = CompletableDeferred<Boolean?>()
        val slowStore = object : WebNotificationPermissionStore {
            override suspend fun getDecision(origin: String): Boolean? = gate.await()
            override suspend fun setDecision(origin: String, allowed: Boolean) {}
        }
        val bridge = WebPlatformBridge(
            context = context,
            isPrivate = false,
            permissionStore = WebHardwarePermissionStore(MemoryHardwareStorage()),
            notificationStore = slowStore,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )
        val replies = CopyOnWriteArrayList<String>()

        bridge.handleRawMessage("""{"id":0,"op":"init"}""", "https://github.com", true) { replies += it }
        // Same-origin navigation commits a new document while Room IO is still in flight.
        bridge.onNavigationStarted(null, "https://github.com/org/repo")
        gate.complete(true)

        assertTrue(replies.isEmpty(), "Stale init reply must be dropped after same-origin navigation, got $replies")
        bridge.dispose()
    }

    @Test
    fun `same-origin navigation clears eventSender and drops in-flight replies across all 7 bridges`() = runBlocking {
        val sameOrigin = "https://github.com"
        val sameOriginNext = "https://github.com/pulls"

        // 1. WebUsbBridge: in-flight picker cancelled on same-origin nav must NOT reply, and detach event must NOT fire.
        val usbDev = WebUsbDeviceInfo(
            deviceKey = "6353:20199:s:SER",
            deviceId = 1,
            deviceName = "/dev/bus/usb/001/001",
            vendorId = 0x18D1,
            productId = 0x4EE7,
        )
        val usbStore = WebUsbPermissionStore(MemoryUsbStorage()).apply {
            grant(sameOrigin, usbDev.deviceKey, isPrivate = false)
        }
        val usbBackend = object : WebUsbBackend {
            override fun listDevices() = listOf(usbDev)
            override fun findDevice(deviceId: Int) = usbDev.takeIf { it.deviceId == deviceId }
            override fun hasPermission(deviceId: Int) = true
            override fun openDevice(deviceId: Int): WebUsbDeviceHandle? = null
        }
        val usbReplies = CopyOnWriteArrayList<String>()
        val usbBridge = WebUsbBridge(
            context = context,
            isPrivate = false,
            permissionStore = usbStore,
            backend = usbBackend,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )
        usbBridge.handleRawMessage("""{"id":1,"op":"requestDevice","filters":[]}""", sameOrigin, true) { usbReplies += it }
        usbBridge.onNavigationStarted(null, sameOriginNext)
        usbBridge.notifyDeviceAttachedForTest(usbDev)
        usbBridge.notifyDeviceDetachedForTest(usbDev)
        assertTrue(usbReplies.isEmpty(), "WebUsbBridge leaked reply/event across same-origin nav: $usbReplies")
        usbBridge.dispose()

        // 2. WebSerialBridge
        val serialReplies = CopyOnWriteArrayList<String>()
        val serialBridge = WebSerialBridge(
            context = context,
            isPrivate = false,
            permissionStore = WebHardwarePermissionStore(MemoryHardwareStorage()),
            backend = usbBackend,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )
        serialBridge.handleRawMessage("""{"id":1,"op":"requestPort","filters":[]}""", sameOrigin, true) { serialReplies += it }
        serialBridge.onNavigationStarted(null, sameOriginNext)
        assertTrue(serialReplies.isEmpty(), "WebSerialBridge leaked reply across same-origin nav: $serialReplies")
        serialBridge.dispose()

        // 3. WebHidBridge
        val hidReplies = CopyOnWriteArrayList<String>()
        val hidBridge = WebHidBridge(
            context = context,
            isPrivate = false,
            permissionStore = WebHardwarePermissionStore(MemoryHardwareStorage()),
            backend = usbBackend,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )
        hidBridge.handleRawMessage("""{"id":1,"op":"requestDevice","filters":[]}""", sameOrigin, true) { hidReplies += it }
        hidBridge.onNavigationStarted(null, sameOriginNext)
        assertTrue(hidReplies.isEmpty(), "WebHidBridge leaked reply across same-origin nav: $hidReplies")
        hidBridge.dispose()

        // 4. WebBluetoothBridge
        val bleReplies = CopyOnWriteArrayList<String>()
        val bleGate = CompletableDeferred<Boolean>()
        val bleBackend = object : WebBluetoothBackend {
            override fun isAvailable() = true
            override fun hasScanAndConnectPermissions() = false
            override fun startScan(onResult: (WebBluetoothDeviceInfo) -> Unit): () -> Unit = {}
            override suspend fun connectGatt(
                deviceId: String,
                onDisconnected: () -> Unit,
                onCharacteristicChanged: (String, String, ByteArray) -> Unit,
            ): WebBluetoothGattHandle = error("unused")
        }
        val bleBridge = WebBluetoothBridge(
            context = context,
            isPrivate = false,
            permissionStore = WebHardwarePermissionStore(MemoryHardwareStorage()),
            backend = bleBackend,
            requestBluetoothPermissions = { bleGate.await() },
            mainDispatcher = Dispatchers.Unconfined,
        )
        bleBridge.handleRawMessage(
            """{"id":1,"op":"requestDevice","acceptAllDevices":true}""",
            sameOrigin,
            true,
        ) { bleReplies += it }
        bleBridge.onNavigationStarted(null, sameOriginNext)
        bleGate.complete(false)
        assertTrue(bleReplies.isEmpty(), "WebBluetoothBridge leaked reply across same-origin nav: $bleReplies")
        bleBridge.dispose()

        // 5. WebNfcBridge
        val nfcReplies = CopyOnWriteArrayList<String>()
        val nfcBackend = object : WebNfcBackend {
            override fun isAvailable() = true
            override fun enableReaderMode(onTagDiscovered: (WebNfcDiscoveredTag) -> Unit) = true
            override fun disableReaderMode() {}
        }
        val nfcBridge = WebNfcBridge(
            context = context,
            isPrivate = false,
            permissionStore = WebHardwarePermissionStore(MemoryHardwareStorage()),
            backend = nfcBackend,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )
        nfcBridge.handleRawMessage("""{"id":1,"op":"scan"}""", sameOrigin, true) { nfcReplies += it }
        nfcBridge.onNavigationStarted(null, sameOriginNext)
        assertTrue(nfcReplies.isEmpty(), "WebNfcBridge leaked reply across same-origin nav: $nfcReplies")
        nfcBridge.dispose()

        // 6. WebMidiBridge
        val midiReplies = CopyOnWriteArrayList<String>()
        var portChangeCb: ((WebMidiPortInfo) -> Unit)? = null
        val midiBackend = object : WebMidiBackend {
            override fun isAvailable() = true
            override fun listPorts() = emptyList<WebMidiPortInfo>()
            override fun registerDeviceListener(onPortChanged: (WebMidiPortInfo) -> Unit): () -> Unit {
                portChangeCb = onPortChanged
                return {}
            }
            override suspend fun openPort(portId: String, onMessage: (ByteArray) -> Unit): WebMidiPortInfo = error("unused")
            override fun closePort(portId: String) {}
            override fun send(portId: String, data: ByteArray, timestampMs: Double) {}
            override fun closeAll() {}
        }
        val midiBridge = WebMidiBridge(
            context = context,
            isPrivate = false,
            permissionStore = WebHardwarePermissionStore(MemoryHardwareStorage()),
            backend = midiBackend,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )
        midiBridge.handleRawMessage("""{"id":1,"op":"requestMIDIAccess","sysex":false}""", sameOrigin, true) { midiReplies += it }
        midiBridge.onNavigationStarted(null, sameOriginNext)
        portChangeCb?.invoke(WebMidiPortInfo(id = "input:1:0", name = "Synth", type = "input"))
        assertTrue(midiReplies.isEmpty(), "WebMidiBridge leaked reply/event across same-origin nav: $midiReplies")
        midiBridge.dispose()

        // 7. WebPlatformBridge: wake lock auto-release during same-origin nav must NOT post to old document.
        val platformReplies = CopyOnWriteArrayList<String>()
        val wakeLocks = WebWakeLockManager {}
        val platformBridge = WebPlatformBridge(
            context = context,
            isPrivate = false,
            permissionStore = WebHardwarePermissionStore(MemoryHardwareStorage()),
            wakeLockManager = wakeLocks,
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )
        platformBridge.handleRawMessage("""{"id":1,"op":"wakeLockRequest"}""", sameOrigin, true) { platformReplies += it }
        assertEquals(1, platformReplies.size)
        platformReplies.clear()
        platformBridge.onNavigationStarted(null, sameOriginNext)
        assertEquals(0, wakeLocks.activeCount())
        assertTrue(platformReplies.isEmpty(), "WebPlatformBridge leaked wakeLockReleased across same-origin nav: $platformReplies")
        platformBridge.dispose()
    }

    @Test
    fun `FaviconStore concurrent writes for the same host do not collide on temp files`() {
        val dir = File(context.cacheDir, "favicon-race-test").apply {
            deleteRecursively()
            mkdirs()
        }
        val target = File(dir, "github.webp")
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val threads = 8
        val iterationsPerThread = 15
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threads)
        val failures = CopyOnWriteArrayList<Throwable>()
        val pool = Executors.newFixedThreadPool(threads)

        try {
            repeat(threads) {
                pool.execute {
                    try {
                        startGate.await(5, TimeUnit.SECONDS)
                        repeat(iterationsPerThread) {
                            FaviconStore.writeBitmapAtomically(target, bitmap)
                        }
                    } catch (t: Throwable) {
                        failures += t
                    } finally {
                        doneGate.countDown()
                    }
                }
            }
            startGate.countDown()
            assertTrue(doneGate.await(30, TimeUnit.SECONDS), "Concurrent favicon writes timed out")
            assertTrue(failures.isEmpty(), "Concurrent favicon writes threw: $failures")
            assertTrue(target.exists() && target.length() > 0L)
            val leftovers = dir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
            assertTrue(leftovers.isEmpty(), "Orphan .tmp files remained: $leftovers")
        } finally {
            pool.shutdownNow()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `StorageInfoDao upsert replaces existing row cleanly without constraint failures`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, WebDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val store = WebStorageStore(db.storageInfoDao())
            val firstId = store.upsert(
                StorageInfo(
                    origin = "https://github.com",
                    host = "github.com",
                    cookieCount = 2,
                    lastSeen = 1_700_000_000_000L,
                ),
            )
            val existing = assertNotNull(store.byOrigin("https://github.com"))
            assertEquals(firstId, existing.id)

            store.upsert(existing.copy(cookieCount = 5, lastSeen = 1_700_000_001_000L))
            val updated = assertNotNull(store.byOrigin("https://github.com"))
            assertEquals(firstId, updated.id)
            assertEquals(5, updated.cookieCount)
            assertEquals(1_700_000_001_000L, updated.lastSeen)
        } finally {
            db.close()
        }
    }
}
