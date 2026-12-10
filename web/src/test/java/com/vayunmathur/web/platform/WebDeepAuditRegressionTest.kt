package com.vayunmathur.web.platform

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.GeolocationPermissions
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.web.data.Bookmark
import com.vayunmathur.web.data.BookmarkFolder
import com.vayunmathur.web.data.WebDatabase
import com.vayunmathur.web.domain.HostKind
import com.vayunmathur.web.domain.LocalNetwork
import com.vayunmathur.web.domain.ShieldLevel
import com.vayunmathur.web.domain.ShieldsSettings
import com.vayunmathur.web.platform.shields.FarblingConfig
import com.vayunmathur.web.platform.shields.ShieldsInjection
import com.vayunmathur.web.ui.BookmarksScreen
import com.vayunmathur.web.ui.WebViewClientDeps
import com.vayunmathur.web.ui.applyWebViewSettings
import com.vayunmathur.web.ui.createBrowserWebChromeClient
import com.vayunmathur.web.ui.createBrowserWebViewClient
import com.vayunmathur.web.ui.webViewSettingsSpec
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class WebDeepAuditRegressionTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, WebDatabase::class.java)
        .allowMainThreadQueries().build()
    private val stores = TestStores(db)
    private val createdVms = mutableListOf<WebViewModel>()
    private val json = Json { ignoreUnknownKeys = true }

    @AfterTest fun cleanup() {
        val m = androidx.lifecycle.ViewModel::class.java.getDeclaredMethod("onCleared")
        m.isAccessible = true
        createdVms.forEach {
            runCatching { it.scope.cancel() }
            runCatching { m.invoke(it) }
        }
        var remaining = 50
        while (remaining-- > 0) {
            shadowOf(Looper.getMainLooper()).idle()
            if (createdVms.all { it.scope.coroutineContext[Job]?.isCompleted != false }) break
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
        createdVms.clear()
        context.getSharedPreferences("web_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        db.close()
    }

    private fun await(description: String, condition: () -> Boolean) {
        runBlocking {
            repeat(300) {
                shadowOf(Looper.getMainLooper()).idle()
                if (condition()) return@runBlocking
                delay(10)
            }
            assertTrue(condition(), "timed out: $description")
        }
    }

    private fun request(
        url: String,
        mainFrame: Boolean = true,
        gesture: Boolean = true,
    ): WebResourceRequest = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame(): Boolean = mainFrame
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = gesture
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    private fun launcher() = object : androidx.activity.result.ActivityResultLauncher<Array<String>>() {
        override fun launch(input: Array<String>, options: androidx.core.app.ActivityOptionsCompat?) {}
        override fun unregister() {}
        override val contract: androidx.activity.result.contract.ActivityResultContract<Array<String>, *> =
            androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    }

    @Test fun hexIpAndBackslashAuthorityNeverBypassLanPolicy() {
        assertEquals(HostKind.PUBLIC, LocalNetwork.classify("0x08080808"))
        assertEquals(HostKind.PUBLIC, LocalNetwork.classify("0X5db8d822"))
        assertEquals("evil.com", LocalNetwork.hostOf("http://evil.com\\@127.0.0.1/"))
        assertEquals(HostKind.NEEDS_DNS, LocalNetwork.classify(LocalNetwork.hostOf("http://evil.com\\@127.0.0.1/")))
        assertEquals(HostKind.LAN, LocalNetwork.classify("LOCALHOST"))
        assertEquals(HostKind.LAN, LocalNetwork.classify("NAS.LOCAL"))
    }

    @Test fun adultSitesFilterBlocksTrailingFqdnDot() {
        assertTrue(AdultSites.blocks(context, "pornhub.com."))
        assertTrue(AdultSites.blocks(context, "WWW.PORNHUB.COM."))
        assertFalse(AdultSites.blocks(context, "."))
    }

    @Test fun downloadFileNameSanitizerBlocksTraversalAndNormalizesOrigin() {
        assertEquals("evil.apk", BrowserUtils.sanitizeDownloadFileName("../../evil.apk"))
        assertEquals("payload.bin", BrowserUtils.sanitizeDownloadFileName("a\\b\\payload.bin"))
        assertEquals("download", BrowserUtils.sanitizeDownloadFileName(".."))
        assertEquals("download", BrowserUtils.sanitizeDownloadFileName("..."))
        assertEquals("hidden", BrowserUtils.sanitizeDownloadFileName(".hidden"))
        assertEquals("a_b.txt", BrowserUtils.sanitizeDownloadFileName("a..b.txt"))
        assertEquals("https://example.com:8443", BrowserUtils.originFromUrl("HTTPS://Example.COM:8443/path"))
    }

    @Test fun shouldOverrideUrlLoadingBlocksFileContentSubframeAndUnhandledIntent() {
        val v = WebViewModel(stores, context, windowId = "audit-nav", incognito = false)
        createdVms += v
        await("initial tab") { v.tabs.isNotEmpty() }
        val tabId = v.activeTabId!!
        val noAppCtx = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                throw android.content.ActivityNotFoundException("no app")
            }
        }
        val client = createBrowserWebViewClient(noAppCtx, tabId, v, isPrivateTab = false)
        val view = WebView(context)

        assertTrue(client.shouldOverrideUrlLoading(view, request("file:///etc/hosts")))
        assertTrue(client.shouldOverrideUrlLoading(view, request("FILE:///etc/hosts")))
        assertTrue(client.shouldOverrideUrlLoading(view, request("content://com.example/secret")))
        assertTrue(client.shouldOverrideUrlLoading(view, request("tel:12345", mainFrame = false)))
        assertTrue(
            client.shouldOverrideUrlLoading(
                view,
                request("intent://x/#Intent;package=com.missing.app;end"),
            ),
        )
        assertFalse(client.shouldOverrideUrlLoading(view, request("JAVASCRIPT:void(0)")))
    }

    @Test fun privateTabSettingsEnforceNoCacheNoThirdPartyCookiesAndHttpsOnly() {
        val v = WebViewModel(stores, context, windowId = "audit-priv-settings", incognito = false)
        createdVms += v
        await("initial tab") { v.tabs.isNotEmpty() }
        v.updateCacheMode(CacheMode.CACHE_ELSE_NETWORK)
        v.updateBlockThirdParty(false)
        v.updateShields(ShieldsSettings(level = ShieldLevel.STANDARD, httpsUpgrade = false))

        val privateSpec = webViewSettingsSpec(v, isPrivateTab = true)
        assertEquals(WebSettings.LOAD_NO_CACHE, privateSpec.cacheMode)
        assertTrue(privateSpec.blockThirdPartyCookies)
        assertTrue(privateSpec.httpsOnly)

        val wv = WebView(context)
        applyWebViewSettings(wv, v, isPrivateTab = true)
        assertEquals(WebSettings.LOAD_NO_CACHE, wv.settings.cacheMode)
        assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, wv.settings.mixedContentMode)
    }

    @Test fun incognitoPermissionsAndHistoryNeverWriteToDatabase() {
        val v = WebViewModel(stores, context, windowId = "audit-incog-perm", incognito = true)
        createdVms += v
        await("initial tab") { v.tabs.isNotEmpty() }

        var permDenied = false
        v.requestWebPermission("https://secret.example", listOf(SitePermissionType.CAMERA), {}, { permDenied = true })
        assertTrue(permDenied)

        var geoDenied = false
        v.requestGeolocation("https://secret.example", {}, { geoDenied = true })
        assertTrue(geoDenied)

        v.recordHistoryVisit("https://secret.example/page", "Secret", isPrivateTab = false)
        v.recordHistoryVisit("javascript:alert(1)", "XSS", isPrivateTab = false)
        runBlocking { delay(100) }
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(runBlocking { stores.permissions.byOrigin("https://secret.example") })
        assertTrue(v.history.value.isEmpty())
    }

    @Test fun restoredNativeSearchTabShowsQueryAndMapsAreSnapshotState() {
        val searchUrl = nativeSearchUrl("kotlin coroutines")
        val saved = listOf(BrowserTab(id = "s1", url = searchUrl, title = "Search"))
        context.getSharedPreferences("web_prefs", Context.MODE_PRIVATE).edit()
            .putString("web_saved_tabs_audit-search-restore", json.encodeToString(saved))
            .putString("web_active_tab_id_audit-search-restore", "s1")
            .commit()

        val v = WebViewModel(stores, context, windowId = "audit-search-restore", incognito = false)
        createdVms += v
        await("restored search tab") { v.restoreCompleted && v.activeTabId == "s1" }

        assertEquals("kotlin coroutines", v.omniboxText)
        val stateMaps: List<Any> = listOf(v.tabProgress, v.tabCanGoBack, v.tabCanGoForward, v.tabTitles, v.tabCurrentUrl)
        assertTrue(stateMaps.all { it is SnapshotStateMap<*, *> })
    }

    @Test fun closeTabDropsPendingBlockedPublishAndNormalizesShieldHosts() {
        val v = WebViewModel(stores, context, windowId = "audit-shields", incognito = false)
        createdVms += v
        await("initial tab") { v.tabs.isNotEmpty() }
        val tabId = v.activeTabId!!

        v.onRequestBlocked(tabId)
        v.closeTab(tabId)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(v.blockedCounts.containsKey(tabId))
        assertFalse(v.blockedPublishPending.containsKey(tabId))

        v.updateSiteShields("Example.COM", ShieldsSettings(level = ShieldLevel.OFF))
        assertEquals(ShieldLevel.OFF, v.shieldsFor("example.com").level)
        assertEquals(ShieldLevel.OFF, v.shieldsFor("EXAMPLE.COM").level)
        val cfg = FarblingConfig.of(ShieldsSettings.AGGRESSIVE_DEFAULTS, mapOf("Example.COM" to ShieldsSettings(level = ShieldLevel.OFF)))
        assertTrue(cfg.overrides.containsKey("example.com"))
        val js = ShieldsInjection.farbling(context, cfg, 1234)
        assertTrue(js.contains("hasOwnProperty.call(cfg.overrides,host)"))
    }

    @Test fun popupHandoffRejectsJavascriptAndBlocksNetworkRequests() {
        val v = WebViewModel(stores, context, windowId = "audit-popup", incognito = false)
        createdVms += v
        await("initial tab") { v.tabs.isNotEmpty() }
        val opened = mutableListOf<String>()
        val deps = WebViewClientDeps(context, launcher()) { _, _, _ -> }
        val chrome = createBrowserWebChromeClient(v.activeTabId!!, v, false, deps, onRequestNewTab = { opened += it })
        val host = WebView(context)
        val transport = host.WebViewTransport()
        val msg = Message.obtain(Handler(Looper.getMainLooper())).apply { obj = transport }

        assertTrue(chrome.onCreateWindow(host, false, true, msg))
        val popup = transport.webView!!
        val client = shadowOf(popup).webViewClient
        assertNotNull(client.shouldInterceptRequest(popup, request("http://public.example/tracker")))
        assertTrue(client.shouldOverrideUrlLoading(popup, request("javascript:alert(1)")))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(opened.isEmpty(), "javascript: popup must never open a tab")
        assertTrue(shadowOf(popup).wasDestroyCalled())
    }

    @Test fun pwaOnCreateWindowForwardsWebUrlAndDestroysPopup() {
        rule.setContent { PwaBrowser(initialUrl = "https://pwa.example/app", title = "PWA") }
        rule.waitForIdle()
        var webView: WebView? = null
        fun walk(v: android.view.View) {
            if (v is WebView) { webView = v; return }
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(rule.activity.window.decorView)
        val hostWebView = assertNotNull(webView)
        val chrome = shadowOf(hostWebView).webChromeClient!!
        val transport = hostWebView.WebViewTransport()
        val msg = Message.obtain(Handler(Looper.getMainLooper())).apply { obj = transport }

        assertTrue(chrome.onCreateWindow(hostWebView, false, true, msg))
        val popup = transport.webView!!
        val client = shadowOf(popup).webViewClient
        assertTrue(client.shouldOverrideUrlLoading(popup, request("https://pwa.example/target")))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("https://pwa.example/target", shadowOf(hostWebView).lastLoadedUrl)
        assertTrue(shadowOf(popup).wasDestroyCalled())
    }

    @Test fun geolocationDelegatesToSystemLocationWithoutPrematureDeny() {
        val v = WebViewModel(stores, context, windowId = "audit-geo", incognito = false)
        createdVms += v
        await("initial tab") { v.tabs.isNotEmpty() }
        runBlocking { stores.permissions.upsert(com.vayunmathur.web.data.SitePermission(origin = "https://geo.example", locationAllowed = true)) }

        var capturedCallback: GeolocationPermissions.Callback? = null
        val deps = WebViewClientDeps(
            context = context,
            locationPermissionLauncher = launcher(),
            requestSystemLocation = { _, cb -> capturedCallback = cb },
            requestSystemPermission = { _, _, _ -> },
        )
        val chrome = createBrowserWebChromeClient(v.activeTabId!!, v, false, deps, onRequestNewTab = {})
        var invoked = false
        chrome.onGeolocationPermissionsShowPrompt("https://geo.example") { _, _, _ -> invoked = true }
        await("system location requested") { capturedCallback != null }
        assertFalse(invoked, "geolocation callback must stay pending until OS location permission resolves")
    }

    @Test fun pwaProbeJsonHandlesTrailingEscapedBackslashAndNestedKeyStrings() {
        val raw = """{"title":"foo\\","origin":"https://real.example"}"""
        val escaped = "\"" + raw.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val info = PwaHelper.parseProbeJson(escaped)
        assertNotNull(info)
        assertEquals("foo\\", info.name)
        assertEquals("https://real.example", info.origin)

        val spoofed = """{"title":"\"origin\":\"https://evil.example\"","origin":"https://real.example"}"""
        val info2 = PwaHelper.parseProbeJson(spoofed)
        assertNotNull(info2)
        assertEquals("https://real.example", info2.origin)
    }

    @Test fun bookmarksScreenAllowsDeletingSelectedFolder() {
        var deleted: BookmarkFolder? = null
        val folder = BookmarkFolder(id = 7, name = "Work")
        rule.setContent {
            BookmarksScreen(
                bookmarks = listOf(Bookmark(id = 1, url = "https://example.com", title = "Example", folderId = 7)),
                folders = listOf(folder),
                onRequestDeleteFolder = { deleted = it },
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Work").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Work").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete folder").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(folder, deleted)
    }

    @Test fun farbleJsClonesCanvasInsteadOfMutatingInPlace() {
        val source = context.assets.open("shields/farble.js").bufferedReader().use { it.readText() }
        assertTrue(source.contains("farbleCanvasClone"))
        assertTrue(source.contains("origGetImageData.call(cloneCtx"))
        assertFalse(source.contains("ctx.putImageData(image, 0, 0)"))
    }
}
