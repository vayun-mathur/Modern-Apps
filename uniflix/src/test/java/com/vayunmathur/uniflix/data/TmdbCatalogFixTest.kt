package com.vayunmathur.uniflix.data

import com.vayunmathur.library.network.RawResponse
import com.vayunmathur.uniflix.domain.MediaType
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** TmdbApi error/person/pagination/static-mirror behaviour through the fake transport. */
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
                url.contains("/page/2.json") || url.contains("page=2") -> fakeHttpResponse(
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
        assertTrue(urls.any { it == "https://static.maproj.org/tmdb/v1/discover/movie/page/2.json" }, "urls=$urls")
        assertEquals(listOf(2, 3), second.items.map { it.tmdbId })
        assertFalse(second.hasMore)
        val searchSecond = api.searchPage("x y", 2)
        assertTrue(urls.last().contains("page=2"), "urls=$urls")
        assertEquals(2, searchSecond.page)
    }

    @Test fun allSixListEndpoints_readStrictlyFromStaticMirror_evenWhenStale() = runBlocking {
        val urls = mutableListOf<String>()
        uniflixTransport = { url ->
            urls += url
            RawResponse(
                status = 200,
                statusMessage = "OK",
                bytes = "{\"page\":1,\"total_pages\":1,\"results\":[{\"id\":1,\"title\":\"Item\"}]}".toByteArray(),
                headers = mapOf("Last-Modified" to listOf("Wed, 01 Jan 2020 00:00:00 GMT")),
                url = url,
            )
        }
        val api = TmdbApi()
        val calls: List<Pair<String, suspend () -> Any>> = listOf(
            "https://static.maproj.org/tmdb/v1/trending/movie.json" to { api.trendingMovies() },
            "https://static.maproj.org/tmdb/v1/trending/tv.json" to { api.trendingTv() },
            "https://static.maproj.org/tmdb/v1/top/movie.json" to { api.topRatedMovies() },
            "https://static.maproj.org/tmdb/v1/top/tv.json" to { api.topRatedTv() },
            "https://static.maproj.org/tmdb/v1/discover/movie.json" to { api.discoverMovies() },
            "https://static.maproj.org/tmdb/v1/discover/tv.json" to { api.discoverTv() },
        )
        for ((expectedUrl, call) in calls) {
            urls.clear()
            call()
            assertEquals(listOf(expectedUrl), urls, "must hit only static mirror for $expectedUrl")
        }
    }

    @Test fun allSixListEndpoints_neverFallBackToOriginOnFailure() = runBlocking {
        val urls = mutableListOf<String>()
        val api = TmdbApi()
        val calls: List<Pair<String, suspend () -> Any>> = listOf(
            "https://static.maproj.org/tmdb/v1/trending/movie.json" to { api.trendingMovies() },
            "https://static.maproj.org/tmdb/v1/trending/tv.json" to { api.trendingTv() },
            "https://static.maproj.org/tmdb/v1/top/movie.json" to { api.topRatedMovies() },
            "https://static.maproj.org/tmdb/v1/top/tv.json" to { api.topRatedTv() },
            "https://static.maproj.org/tmdb/v1/discover/movie.json" to { api.discoverMovies() },
            "https://static.maproj.org/tmdb/v1/discover/tv.json" to { api.discoverTv() },
            "https://static.maproj.org/tmdb/v1/discover/movie/page/2.json" to { api.discoverMoviesPage(2) },
            "https://static.maproj.org/tmdb/v1/discover/tv/page/5.json" to { api.discoverTvPage(5) },
        )
        for (status in listOf(404, 500)) {
            uniflixTransport = { url ->
                urls += url
                fakeHttpResponse(status, "{}", url)
            }
            for ((expectedUrl, call) in calls) {
                urls.clear()
                assertTrue(runCatching { call() }.isFailure, "status=$status url=$expectedUrl")
                assertEquals(listOf(expectedUrl), urls, "status=$status must not fall back to api.maproj.org")
            }
        }
        uniflixTransport = { url ->
            urls += url
            throw IOException("R2 unreachable")
        }
        for ((expectedUrl, call) in calls) {
            urls.clear()
            assertTrue(runCatching { call() }.isFailure, "io error url=$expectedUrl")
            assertEquals(listOf(expectedUrl), urls, "io error must not fall back to api.maproj.org")
        }
    }

    @Test fun discoverPages_readStaticOneToFive_capAtFive_andSearchUsesOrigin() = runBlocking {
        val urls = mutableListOf<String>()
        uniflixTransport = { url ->
            urls += url
            fakeHttpResponse(
                200,
                "{\"page\":1,\"total_pages\":20,\"results\":[{\"id\":1,\"title\":\"First\"}]}",
            )
        }
        val api = TmdbApi()

        val m1 = api.discoverMoviesPage(1)
        assertEquals(listOf("https://static.maproj.org/tmdb/v1/discover/movie.json"), urls)
        assertEquals(5, m1.totalPages)
        assertTrue(m1.hasMore)

        for (page in 2..5) {
            urls.clear()
            val mPage = api.discoverMoviesPage(page)
            assertEquals(listOf("https://static.maproj.org/tmdb/v1/discover/movie/page/$page.json"), urls)
            assertEquals(page, mPage.page)
            assertEquals(5, mPage.totalPages)
            assertEquals(page < 5, mPage.hasMore)

            urls.clear()
            val tvPage = api.discoverTvPage(page)
            assertEquals(listOf("https://static.maproj.org/tmdb/v1/discover/tv/page/$page.json"), urls)
            assertEquals(page, tvPage.page)
            assertEquals(5, tvPage.totalPages)
            assertEquals(page < 5, tvPage.hasMore)
        }

        urls.clear()
        val m6 = api.discoverMoviesPage(6)
        assertTrue(urls.isEmpty(), "page > 5 must not hit the network: $urls")
        assertTrue(m6.items.isEmpty())
        assertEquals(6, m6.page)
        assertEquals(5, m6.totalPages)
        assertFalse(m6.hasMore)

        val tv6 = api.discoverTvPage(6)
        assertTrue(urls.isEmpty(), "tv page > 5 must not hit the network: $urls")
        assertTrue(tv6.items.isEmpty())
        assertEquals(6, tv6.page)
        assertEquals(5, tv6.totalPages)
        assertFalse(tv6.hasMore)

        urls.clear()
        val search2 = api.searchPage("x", 2)
        assertTrue(urls.none { it.startsWith("https://static.maproj.org") }, "search page 2: $urls")
        assertTrue(urls.all { it.startsWith("https://api.maproj.org") && it.contains("page=2") }, "search: $urls")
        assertEquals(20, search2.totalPages)
    }

    @Test fun perTitleDetails_stillFallBackToOriginWhenStaticMissing() = runBlocking {
        val urls = mutableListOf<String>()
        uniflixTransport = { url ->
            urls += url
            when {
                url.startsWith("https://static.maproj.org") -> fakeHttpResponse(404, "{}", url)
                url.contains("/movie/10/recommendations") ->
                    fakeHttpResponse(200, "{\"results\":[{\"id\":11,\"title\":\"Rec\"}]}", url)
                url.contains("/movie/10") ->
                    fakeHttpResponse(200, "{\"id\":10,\"title\":\"Origin Movie\"}", url)
                else -> fakeHttpResponse(404, "{}", url)
            }
        }
        val detail = TmdbApi().movieDetail(10)
        assertEquals("Origin Movie", detail.title)
        assertEquals(listOf("Rec"), detail.recommendations.map { it.title })
        assertTrue(urls.contains("https://static.maproj.org/tmdb/v1/movie/10.json"), "urls=$urls")
        assertTrue(urls.contains("https://api.maproj.org/api/tmdb/movie/10"), "urls=$urls")
    }
}
