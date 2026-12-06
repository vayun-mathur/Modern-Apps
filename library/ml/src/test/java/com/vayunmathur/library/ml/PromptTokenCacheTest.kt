package com.vayunmathur.library.ml

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PromptTokenCacheTest {

    @Test fun sameTextEncodesOnce() {
        var encodes = 0
        val cache = PromptTokenCache { text -> encodes++; IntArray(text.length) { it } }
        val first = cache.tokensFor("hello prompt")
        val second = cache.tokensFor("hello prompt")
        assertEquals(1, encodes)
        assertTrue(first.contentEquals(second))
    }

    @Test fun distinctTextsEncodeSeparatelyAndStayBounded() {
        var encodes = 0
        val cache = PromptTokenCache { text -> encodes++; IntArray(text.length) { 1 } }
        repeat(10) { cache.tokensFor("prompt-$it") }
        assertEquals(10, encodes)
        assertTrue(cache.size() <= PromptTokenCache.MAX_ENTRIES, "size=${cache.size()}")
    }

    @Test fun oversizedPromptIsNotCached() {
        var encodes = 0
        val cache = PromptTokenCache { encodes++; IntArray(PromptTokenCache.MAX_CACHED_TOKENS + 1) }
        cache.tokensFor("huge")
        cache.tokensFor("huge")
        assertEquals(2, encodes, "oversized entries must not be retained")
        assertEquals(0, cache.size())
    }
}
