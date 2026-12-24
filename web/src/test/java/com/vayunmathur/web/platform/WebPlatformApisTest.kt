package com.vayunmathur.web.platform

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.vayunmathur.web.ui.WebApiConsentSheetContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WebPlatformApisTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `WebWakeLockManager ref-counts locks and auto-releases per owner on pause or navigation`() {
        val flagTransitions = mutableListOf<Boolean>()
        val manager = WebWakeLockManager { keepOn -> flagTransitions += keepOn }
        val releasedIds = mutableListOf<Int>()

        val id1 = manager.acquire("tab-a") { releasedIds += it }
        val id2 = manager.acquire("tab-a") { releasedIds += it }
        val id3 = manager.acquire("tab-b") { releasedIds += it }

        assertEquals(listOf(true), flagTransitions)
        assertEquals(3, manager.activeCount())

        assertTrue(manager.release(id1))
        assertEquals(listOf(true), flagTransitions) // id2 and id3 still held
        assertEquals(listOf(id1), releasedIds)

        manager.releaseAllForOwner("tab-a")
        assertEquals(1, manager.activeCount())
        assertEquals(listOf(true), flagTransitions) // id3 still held
        assertTrue(id2 in releasedIds)

        manager.releaseAllForOwner("tab-b")
        assertEquals(0, manager.activeCount())
        assertEquals(listOf(true, false), flagTransitions)
        assertTrue(id3 in releasedIds)
    }

    @Test
    fun `WebShareHelper validates share data and builds text and multi-file FileProvider intents`() {
        val launched = mutableListOf<Intent>()
        val helper = WebShareHelper(
            context = context,
            uriResolver = { _, file -> Uri.parse("content://com.vayunmathur.web.fileprovider/web_share/${file.name}") },
            intentLauncher = { _, chooser -> launched += chooser },
        )

        assertFalse(helper.canShare(WebShareRequest()))
        assertFalse(helper.canShare(WebShareRequest(url = "javascript:alert(1)")))
        assertTrue(helper.canShare(WebShareRequest(title = "Hello", text = "World", url = "https://example.com")))

        val textIntent = helper.share(WebShareRequest(title = "Doc", text = "Body", url = "https://example.com"))
        assertEquals(Intent.ACTION_SEND, textIntent.action)
        assertEquals("text/plain", textIntent.type)
        assertEquals("Doc", textIntent.getStringExtra(Intent.EXTRA_SUBJECT))
        assertEquals("Body\nhttps://example.com", textIntent.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals(1, launched.size)

        val b64 = Base64.encodeToString("hello file".toByteArray(), Base64.NO_WRAP)
        val multiIntent = helper.buildShareIntent(
            WebShareRequest(
                files = listOf(
                    WebShareFilePayload(name = "../a.txt", type = "text/plain", dataBase64 = b64),
                    WebShareFilePayload(name = "b.txt", type = "text/plain", dataBase64 = b64),
                ),
            ),
        )
        assertEquals(Intent.ACTION_SEND_MULTIPLE, multiIntent.action)
        assertEquals("text/plain", multiIntent.type)
        assertTrue((multiIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
    }

    @Test
    fun `FileSystemAccessBridge reads, writes, truncates, and enforces origin isolation`() = runBlocking {
        val tempFile = File(context.cacheDir, "fsa-unit-test.txt").apply { writeText("initial") }
        val fileUri = Uri.fromFile(tempFile)
        val fakeSaf = object : WebSafLauncher {
            override suspend fun openFiles(request: FilePickerRequest) = listOf(fileUri)
            override suspend fun createFile(suggestedName: String, mimeType: String) = fileUri
            override suspend fun openDirectory(): Uri? = null
        }
        val fsa = FileSystemAccessBridge(context, fakeSaf)
        val handles = fsa.showOpenFilePicker("https://editor.example.com", FsOpenPickerOptions())
        val h = handles.single()
        assertEquals("file", h.kind)

        val snap = fsa.getFile("https://editor.example.com", h.handleId)
        assertEquals("initial", String(Base64.decode(snap.dataBase64, Base64.DEFAULT)))

        // Cross-origin access must be rejected
        var crossOriginFailed = false
        try {
            fsa.getFile("https://evil.example.com", h.handleId)
        } catch (e: WebUsbException) {
            crossOriginFailed = e.domName == "SecurityError"
        }
        assertTrue(crossOriginFailed)

        val stream = fsa.createWritable("https://editor.example.com", h.handleId, keepExistingData = true)
        fsa.seekWritable("https://editor.example.com", stream, 7)
        fsa.writeChunk("https://editor.example.com", stream, "-appended".toByteArray(), position = null)
        fsa.truncateWritable("https://editor.example.com", stream, 11)
        fsa.closeWritable("https://editor.example.com", stream)
        assertEquals("initial-app", tempFile.readText())

        fsa.clearAll()
        assertEquals(0, fsa.handleCount())
        tempFile.delete()
        Unit
    }

    @Test
    fun `WebNotificationsBridge enforces per-origin permission, private deny, tag replace, and badging`() = runBlocking {
        val decisions = mutableMapOf<String, Boolean>()
        val fakeStore = object : WebNotificationPermissionStore {
            override suspend fun getDecision(origin: String) = decisions[origin]
            override suspend fun setDecision(origin: String, allowed: Boolean) {
                decisions[origin] = allowed
            }
        }
        val posted = mutableListOf<Triple<Int, String, String>>()
        val cancelled = mutableListOf<Int>()
        val fakePoster = object : WebNotificationPoster {
            override fun post(
                androidId: Int,
                title: String,
                body: String,
                subText: String,
                silent: Boolean,
                badgeCount: Int?,
                contentIntent: PendingIntent?,
                deleteIntent: PendingIntent?,
            ) {
                posted += Triple(androidId, title, subText)
            }
            override fun cancel(androidId: Int) {
                cancelled += androidId
            }
        }

        // Private tabs always deny without writing to Room
        val privateBridge = WebNotificationsBridge(
            context = context,
            isPrivate = true,
            permissionStore = fakeStore,
            poster = fakePoster,
            ioDispatcher = Dispatchers.Unconfined,
        )
        assertEquals("denied", privateBridge.requestPermission("https://chat.example.com"))
        assertTrue(decisions.isEmpty())

        // Normal tab prompts, persists, posts, replaces by tag, closes, and tracks badges
        var prompt: WebApiConsentPrompt? = null
        val closedEvents = mutableListOf<String>()
        val normalBridge = WebNotificationsBridge(
            context = context,
            isPrivate = false,
            permissionStore = fakeStore,
            poster = fakePoster,
            onConsentPrompt = { prompt = it },
            requestOsNotificationPermission = { true },
            onNotificationEvent = { id, ev -> if (ev == "close") closedEvents += id },
            ioDispatcher = Dispatchers.Unconfined,
        )

        // Pre-authorize via store; grant OS POST_NOTIFICATIONS in Robolectric shadow.
        decisions["https://chat.example.com"] = true
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val permResult = normalBridge.requestPermission("https://chat.example.com")
        assertEquals("granted", permResult)

        normalBridge.setAppBadge("https://chat.example.com", 4)
        assertEquals(4, normalBridge.badgeCountFor("https://chat.example.com"))

        normalBridge.showNotification("https://chat.example.com", "c1", "Msg 1", "Hello", tag = "room-1", silent = false)
        normalBridge.showNotification("https://chat.example.com", "c2", "Msg 2", "Updated", tag = "room-1", silent = false)
        assertEquals(2, posted.size)
        assertEquals(posted[0].first, posted[1].first) // same androidId reused for same tag
        assertEquals("chat.example.com", posted[0].third)

        normalBridge.closeNotification("c2")
        assertEquals(listOf(posted[1].first), cancelled)
        assertEquals(listOf("c2"), closedEvents)

        normalBridge.clearAppBadge("https://chat.example.com")
        assertEquals(0, normalBridge.badgeCountFor("https://chat.example.com"))
        assertEquals(null, prompt)
    }

    @Test
    fun `WebBarcodeDetector decodes QR code offline via ZXing`() {
        val size = 200
        val matrix = QRCodeWriter().encode("https://maproj.org/qr-test", BarcodeFormat.QR_CODE, size, size)
        val pixels = IntArray(size * size) { i ->
            val x = i % size
            val y = i / size
            if (matrix.get(x, y)) Color.BLACK else Color.WHITE
        }
        val detected = WebBarcodeDetector.detectFromArgbPixels(pixels, size, size, listOf("qr_code"))
        assertEquals(1, detected.size)
        assertEquals("https://maproj.org/qr-test", detected.single().rawValue)
        assertEquals("qr_code", detected.single().format)
        assertTrue(detected.single().boundingBox.width > 0.0)
        assertEquals("unknown_fmt", WebBarcodeDetector.findUnsupportedFormat(listOf("qr_code", "unknown_fmt")))
    }

    @Test
    fun `WebPlatformBridge enforces secure contexts, wake lock release on pause, and clipboard consent`() = runBlocking {
        val flagTransitions = mutableListOf<Boolean>()
        val wakeLocks = WebWakeLockManager { flagTransitions += it }
        val store = WebHardwarePermissionStore(
            object : WebHardwareGrantStorage {
                var m: Map<String, Map<String, Set<String>>> = emptyMap()
                override fun read() = m
                override fun write(grants: Map<String, Map<String, Set<String>>>) { m = grants }
            },
        )
        var consent: WebApiConsentPrompt? = null
        val messages = CopyOnWriteArrayList<String>()
        val bridge = WebPlatformBridge(
            context = context,
            isPrivate = false,
            permissionStore = store,
            wakeLockManager = wakeLocks,
            onConsentPrompt = { consent = it },
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )

        // Reject insecure HTTP
        bridge.handleRawMessage("""{"id":1,"op":"wakeLockRequest"}""", "http://example.com", true) { messages += it }
        assertEquals(
            "SecurityError",
            json.parseToJsonElement(messages.last()).jsonObject["error"]!!.jsonObject["name"]!!.jsonPrimitive.content,
        )

        // Acquire wake lock on HTTPS, then pause -> auto-releases and pushes wakeLockReleased
        bridge.handleRawMessage("""{"id":2,"op":"wakeLockRequest"}""", "https://video.example.com", true) { messages += it }
        assertEquals(1, wakeLocks.activeCount())
        bridge.onPause()
        assertEquals(0, wakeLocks.activeCount())
        assertTrue(messages.any { it.contains("\"type\":\"wakeLockReleased\"") })
        assertEquals(listOf(true, false), flagTransitions)

        // Clipboard write + user-consented read
        bridge.handleRawMessage("""{"id":3,"op":"clipboardWriteText","text":"copied-secret"}""", "https://docs.example.com", true) { messages += it }
        val cm = context.getSystemService(ClipboardManager::class.java)!!
        cm.setPrimaryClip(ClipData.newPlainText("test", "copied-secret"))

        bridge.handleRawMessage("""{"id":4,"op":"clipboardReadText"}""", "https://docs.example.com", true) { messages += it }
        val clipPrompt = assertNotNull(consent)
        assertEquals(WebApiConsentKind.CLIPBOARD_READ, clipPrompt.kind)
        clipPrompt.onAllow()
        val readResp = json.parseToJsonElement(messages.last { it.contains("\"id\":4") }).jsonObject["result"]!!.jsonObject
        assertEquals("copied-secret", readResp["text"]!!.jsonPrimitive.content)

        // Contact properties
        bridge.handleRawMessage("""{"id":5,"op":"contactsProperties"}""", "https://docs.example.com", true) { messages += it }
        val props = json.parseToJsonElement(messages.last { it.contains("\"id\":5") }).jsonObject["result"]!!.jsonObject["properties"]!!.jsonArray
        assertEquals(3, props.size)

        bridge.dispose()
    }

    @Test
    fun `notification consent sheet renders and invokes onAllow`() {
        var allowed = false
        rule.setContent {
            WebApiConsentSheetContent(
                kind = WebApiConsentKind.NOTIFICATIONS,
                origin = "https://chat.example.com",
                host = "chat.example.com",
                onAllow = { allowed = true },
                onDeny = {},
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Allow notifications?").assertIsDisplayed()
        rule.onNodeWithText("Allow").performClick()
        assertTrue(allowed)
    }

    @Test
    fun `clipboard read consent sheet renders and invokes onDeny`() {
        var denied = false
        rule.setContent {
            WebApiConsentSheetContent(
                kind = WebApiConsentKind.CLIPBOARD_READ,
                origin = "https://docs.example.com",
                host = "docs.example.com",
                onAllow = {},
                onDeny = { denied = true },
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Allow clipboard access?").assertIsDisplayed()
        rule.onNodeWithText("Block").performClick()
        assertTrue(denied)
    }
}
