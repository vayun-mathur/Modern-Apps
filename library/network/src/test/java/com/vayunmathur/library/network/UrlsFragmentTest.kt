package com.vayunmathur.library.network

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Query parameters belong before the fragment: anything appended after
 * `#` is part of the fragment and never reaches the server (and is not
 * seen as a query by the client either), so [Urls.appendQuery] must
 * insert before it and must decide the separator from the pre-fragment
 * part of the URL only.
 */
class UrlsFragmentTest {

    @Test
    fun appendQueryInsertsBeforeFragment() {
        assertEquals(
            "https://x.test/s?q=1#section",
            Urls.appendQuery("https://x.test/s#section", mapOf("q" to "1")),
        )
    }

    @Test
    fun appendQueryExtendsExistingQueryBeforeFragment() {
        assertEquals(
            "https://x.test/s?a=1&b=2#section",
            Urls.appendQuery("https://x.test/s?a=1#section", mapOf("b" to "2")),
        )
    }

    @Test
    fun questionMarkInsideFragmentDoesNotCountAsQuery() {
        assertEquals(
            "https://x.test/s?q=1#frag?x=1",
            Urls.appendQuery("https://x.test/s#frag?x=1", mapOf("q" to "1")),
        )
    }

    @Test
    fun trailingSeparatorBeforeFragmentIsRespected() {
        assertEquals(
            "https://x.test/s?a=1#section",
            Urls.appendQuery("https://x.test/s?#section", mapOf("a" to "1")),
        )
    }
}
