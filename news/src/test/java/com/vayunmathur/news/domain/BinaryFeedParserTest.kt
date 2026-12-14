package com.vayunmathur.news.domain

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BinaryFeedParserTest {
    // Fixture built independently from the format spec (not by the
    // parser or the server encoder): one BBC article in story s-abc,
    // science topic, published 1700000000, feed generated 1700000200.
    private val fixtureB64 =
        "TUFOMgGQx5/VDAEDYmJjAQJlbgEFcy1hYmMBOVNlbmF0ZSBwYXNzZXMgbGFuZG1hcmsgY2xpbWF0ZSBiaWxsIGFmdGVyIGxhdGUtbmlnaHQgdm90ZRtodHRwczovL3d3dy5iYmMuY29tL25ld3MvYTEAAYDEn9UMAAAAAQACAAAB"

    @Test
    fun parsesSpecFixture() {
        val parsed = BinaryFeedParser.parse(Base64.getDecoder().decode(fixtureB64))
        assertNotNull(parsed)
        assertEquals(1_700_000_200L, parsed.generatedAtUnix)
        assertEquals(1, parsed.articles.size)
        val article = parsed.articles.single()
        assertEquals("Senate passes landmark climate bill after late-night vote", article.title)
        assertEquals("https://www.bbc.com/news/a1", article.url)
        assertEquals("bbc", article.sourceId)
        assertEquals(1_700_000_000_000L, article.publishedAtMillis)
        assertEquals("en", article.language)
        assertEquals("s-abc", article.serverStoryId)
        assertEquals(listOf("science"), article.topics)
    }

    @Test
    fun parsesGzipWrappedFixture() {
        val raw = Base64.getDecoder().decode(fixtureB64)
        val buffer = java.io.ByteArrayOutputStream()
        java.util.zip
            .GZIPOutputStream(buffer)
            .use { it.write(raw) }
        val parsed = BinaryFeedParser.parse(buffer.toByteArray())
        assertNotNull(parsed)
        assertEquals(1, parsed.articles.size)
        assertEquals("bbc", parsed.articles.single().sourceId)
    }

    @Test
    fun rejectsGarbage() {
        assertNull(BinaryFeedParser.parse(ByteArray(0)))
        assertNull(BinaryFeedParser.parse("not a feed".encodeToByteArray()))
        val truncated = Base64.getDecoder().decode(fixtureB64).copyOf(20)
        assertNull(BinaryFeedParser.parse(truncated))
    }
}
