package com.vayunmathur.news.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NewsBugFixRegressionTest {
    @Test
    fun `decodeEntities avoids double-unescaping and decodes supplementary Unicode code points`() {
        assertEquals("&lt;script&gt;", SitemapParser.decodeEntities("&amp;lt;script&amp;gt;"))
        assertEquals("😀", SitemapParser.decodeEntities("&#x1F600;"))
        assertEquals("😀", SitemapParser.decodeEntities("&#128512;"))
        assertEquals("a & b < c", SitemapParser.decodeEntities("a &amp; b &lt; c"))
    }

    @Test
    fun `SitemapParser parses Atom title with attributes and rejects non-http links`() {
        val atom =
            """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <link rel="self"/>
                <link rel="alternate" href="https://example.com/story"/>
                <title type="html">Breaking &amp; News</title>
                <updated>2026-12-01T12:00:00Z</updated>
              </entry>
              <entry>
                <link href="javascript:alert(1)"/>
                <title>Bad Scheme</title>
              </entry>
            </feed>
            """.trimIndent()
        val parsed = SitemapParser.parse(atom, "test")
        assertEquals(1, parsed.articles.size)
        assertEquals("https://example.com/story", parsed.articles[0].url)
        assertEquals("Breaking & News", parsed.articles[0].title)
    }

    @Test
    fun `HtmlDom splits tag names on newlines and drops multiline script tags`() {
        val html =
            """
            <html><body>
              <script
                  type="text/javascript">var secret = "should never appear in prose";</script>
              <article
                  class="story">
                <p>This is a genuine article paragraph with enough text to be extracted properly.</p>
              </article>
            </body></html>
            """.trimIndent()
        val extracted = ArticleExtractor.extract(html, "https://example.com/a")
        assertTrue(extracted.blocks.any { it is ArticleBlock.Paragraph && "genuine article paragraph" in it.text })
        assertFalse(extracted.blocks.any { it is ArticleBlock.Paragraph && "secret" in it.text })
    }

    @Test
    fun `HtmlDom bounds nesting depth to avoid StackOverflowError`() {
        val deep =
            "<div>".repeat(1500) + "<p>Leaf text content for testing deep HTML nesting bounds.</p>" +
                "</div>".repeat(1500)
        val doc = HtmlDom.parse(deep)
        assertTrue("Leaf text content" in doc.textContent())
    }

    @Test
    fun `ArticleExtractor resolveUrl preserves host on root-less base and rejects unsafe schemes`() {
        assertEquals("https://example.com/img.jpg", ArticleExtractor.resolveUrl("https://example.com", "img.jpg"))
        assertNull(ArticleExtractor.resolveUrl("https://example.com/a", "javascript:alert(1)"))
        assertNull(ArticleExtractor.resolveUrl("file:///etc/passwd", "/secret.png"))
        assertNull(ArticleExtractor.resolveUrl("javascript://example.com/a", "img.jpg"))
        assertNull(ArticleExtractor.resolveUrl("https://example.com/a", "https://example.com/a\nEvil"))
        assertEquals(
            "https://example.com/hero.jpg",
            ArticleExtractor
                .extract(
                    """<html><head><meta property="og:image" content="/hero.jpg"></head><body></body></html>""",
                    "https://example.com/news/1",
                ).heroImageUrl,
        )
    }
}
