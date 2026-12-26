package com.vayunmathur.news.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NewsBugFixRegressionTest {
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
