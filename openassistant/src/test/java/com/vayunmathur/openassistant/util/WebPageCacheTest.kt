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
}
