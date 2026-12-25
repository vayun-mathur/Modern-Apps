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
        val links =
            (1..30).joinToString("") {
                "<p><a href=\"https://example.com/$it\">Subscribe offer link number $it for more</a></p>"
            }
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

    @Test
    fun aggregatesMultiSiblingBbcStyleTextBlocksSkippingAdsAndBylineBlock() {
        val bbcHtml =
            """
            <html><head><meta property="og:title" content="Bridge Reopens After Storm"/></head>
            <body><main><article>
              <div data-component="byline-block"><p>Jane Smith, Transport correspondent and John Doe, News reporter</p></div>
              <div data-component="text-block"><p>The main coastal bridge reopened to morning traffic after engineers cleared storm debris overnight.</p></div>
              <div class="advert-slot"><p>Advertisement</p></div>
              <div data-component="text-block"><p>Commuters faced two-hour detours on Thursday while wind speeds exceeded safety limits across the estuary.</p></div>
              <aside><p>Related links rail with unrelated headlines that must never enter the extracted story body.</p></aside>
              <div data-component="text-block"><p>Rail services resumed on a regular timetable shortly after sunrise, regional operators confirmed.</p></div>
            </article></main></body></html>
            """.trimIndent()
        val article = ArticleExtractor.extract(bbcHtml, "https://example.com/bridge")
        val paragraphs = article.blocks.filterIsInstance<ArticleBlock.Paragraph>().map { it.text }
        assertEquals(3, paragraphs.size)
        assertTrue(paragraphs[0].startsWith("The main coastal bridge"))
        assertTrue(paragraphs[2].startsWith("Rail services resumed"))
        assertFalse(paragraphs.any { "correspondent" in it || "Related links" in it })
    }

    @Test
    fun preservesInlineTagSpacingWithoutSpuriousSpacesBeforePunctuation() {
        val inlineHtml =
            """
            <html><head><meta property="og:title" content="Inline Spacing"/></head>
            <body><article>
              <p>The <a href="https://example.com/p">president</a>'s <em>economic</em> plan, praised by <b>U.S.</b>-based firms, passed on Friday.</p>
              <p>Analysts called the vote (<strong>58-42</strong>) a decisive milestone for infrastructure funding across the region.</p>
            </article></body></html>
            """.trimIndent()
        val article = ArticleExtractor.extract(inlineHtml, "https://example.com/inline")
        val paragraphs = article.blocks.filterIsInstance<ArticleBlock.Paragraph>().map { it.text }
        assertEquals(
            "The president's economic plan, praised by U.S.-based firms, passed on Friday.",
            paragraphs[0],
        )
        assertEquals(
            "Analysts called the vote (58-42) a decisive milestone for infrastructure funding across the region.",
            paragraphs[1],
        )
    }

    @Test
    fun autoClosesUnclosedParagraphBeforeEmbeddedAdOrWidgetDiv() {
        val htmlWithNestedDiv =
            """
            <html><head><meta property="og:title" content="Phone Launch"/></head>
            <body><div class="article-body">
              <p>The upcoming smartphone launches next week with a redesigned rear camera module and longer battery life.<div class="ad-placeholder"><span class="ad-text">Advertisement</span></div></p>
              <p>Retailers confirmed pre-orders will open simultaneously across major online stores starting Monday morning.<div class="in-article-games"><a href="/games">Daily Puzzle Games</a></div></p>
            </div></body></html>
            """.trimIndent()
        val article = ArticleExtractor.extract(htmlWithNestedDiv, "https://example.com/phone")
        val paragraphs = article.blocks.filterIsInstance<ArticleBlock.Paragraph>().map { it.text }
        assertEquals(2, paragraphs.size)
        assertTrue(paragraphs[0].endsWith("battery life."))
        assertFalse(paragraphs[0].contains("Advertisement"))
        assertFalse(paragraphs[1].contains("Daily Puzzle Games"))
    }

    @Test
    fun keepsMeteredPaywallClassParagraphsAndBloxSubscriberDivs() {
        val meteredHtml =
            """
            <html><head><meta property="og:title" content="Nordic Airspace Incident"/></head>
            <body class="fixed-scroll-nav"><article>
              <div id="article-body" itemprop="articleBody" class="asset-content subscriber-premium">
                <div class="subscriber-preview"><p>Officials confirmed fighter jets intercepted an unidentified cruise missile near the eastern border on Friday.</p></div>
                <div class="subscriber-only" style="display:none"><p class="paywall">Investigators recovered debris in a forested area and began technical analysis with allied defense agencies.</p></div>
                <p class="paywall">The prime minister emphasized that regional air defenses operated smoothly throughout the brief alert.</p>
              </div>
            </article></body></html>
            """.trimIndent()
        val article = ArticleExtractor.extract(meteredHtml, "https://example.com/nordic")
        val paragraphs = article.blocks.filterIsInstance<ArticleBlock.Paragraph>().map { it.text }
        assertEquals(3, paragraphs.size)
        assertTrue(paragraphs[1].contains("recovered debris"))
        assertTrue(paragraphs[2].contains("prime minister"))
    }

    @Test
    fun extractsReactStreamingSsrHiddenSuspenseBoundaryAndLeafProseDivs() {
        val ssrHtml =
            """
            <html><head><meta property="og:title" content="Sassari Transfer News"/></head>
            <body>
              <div hidden id="S:2"><main><div id="article-blocks">
                <div class="paragraph-content">Sassari opened winter transfer talks after Wednesday's defeat, seeking an experienced guard for the stretch run.</div>
                <div class="paragraph-content">Club executives met with the coaching staff on Thursday morning to review roster options before the deadline.</div>
              </div></main></div>
            </body></html>
            """.trimIndent()
        val article = ArticleExtractor.extract(ssrHtml, "https://example.com/sassari")
        val paragraphs = article.blocks.filterIsInstance<ArticleBlock.Paragraph>().map { it.text }
        assertEquals(2, paragraphs.size)
        assertTrue(paragraphs[0].contains("winter transfer talks"))
        assertTrue(paragraphs[1].contains("coaching staff"))
    }

    @Test
    fun keepsShortCjkParagraphsAndDropsConsentModalAndLegalFooter() {
        val koHtml =
            """
            <html><head><meta property="og:title" content="한예슬 근황 공개"/></head>
            <body>
              <div class="prompt-to-accept"><p>We use cookies for profiling and advertising. Accept all cookies to continue reading today.</p></div>
              <div class="article-body">
                <p>배우 한예슬이 남편과 함께한 크리스마스 일상을 공개해 팬들의 관심을 모았다.</p>
                <p>한편, 한예슬은 최근 임신설을 부인한 바 있다.</p>
                <p>무단전재 및 재배포 금지</p>
              </div>
              <div class="about-sec"><p>This newspaper was founded in 2003 to serve readers around the globe with daily coverage.</p></div>
            </body></html>
            """.trimIndent()
        val article = ArticleExtractor.extract(koHtml, "https://example.com/ko")
        val paragraphs = article.blocks.filterIsInstance<ArticleBlock.Paragraph>().map { it.text }
        assertEquals(2, paragraphs.size)
        assertTrue(paragraphs[1].contains("임신설을 부인한"))
        assertFalse(paragraphs.any { "cookies" in it || "무단전재" in it || "founded in 2003" in it })
    }

    @Test
    fun keepsLegitimateProseMentioningSignUpOrAdvertisement() {
        val newsHtml =
            """
            <html><head><meta property="og:title" content="Storm Alerts"/></head>
            <body><article>
              <p>Emergency officials urged coastal residents to sign up for flood alerts before Friday's heavy rainfall arrives.</p>
              <p>Critics described the municipal billboard campaign as an advertisement for the mayor's re-election bid next autumn.</p>
            </article></body></html>
            """.trimIndent()
        val article = ArticleExtractor.extract(newsHtml, "https://example.com/alerts")
        assertEquals(2, article.blocks.filterIsInstance<ArticleBlock.Paragraph>().size)
    }

    @Test
    fun discoversAdvertisedAmpHtmlLinkInEitherAttributeOrder() {
        val html1 = """<html><head><link rel="amphtml" href="/news/story/amp"></head><body></body></html>"""
        assertEquals(
            "https://example.com/news/story/amp",
            ArticleExtractor.findAmpHtmlUrl(html1, "https://example.com/news/story"),
        )
        val html2 =
            """<html><head><link href="https://amp.example.com/story?a=1&amp;b=2" rel="amphtml"></head><body></body></html>"""
        assertEquals(
            "https://amp.example.com/story?a=1&b=2",
            ArticleExtractor.findAmpHtmlUrl(html2, "https://example.com/story"),
        )
    }
}
