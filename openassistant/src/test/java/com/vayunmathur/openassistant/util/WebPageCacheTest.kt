package com.vayunmathur.openassistant.util

import com.vayunmathur.openassistant.network.AssistantWebTools
import com.vayunmathur.openassistant.network.FetchedPage
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Paging / re-reading a page must fetch and extract once, not once per offset. */
class WebPageCacheTest {

    @BeforeTest fun setUp() = AssistantWebTools.clearSharedForTest()

    private fun html(title: String, text: String) =
        "<html><head><title>$title</title></head><body><main><p>$text</p></main></body></html>"

    @Test fun pagingFetchesAndExtractsOnce() = runBlocking {
        val fetches = AtomicInteger(0)
        val tools = AssistantWebTools(
            transport = { """{"type":"text","query":"q","text":[]}""" },
            pageTransport = { url ->
                fetches.incrementAndGet()
                FetchedPage(body = html("T", "a".repeat(9_000)), contentType = "text/html", finalUrl = url)
            },
            nowMillis = { 1_000L },
        )
        val first = tools.webRead("https://example.com/a")
        val second = tools.webRead("https://example.com/a", offset = 6000)
        assertTrue(first.contains("[truncated"), first.takeLast(60))
        assertTrue(second.isNotBlank())
        assertEquals(1, fetches.get(), "second page of the same URL must hit the extract cache")
        // A fresh instance (the ViewModel host path) shares the same cache.
        val other = AssistantWebTools(
            transport = { error("must not fetch search") },
            pageTransport = { error("must not fetch page") },
            nowMillis = { 1_000L },
        )
        assertTrue(other.webRead("https://example.com/a").contains("T"), "shared cache should serve other instances")
        assertEquals(1, fetches.get())
    }

    @Test fun cacheIsBoundedAndEvictsOldest() = runBlocking {
        val fetches = AtomicInteger(0)
        val tools = AssistantWebTools(
            transport = { """{"type":"text","query":"q","text":[]}""" },
            pageTransport = { url ->
                fetches.incrementAndGet()
                FetchedPage(body = html("T", "body for $url"), contentType = "text/html", finalUrl = url)
            },
            nowMillis = { 1_000L },
        )
        repeat(AssistantWebTools.CACHE_MAX_PAGES + 2) { i -> tools.webRead("https://example.com/p$i") }
        assertEquals(AssistantWebTools.CACHE_MAX_PAGES, AssistantWebTools.cachedPageCount())
        val before = fetches.get()
        tools.webRead("https://example.com/p0")
        assertEquals(before + 1, fetches.get(), "evicted oldest page must be re-fetched")
    }

    @Test fun pagingPastCacheCapRefetchesFullTail() = runBlocking {
        val fetches = AtomicInteger(0)
        // Build a 30,000-char page (> CACHE_TEXT_CHARS = 24,000) with a distinct tail marker.
        val bodyText = "a".repeat(24_000) + "TAIL_MARKER_" + "b".repeat(5_988)
        val tools = AssistantWebTools(
            transport = { """{"type":"text","query":"q","text":[]}""" },
            pageTransport = { url ->
                fetches.incrementAndGet()
                FetchedPage(body = html("Long", bodyText), contentType = "text/html", finalUrl = url)
            },
            nowMillis = { 1_000L },
        )
        // First 4 pages (0..24000) are served from the single cached fetch.
        val p0 = tools.webRead("https://example.com/long", offset = 0)
        val p3 = tools.webRead("https://example.com/long", offset = 18_000)
        assertEquals(1, fetches.get())
        assertTrue(p0.contains("offset 6000"), p0.takeLast(80))
        assertTrue(p3.contains("offset 24000"), "boundary page must advertise next offset 24000: ${p3.takeLast(80)}")

        // Page 5 (offset 24000) sits beyond CACHE_TEXT_CHARS and must re-fetch to deliver the tail.
        val p4 = tools.webRead("https://example.com/long", offset = 24_000)
        assertEquals(2, fetches.get(), "offset past cached prefix must re-fetch on demand")
        assertTrue(p4.contains("TAIL_MARKER_"), p4.take(120))
    }

    @Test fun validatedRedirectsBlockPrivateHopsBeforeConnecting() = runBlocking {
        val requested = mutableListOf<String>()
        val tools = AssistantWebTools(
            transport = { """{"type":"text","query":"q","text":[]}""" },
            pageTransport = { initialUrl ->
                AssistantWebTools.followValidatedRedirects(initialUrl) { hopUrl ->
                    requested += hopUrl
                    when (hopUrl) {
                        "https://public.example/start" -> AssistantWebTools.HopResponse(
                            status = 302,
                            location = "http://127.0.0.1:8080/internal",
                            url = hopUrl,
                        )
                        "https://public.example/rel" -> AssistantWebTools.HopResponse(
                            status = 301,
                            location = "/article",
                            url = hopUrl,
                        )
                        "https://public.example/article" -> AssistantWebTools.HopResponse(
                            status = 200,
                            body = html("Redirected", "safe content"),
                            contentType = "text/html",
                            url = hopUrl,
                        )
                        else -> error("unexpected hop: $hopUrl")
                    }
                }
            },
            nowMillis = { 1_000L },
        )

        val blocked = tools.webRead("https://public.example/start")
        assertTrue(blocked.contains("blocked_url"), blocked)
        assertEquals(
            listOf("https://public.example/start"),
            requested,
            "redirect to private host must be refused BEFORE connecting to it",
        )

        requested.clear()
        val ok = tools.webRead("https://public.example/rel")
        assertTrue(ok.contains("safe content"), ok)
        assertEquals(listOf("https://public.example/rel", "https://public.example/article"), requested)
    }
}
