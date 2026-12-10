package com.vayunmathur.web.platform

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.web.data.WebDatabase
import com.vayunmathur.web.data.WebSearchNewsItem
import com.vayunmathur.web.data.WebSearchResponse
import com.vayunmathur.web.data.WebSearchTextItem
import com.vayunmathur.web.domain.EffectiveShields
import com.vayunmathur.web.domain.ShieldLevel
import com.vayunmathur.web.domain.ShieldsSettings
import com.vayunmathur.web.platform.shields.CosmeticResources
import com.vayunmathur.web.platform.shields.ShieldsInjection
import com.vayunmathur.web.platform.shields.ShieldsWebViewClient
import com.vayunmathur.web.ui.SearchNewsResults
import com.vayunmathur.web.ui.SearchTextResults
import com.vayunmathur.web.ui.WebViewClientDeps
import com.vayunmathur.web.ui.appendPage
import com.vayunmathur.web.ui.createBrowserWebChromeClient
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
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
class WebSecurityAndLifecycleRegressionTest {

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

    private fun throwingContext(exception: RuntimeException): ContextWrapper =
        object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                throw exception
            }
        }

    private fun recordingContext(): Pair<ContextWrapper, MutableList<Intent>> {
        val started = mutableListOf<Intent>()
        val wrapper = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                started += intent
            }
        }
        return wrapper to started
    }

    private class FakePermissionRequest(
        private val res: Array<String>,
        private val originUri: Uri,
    ) : PermissionRequest() {
        var granted: Array<String>? = null
        var denied = false
        override fun getOrigin(): Uri = originUri
        override fun getResources(): Array<String> = res
        override fun grant(resources: Array<String>) { granted = resources }
        override fun deny() { denied = true }
    }

    private fun launcher() = object : androidx.activity.result.ActivityResultLauncher<Array<String>>() {
        override fun launch(input: Array<String>, options: androidx.core.app.ActivityOptionsCompat?) {}
        override fun unregister() {}
        override val contract: androidx.activity.result.contract.ActivityResultContract<Array<String>, *> =
            androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    }

    private fun request(url: String, mainFrame: Boolean): WebResourceRequest =
        object : WebResourceRequest {
            override fun getUrl(): Uri = Uri.parse(url)
            override fun isForMainFrame(): Boolean = mainFrame
            override fun isRedirect(): Boolean = false
            override fun hasGesture(): Boolean = true
            override fun getMethod(): String = "GET"
            override fun getRequestHeaders(): Map<String, String> = emptyMap()
        }

    // ---- Bug 1: External URI UXSS, file/content blocking, and SecurityException ----

    @Test fun externalIntentRejectsJavascriptAndFileFallbackUrls() {
        val ctx = throwingContext(android.content.ActivityNotFoundException("no app"))
        var fallback: String? = null

        val jsFallback =
            "intent://x/#Intent;package=com.missing.app;S.browser_fallback_url=javascript%3Aalert(1);end"
        assertFalse(openExternalUri(ctx, jsFallback) { fallback = it })
        assertNull(fallback, "javascript: browser_fallback_url must never reach WebView.loadUrl")

        val fileFallback =
            "intent://x/#Intent;package=com.missing.app;S.browser_fallback_url=file%3A%2F%2F%2Fetc%2Fhosts;end"
        assertFalse(openExternalUri(ctx, fileFallback) { fallback = it })
        assertNull(fallback, "file: browser_fallback_url must never reach WebView.loadUrl")
    }

    @Test fun externalIntentBlocksFileAndContentSchemes() {
        val (ctx, started) = recordingContext()
        assertFalse(openExternalUri(ctx, "file:///data/data/com.vayunmathur.web/shared_prefs/web_prefs.xml") {})
        assertFalse(openExternalUri(ctx, "content://com.example.provider/secret") {})
        assertFalse(openExternalUri(ctx, "intent:///secret#Intent;scheme=content;end") {})
        assertTrue(started.isEmpty(), "file:/content: schemes must never call startActivity")
    }

    @Test fun externalIntentHandlesSecurityExceptionAndFallsBackToHttps() {
        val ctx = throwingContext(SecurityException("permission denied"))
        var fallback: String? = null
        val intentUrl =
            "intent://123#Intent;action=android.intent.action.CALL;scheme=tel;" +
                "S.browser_fallback_url=https%3A%2F%2Fsafe.example%2F;end"
        assertTrue(openExternalUri(ctx, intentUrl) { fallback = it })
        assertEquals("https://safe.example/", fallback)
    }

    @Test fun externalIntentStripsUriGrantFlagsAndSetsBrowsable() {
        val (ctx, started) = recordingContext()
        assertTrue(openExternalUri(ctx, "intent://open#Intent;scheme=myapp;end") {})
        val launched = started.single()
        assertTrue(launched.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertNull(launched.component)
        assertNull(launched.selector)
        assertNull(launched.clipData)
        assertEquals(0, launched.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertEquals(0, launched.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    // ---- Bug 2: PermissionRequest over-granting of denied or unlisted resources ----

    @Test fun grantedMediaResourcesFiltersOutUnlistedAndUnapprovedResources() {
        val mixed = arrayOf(
            PermissionRequest.RESOURCE_VIDEO_CAPTURE,
            PermissionRequest.RESOURCE_AUDIO_CAPTURE,
            PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID,
            PermissionRequest.RESOURCE_MIDI_SYSEX,
        )
        assertContentEquals(
            arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE),
            WebPermissions.grantedMediaResources(mixed, allowCamera = true, allowMic = false),
        )
        assertContentEquals(
            arrayOf(
                PermissionRequest.RESOURCE_VIDEO_CAPTURE,
                PermissionRequest.RESOURCE_AUDIO_CAPTURE,
            ),
            WebPermissions.grantedMediaResources(mixed, allowCamera = true, allowMic = true),
        )
        assertContentEquals(
            emptyArray(),
            WebPermissions.grantedMediaResources(
                arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID),
                allowCamera = true,
                allowMic = true,
            ),
        )
    }

    @Test fun pwaPermissionRequestNeverGrantsProtectedMediaAlongsideCamera() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.CAMERA)
        rule.setContent {
            PwaBrowser(initialUrl = "https://pwa.example/app", title = "PWA")
        }
        rule.waitForIdle()
        var webView: WebView? = null
        fun walk(v: android.view.View) {
            if (v is WebView) { webView = v; return }
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(rule.activity.window.decorView)
        val chrome = shadowOf(webView!!).webChromeClient!!
        val req = FakePermissionRequest(
            arrayOf(
                PermissionRequest.RESOURCE_VIDEO_CAPTURE,
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID,
            ),
            Uri.parse("https://pwa.example"),
        )
        chrome.onPermissionRequest(req)
        assertContentEquals(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE), req.granted)
    }

    @Test fun privateTabChromeClientDeniesMediaAndGeolocationUsingIsPrivateFlag() {
        val v = WebViewModel(stores, context, windowId = "reg-priv-perm", incognito = true)
        createdVms += v
        await("initial tab") { v.tabs.isNotEmpty() }
        val deps = WebViewClientDeps(context, launcher()) { _, _, _ -> }
        val chrome = createBrowserWebChromeClient("missing-tab-id", v, isPrivateTab = true, deps, {})

        val req = FakePermissionRequest(
            arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE),
            Uri.parse("https://cam.example"),
        )
        chrome.onPermissionRequest(req)
        assertTrue(req.denied)
        assertNull(req.granted)

        var geoAllowed: Boolean? = null
        chrome.onGeolocationPermissionsShowPrompt("https://geo.example") { _, allow, _ ->
            geoAllowed = allow
        }
        assertEquals(false, geoAllowed)
    }

    // ---- Bug 3: Shields cosmetic observer IdleRequestOptions + HostShieldsCache invalidation ----

    @Test fun cosmeticObserverPassesOptionsObjectToRequestIdleCallback() {
        val js = ShieldsInjection.cosmetic(
            CosmeticResources(
                hide = listOf(".ad"),
                script = "",
                genericHide = false,
                exceptions = emptyList(),
            ),
        )
        assertTrue(js.contains("window.requestIdleCallback(flush,{timeout:1})"), js)
        assertTrue(js.contains("window.setTimeout(flush,1)"), js)
        assertFalse(js.contains("(window.requestIdleCallback||window.setTimeout)"), js)
    }

    @Test fun shieldsWebViewClientInvalidatesHostCacheOnMainFrameReload() {
        var shieldsLevel = ShieldLevel.AGGRESSIVE
        var resolveCalls = 0
        val client = ShieldsWebViewClient(
            context = context,
            shieldsFor = {
                resolveCalls++
                EffectiveShields.resolve(ShieldsSettings(level = shieldsLevel))
            },
        )
        val view = WebView(context)
        // First page load: main frame + two subresources should resolve once for the host.
        client.shouldInterceptRequest(view, request("https://site.example/", mainFrame = true))
        client.shouldInterceptRequest(view, request("https://site.example/a.js", mainFrame = false))
        client.shouldInterceptRequest(view, request("https://site.example/b.js", mainFrame = false))
        assertEquals(1, resolveCalls)

        // User toggles Shields OFF for the same host and reloads.
        shieldsLevel = ShieldLevel.OFF
        client.shouldInterceptRequest(view, request("https://site.example/", mainFrame = true))
        client.shouldInterceptRequest(view, request("https://site.example/a.js", mainFrame = false))
        assertEquals(2, resolveCalls, "reloading the same host must re-resolve updated shields")
    }

    // ---- Bug 4: clearAllSiteData clears live WebView cookies & storage ----

    @Test fun clearAllSiteDataInvokesOriginStateClearerClearAll() {
        var clearAllCalls = 0
        val clearer = object : OriginStateClearer {
            override fun clear(origin: String) {}
            override fun clearAll() { clearAllCalls++ }
        }
        val v = WebViewModel(
            stores,
            context,
            windowId = "reg-clear-all",
            incognito = false,
            originStateClearer = clearer,
        )
        createdVms += v
        v.updateStorageFootprint("https://a.example", 2, true, false, false, 64)
        await("storage inserted") { v.storageInfos.value.any { it.origin == "https://a.example" } }

        v.clearAllSiteData()
        await("clearAll invoked and storage emptied") {
            clearAllCalls == 1 && v.storageInfos.value.isEmpty()
        }
        assertEquals(1, clearAllCalls)
    }

    // ---- Bug 5: Cold-start restore preservation, callback cancellation, popup WebView, search dedup ----

    @Test fun earlyExternalIntentBeforeRestoreDoesNotWipeSavedTabs() {
        val saved = listOf(
            BrowserTab(id = "saved-1", url = "https://one.example", title = "One"),
            BrowserTab(id = "saved-2", url = "https://two.example", title = "Two"),
        )
        val sp = context.getSharedPreferences("web_prefs", Context.MODE_PRIVATE)
        sp.edit()
            .putString("web_saved_tabs_reg-cold-intent", json.encodeToString(saved))
            .putString("web_active_tab_id_reg-cold-intent", "saved-2")
            .commit()

        val v = WebViewModel(stores, context, windowId = "reg-cold-intent", incognito = false)
        createdVms += v
        // Simulate an external intent arriving immediately before IO restore finishes.
        v.externalIntentUrl("https://incoming.example/link")

        await("restored tabs merged with incoming tab") {
            v.restoreCompleted &&
                v.tabs.any { it.id == "saved-1" } &&
                v.tabs.any { it.id == "saved-2" } &&
                v.tabs.any { it.url == "https://incoming.example/link" }
        }
        await("merged tabs persisted to prefs") {
            val raw = sp.getString("web_saved_tabs_reg-cold-intent", null) ?: return@await false
            val decoded = json.decodeFromString<List<BrowserTab>>(raw)
            decoded.any { it.id == "saved-1" } &&
                decoded.any { it.id == "saved-2" } &&
                decoded.any { it.url == "https://incoming.example/link" }
        }
    }

    @Test fun replacingFileChooserOrPermissionPromptSettlesPreviousCallback() {
        val v = WebViewModel(stores, context, windowId = "reg-callbacks", incognito = false)
        createdVms += v
        await("initial tab") { v.tabs.isNotEmpty() }

        val params = object : WebChromeClient.FileChooserParams() {
            override fun getMode(): Int = 0
            override fun getAcceptTypes(): Array<String> = arrayOf("*/*")
            override fun isCaptureEnabled(): Boolean = false
            override fun getTitle(): CharSequence? = null
            override fun getFilenameHint(): String? = null
            override fun createIntent(): Intent = Intent(Intent.ACTION_GET_CONTENT)
        }
        var firstSettled = false
        var firstValue: Array<Uri>? = arrayOf(Uri.parse("https://sentinel.example"))
        val firstCb = ValueCallback<Array<Uri>> {
            firstSettled = true
            firstValue = it
        }
        val secondCb = ValueCallback<Array<Uri>> {}
        v.requestFileChooser(firstCb, params)
        v.requestFileChooser(secondCb, params)
        assertTrue(firstSettled, "previous file chooser callback must be settled before replacement")
        assertNull(firstValue)
        v.clearFileChooser()

        var firstPermDenied = false
        v.requestWebPermission("https://p1.example", listOf(SitePermissionType.CAMERA), {}, { firstPermDenied = true })
        await("first prompt") { v.pendingPermissionPrompt?.origin == "https://p1.example" }
        v.requestWebPermission("https://p2.example", listOf(SitePermissionType.CAMERA), {}, {})
        await("second prompt replaces first") { v.pendingPermissionPrompt?.origin == "https://p2.example" }
        assertTrue(firstPermDenied, "superseded permission prompt must deny its underlying request")
        // Superseding must not persist a user denial for p1.example.
        assertNull(runBlocking { stores.permissions.byOrigin("https://p1.example") })
        v.clearPermissionPrompt()
    }

    @Test fun onCreateWindowHardensPopupAndForwardsUrlOnce() {
        val v = WebViewModel(stores, context, windowId = "reg-popup", incognito = false)
        createdVms += v
        await("initial tab") { v.tabs.isNotEmpty() }
        val deps = WebViewClientDeps(context, launcher()) { _, _, _ -> }
        val opened = mutableListOf<String>()
        val chrome = createBrowserWebChromeClient(v.activeTabId!!, v, false, deps, onRequestNewTab = { opened += it })
        val hostWebView = WebView(context)
        val transport = hostWebView.WebViewTransport()
        val msg = Message.obtain(Handler(Looper.getMainLooper())).apply { obj = transport }

        assertTrue(chrome.onCreateWindow(hostWebView, false, true, msg))
        val popup = transport.webView
        assertNotNull(popup)
        assertFalse(popup.settings.allowFileAccess)
        assertFalse(popup.settings.allowContentAccess)

        val popupClient = shadowOf(popup).webViewClient
        assertTrue(popupClient.shouldOverrideUrlLoading(popup, request("https://popup.example/a", mainFrame = true)))
        popupClient.onPageStarted(popup, "https://popup.example/a", null)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf("https://popup.example/a"), opened)
        assertTrue(shadowOf(popup).wasDestroyCalled(), "popup WebView must be destroyed after handoff")
    }

    @Test fun searchPaginationDeduplicatesAndRendersDuplicateItemsWithoutCrash() {
        val page1 = WebSearchResponse(
            kind = "text",
            query = "kotlin",
            text = listOf(
                WebSearchTextItem("Kotlin", "https://kotlinlang.org", "Lang"),
                WebSearchTextItem("Docs", "https://kotlinlang.org/docs", "Docs"),
            ),
        )
        val page2 = WebSearchResponse(
            kind = "text",
            query = "kotlin",
            text = listOf(
                WebSearchTextItem("Docs", "https://kotlinlang.org/docs", "Docs"),
                WebSearchTextItem("Blog", "https://blog.jetbrains.com/kotlin", "Blog"),
            ),
        )
        val merged = appendPage(page1, page2)
        assertEquals(3, merged.text?.size)

        // Even duplicate items within one list must not crash LazyColumn with duplicate keys.
        val dupText = listOf(
            WebSearchTextItem("Same", "https://dup.example", "A"),
            WebSearchTextItem("Same", "https://dup.example", "B"),
        )
        val dupNews = listOf(
            WebSearchNewsItem("Same", "https://dup.example", "A", 1_700_000_000L, "Src"),
            WebSearchNewsItem("Same", "https://dup.example", "B", 1_700_000_000L, "Src"),
        )
        rule.setContent {
            SearchTextResults(items = dupText, loadingMore = false, onOpenResult = {}, onLoadMore = {})
            SearchNewsResults(items = dupNews, onOpenResult = {})
        }
        rule.waitForIdle()
    }
}
