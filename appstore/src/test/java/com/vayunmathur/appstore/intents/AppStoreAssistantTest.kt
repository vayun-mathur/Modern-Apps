package com.vayunmathur.appstore.intents

import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.library.intents.appstore.AppStoreSearchQuery
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Provider-side caps and read-only shape of the AppStore assistant intents:
 * search limits, summary truncation and the updates summary are enforced
 * here, not just promised in the tool catalogue.
 */
class AppStoreAssistantTest {

    private class FakeBackend(
        private val searchResults: List<UnifiedApp> = emptyList(),
        private val updateResults: List<UnifiedApp> = emptyList(),
    ) : AppStoreAssistantBackend {
        var searchCalls = 0
        var lastQuery: String? = null
        var lastLimit: Int? = null

        override suspend fun search(query: String, limit: Int): List<UnifiedApp> {
            searchCalls++
            lastQuery = query
            lastLimit = limit
            return searchResults
        }

        override suspend fun updates(): List<UnifiedApp> = updateResults
    }

    private fun app(name: String, summary: String = "summary of $name") = UnifiedApp(
        packageName = "com.example.${name.lowercase()}",
        source = AppSource.FDROID,
        name = name,
        summary = summary,
    )

    @Test
    fun `search clamps limit to ten and trims the query`() = runBlocking {
        val backend = FakeBackend(searchResults = (1..15).map { app("App$it") })
        val hits = searchApps(AppStoreSearchQuery("  maps ", limit = 99), backend)
        assertEquals(1, backend.searchCalls)
        assertEquals("maps", backend.lastQuery)
        assertEquals(MAX_SEARCH_LIMIT, backend.lastLimit)
        assertEquals(10, hits.size)
        assertEquals("App1", hits.first().name)
    }

    @Test
    fun `search defaults a non-positive limit and honours a small one`() = runBlocking {
        val backend = FakeBackend(searchResults = (1..15).map { app("App$it") })
        assertEquals(DEFAULT_SEARCH_LIMIT, searchApps(AppStoreSearchQuery("a", limit = 0), backend).size)
        assertEquals(DEFAULT_SEARCH_LIMIT, backend.lastLimit)
        assertEquals(3, searchApps(AppStoreSearchQuery("a", limit = 3), backend).size)
        assertEquals(3, backend.lastLimit)
    }

    @Test
    fun `blank search returns nothing without touching the backend`() = runBlocking {
        val backend = FakeBackend(searchResults = listOf(app("App")))
        assertTrue(searchApps(AppStoreSearchQuery("   ", limit = 5), backend).isEmpty())
        assertEquals(0, backend.searchCalls)
    }

    @Test
    fun `search truncates summaries to 120 chars`() = runBlocking {
        val backend = FakeBackend(searchResults = listOf(app("Long", summary = "x".repeat(300))))
        val hits = searchApps(AppStoreSearchQuery("long", limit = 5), backend)
        assertEquals(1, hits.size)
        assertEquals(MAX_SUMMARY_CHARS, hits.single().summary.length)
        assertEquals("Long", hits.single().name)
        assertEquals("com.example.long", hits.single().packageName)
    }

    @Test
    fun `updates summary reports the full count with at most ten names`() = runBlocking {
        val backend = FakeBackend(updateResults = (1..15).map { app("Upd$it") })
        val updates = getAppUpdates(backend)
        assertEquals(15, updates.count)
        assertEquals(MAX_UPDATE_NAMES, updates.names.size)
        assertEquals("Upd1", updates.names.first())
        assertEquals("Upd10", updates.names.last())
    }

    @Test
    fun `updates summary is empty when nothing is stale`() = runBlocking {
        val updates = getAppUpdates(FakeBackend())
        assertEquals(0, updates.count)
        assertTrue(updates.names.isEmpty())
    }

    @Test
    fun `limit clamp stays inside the contract bounds`() {
        assertEquals(DEFAULT_SEARCH_LIMIT, clampSearchLimit(0))
        assertEquals(DEFAULT_SEARCH_LIMIT, clampSearchLimit(-3))
        assertEquals(1, clampSearchLimit(1))
        assertEquals(MAX_SEARCH_LIMIT, clampSearchLimit(MAX_SEARCH_LIMIT))
        assertEquals(MAX_SEARCH_LIMIT, clampSearchLimit(1_000))
    }
}
