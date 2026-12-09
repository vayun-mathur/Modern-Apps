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
}
