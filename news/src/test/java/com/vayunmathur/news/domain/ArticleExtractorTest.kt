package com.vayunmathur.news.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArticleExtractorTest {
    private val html =
        """
        <html><head><title>Site | Big Story</title>
        <meta property="og:title" content="Big Story"/>
        <meta name="author" content="Jane Doe"/>
        <meta property="article:published_time" content="2026-11-23T10:00:00Z"/>
        <meta property="og:image" content="https://example.com/hero.jpg"/></head>
        <body>
        <nav><p>Menu link one and more navigation text that should never appear in output.</p></nav>
        <header><p>Site header promo text that is definitely chrome and not article prose.</p></header>
        <article>
          <h1>Big Story</h1>
          <p>The first paragraph of the article carries the lede, with enough words to be real prose.</p>
          <p>A second paragraph follows with more detail, commas, and a complete thought for readers.</p>
          <h2>A section heading</h2>
          <p>The closing paragraph wraps the story up with a final observation about what happens next.</p>
          <div class="related"><p>Read more stories like this one on our related links rail today.</p></div>
        </article>
        <footer><p>Footer legal text and subscription prompts that must be stripped from reading.</p></footer>
        </body></html>
        """.trimIndent()

    @Test
    fun malformedAttributeQuoteDoesNotEatTheDocument() {
        // Live failure (KyivPost): class="nav-link   target="_self"
        // flips quote parity and used to swallow the whole article.
        val body =
            (1..6).joinToString("") {
                "<p>Paragraph $it of the article that must survive the broken nav markup above it.</p>"
            }
        val broken =
            """
            <html><head><title>T</title></head><body>
            <nav><a href="https://example.com/a" class="nav-link   target="_self">Classifieds</a>
            <a href="https://example.com/b" class="nav-link">Spotlight</a></nav>
            <article>$body</article>
            </body></html>
            """.trimIndent()
        val article = ArticleExtractor.extract(broken, "https://example.com/story")
        assertEquals(6, article.blocks.filterIsInstance<ArticleBlock.Paragraph>().size)
    }

    @Test
    fun extractsTitleBylineAndParagraphsInOrder() {
        val article = ArticleExtractor.extract(html, "https://example.com/story")
        assertEquals("Big Story", article.title)
        assertEquals("Jane Doe", article.byline)
        assertEquals("https://example.com/hero.jpg", article.heroImageUrl)
        val paragraphs = article.blocks.filterIsInstance<ArticleBlock.Paragraph>().map { it.text }
        assertEquals(3, paragraphs.size)
        assertTrue(paragraphs[0].startsWith("The first paragraph"))
        assertTrue(paragraphs[2].startsWith("The closing paragraph"))
        assertTrue(article.blocks.any { it is ArticleBlock.Heading && it.text == "A section heading" })
    }

    @Test
    fun stripsChromeAndRelatedLinks() {
        val article = ArticleExtractor.extract(html, "https://example.com/story")
        val allText = article.blocks.filterIsInstance<ArticleBlock.Paragraph>().joinToString(" ") { it.text }
        assertFalse(allText.contains("navigation"))
        assertFalse(allText.contains("Footer legal"))
        assertFalse(allText.contains("related links rail"))
        assertFalse(allText.contains("header promo"))
    }

    @Test
    fun stripsPaywallBoilerplateFromBody() {
        val paywalled =
            """
            <html><head><meta property="og:title" content="Metered Story"/></head><body><article>
            <p>The council approved the housing plan after a long debate about rents and zoning rules.</p>
            <p>This is your last free story. Subscribe to continue reading and support our journalism today.</p>
            <p>You have 1 free article remaining this month, then a subscription is required to keep reading.</p>
            </article></body></html>
            """.trimIndent()
        val article = ArticleExtractor.extract(paywalled, "https://example.com/metered")
        val allText = article.blocks.filterIsInstance<ArticleBlock.Paragraph>().joinToString(" ") { it.text }
        assertTrue(allText.contains("council approved"))
        assertFalse(allText.contains("last free story"))
        assertFalse(allText.contains("free article remaining"))
    }

    @Test
    fun proseHeavyPaywallNamedWrapperIsNotChrome() {
        // Live failure (Spectator): the whole article body sits in a
        // paywall-named container; the hint must not prune prose.
        val body =
            (1..8).joinToString("") {
                "<p>Paragraph $it of the real article body, carrying enough genuine prose for readers to read.</p>"
            }
        val wrapped =
            """
            <html><head><title>T</title></head><body>
            <div class="article-body"><div class="aus_article-inline-paywall">$body</div></div>
            </body></html>
            """.trimIndent()
        val article = ArticleExtractor.extract(wrapped, "https://example.com/story")
        assertEquals(8, article.blocks.filterIsInstance<ArticleBlock.Paragraph>().size)
    }

    @Test
    fun proseHeavySidebarLayoutIsNotChrome() {
        // Live failure (NYPost): the article lives in a layout--sidebar div.
        val body =
            (1..8).joinToString("") {
                "<p>Paragraph $it of the sports report, carrying enough genuine prose for readers to read.</p>"
            }
        val wrapped =
            """
            <html><head><title>T</title></head><body>
            <article><div class="layout layout--sidebar">$body</div></article>
            </body></html>
            """.trimIndent()
        val article = ArticleExtractor.extract(wrapped, "https://example.com/story")
        assertEquals(8, article.blocks.filterIsInstance<ArticleBlock.Paragraph>().size)
    }

    @Test
    fun linkHeavyPaywallWidgetStillPruned() {
        val links = (1..30).joinToString("") { "<p><a href=\"https://example.com/$it\">Subscribe offer link number $it for more</a></p>" }
        val wrapped =
            """
            <html><head><title>T</title></head><body>
            <div class="paywall-widget">$links</div>
            </body></html>
            """.trimIndent()
        val article = ArticleExtractor.extract(wrapped, "https://example.com/story")
        assertEquals(0, article.blocks.filterIsInstance<ArticleBlock.Paragraph>().size)
    }

    @Test
    fun extractsJsonLdArticleBodyWhenNoParagraphs() {
        val jsonLd =
            """
            <html><head><title>JS Story</title>
            <script type="application/ld+json">{"@type":"NewsArticle","articleBody":"First embedded paragraph of the story, long enough to be real prose for readers.\n\nSecond embedded paragraph follows with more detail, commas, and a complete thought."}</script>
            </head><body><div id="root"></div></body></html>
            """.trimIndent()
        val article = ArticleExtractor.extract(jsonLd, "https://example.com/js-story")
        val paragraphs = article.blocks.filterIsInstance<ArticleBlock.Paragraph>().map { it.text }
        assertEquals(2, paragraphs.size)
        assertTrue(paragraphs[0].startsWith("First embedded paragraph"))
    }

    @Test
    fun emptyHtmlYieldsEmptyBlocks() {
        val article = ArticleExtractor.extract("<html></html>", "https://example.com/x")
        assertTrue(article.blocks.isEmpty())
    }
}
