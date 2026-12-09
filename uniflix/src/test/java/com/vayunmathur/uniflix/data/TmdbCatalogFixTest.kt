package com.vayunmathur.uniflix.data

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import com.vayunmathur.uniflix.domain.MediaType
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** TmdbApi error/person/pagination behaviour through the fake transport. */
@RunWith(RobolectricTestRunner::class)
class TmdbCatalogFixTest {
    @BeforeTest fun setUp() { }
    @AfterTest fun tearDown() { uniflixTransport = null }

    private fun failing(status: Int) {
        uniflixTransport = { fakeHttpResponse(status, "{}") }
    }

    @Test fun httpStatus_isInFriendlyErrorForm() = runBlocking {
        for (status in listOf(404, 429, 500)) {
            failing(status)
            val error = runCatching { TmdbApi().trendingMovies() }.exceptionOrNull()
            assertTrue(error is IllegalStateException, "status=$status error=$error")
            assertTrue(
                error.message.orEmpty().startsWith("HTTP $status:"),
                "FriendlyError only recognises 'HTTP <code>': was '${error.message}'",
            )
        }
        failing(404)
        val detailError = runCatching { TmdbApi().movieDetail(1) }.exceptionOrNull()
        assertTrue(detailError?.message.orEmpty().startsWith("HTTP 404:"))
    }

    @Test fun search_personResults_areDroppedNotMovies() = runBlocking {
        uniflixTransport = {
            fakeHttpResponse(
                200,
                "{\"results\":[" +
                    "{\"id\":31,\"title\":\"A Film\",\"media_type\":\"movie\"}," +
                    "{\"id\":32,\"name\":\"A Person\",\"media_type\":\"person\"}," +
                    "{\"id\":33,\"name\":\"A Show\",\"media_type\":\"tv\"}]}",
            )
        }
        val results = TmdbApi().search("a")
        assertEquals(listOf(31, 33), results.map { it.tmdbId })
        assertEquals(listOf(MediaType.MOVIE, MediaType.TV), results.map { it.mediaType })
    }

    @Test fun pagedEndpoints_carryPageAndReportTotalPages() = runBlocking {
        val urls = mutableListOf<String>()
        uniflixTransport = { url ->
            urls += url
            when {
                url.contains("page=2") -> fakeHttpResponse(
                    200,
                    "{\"page\":2,\"total_pages\":2,\"results\":[" +
                        "{\"id\":2,\"title\":\"Dup\"},{\"id\":3,\"title\":\"Third\"}]}",
                )
                else -> fakeHttpResponse(
                    200,
                    "{\"page\":1,\"total_pages\":2,\"results\":[{\"id\":1,\"title\":\"First\"},{\"id\":2,\"title\":\"Second\"}]}",
                )
            }
        }
        val api = TmdbApi()
        val first = api.discoverMoviesPage(1)
        assertTrue(first.hasMore)
        assertEquals(listOf(1, 2), first.items.map { it.tmdbId })
        val second = api.discoverMoviesPage(2)
        assertTrue(urls.any { it.contains("page=2") }, "urls=$urls")
        assertEquals(listOf(2, 3), second.items.map { it.tmdbId })
        assertTrue(!second.hasMore)
        val searchSecond = api.searchPage("x y", 2)
        assertTrue(urls.last().contains("page=2"), "urls=$urls")
        assertEquals(2, searchSecond.page)
    }

    @Test fun pagedRequests_pageTwoBypassesStaticMirror_pageOneDoesNot() = runBlocking {
        val urls = mutableListOf<String>()
        uniflixTransport = { url ->
            urls += url
            fakeHttpResponse(
                200,
                "{\"page\":1,\"total_pages\":3,\"results\":[{\"id\":1,\"title\":\"First\"}]}",
            )
        }
        val api = TmdbApi()
        api.discoverMoviesPage(1)
        assertTrue(
            urls.any { it.startsWith("https://static.maproj.org") },
            "page 1 must consult the static copy first: $urls",
        )
        urls.clear()
        api.discoverMoviesPage(2)
        assertTrue(urls.isNotEmpty())
        assertTrue(
            urls.none { it.startsWith("https://static.maproj.org") },
            "page 2 must bypass the static copy (it only holds page 1): $urls",
        )
        assertTrue(
            urls.all { it.startsWith("https://api.maproj.org") && it.contains("page=2") },
            "page 2 must go to the origin proxy with page=2: $urls",
        )
        urls.clear()
        api.discoverTvPage(2)
        assertTrue(urls.none { it.startsWith("https://static.maproj.org") }, "tv page 2: $urls")
        assertTrue(urls.all { it.contains("page=2") }, "tv page 2: $urls")
        urls.clear()
        api.searchPage("x", 2)
        assertTrue(urls.none { it.startsWith("https://static.maproj.org") }, "search page 2: $urls")
        assertTrue(urls.all { it.startsWith("https://api.maproj.org") }, "search page 2: $urls")
    }
}
