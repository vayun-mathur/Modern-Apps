package com.vayunmathur.news.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StructuredArticleExtractorTest {
    @Test
    fun extractsJsonLdGraphNewsArticleWithEntityEncodedBody() {
        val html =
            """
            <html><head><title>Graph Story</title>
            <script type="application/ld+json">
            {
              "@context": "https://schema.org",
              "@graph": [
                {"@type": "BreadcrumbList", "itemListElement": []},
                {
                  "@type": "ReportageNewsArticle",
                  "headline": "Central Bank Cuts Interest Rates",
                  "author": {"@type": "Person", "name": "Alex Rivera"},
                  "articleBody": "The central bank lowered its benchmark rate &mdash; its first cut in two years &mdash; citing cooling inflation.\n\nAnalysts said the move signals renewed confidence in the economy&rsquo;s soft landing."
                }
              ]
            }
            </script></head><body><div id="app"></div></body></html>
            """.trimIndent()
        val extracted = ArticleExtractor.extract(html, "https://example.com/rates")
        assertEquals("Alex Rivera", extracted.byline)
        val paragraphs = extracted.blocks.filterIsInstance<ArticleBlock.Paragraph>().map { it.text }
        assertEquals(2, paragraphs.size)
        assertTrue(paragraphs[0].contains("\u2014 its first cut"))
        assertTrue(paragraphs[1].contains("economy\u2019s soft landing"))
        assertFalse(paragraphs.any { "&mdash;" in it || "&rsquo;" in it })
    }

    @Test
    fun extractsJsonLdLiveBlogPostingUpdates() {
        val html =
            """
            <html><head><meta property="og:title" content="Election Night Live"/></head>
            <body>
            <script type="application/ld+json">
            [{
              "@type": "LiveBlogPosting",
              "headline": "Election Night Live",
              "liveBlogUpdate": [
                {
                  "@type": "BlogPosting",
                  "headline": "Polls close in eastern districts",
                  "articleBody": "Election officials confirmed that voting booths across all eastern districts closed on schedule with record turnout."
                },
                {
                  "@type": "BlogPosting",
                  "headline": "Early count favors coalition",
                  "text": "Initial ballot tallies from rural counties show the governing coalition holding a narrow lead in early returns."
                }
              ]
            }]
            </script></body></html>
            """.trimIndent()
        val extracted = ArticleExtractor.extract(html, "https://example.com/live")
        val headings = extracted.blocks.filterIsInstance<ArticleBlock.Heading>().map { it.text }
        val paragraphs = extracted.blocks.filterIsInstance<ArticleBlock.Paragraph>().map { it.text }
        assertEquals(listOf("Polls close in eastern districts", "Early count favors coalition"), headings)
        assertEquals(2, paragraphs.size)
        assertTrue(paragraphs[0].contains("record turnout"))
        assertTrue(paragraphs[1].contains("governing coalition"))
    }

    @Test
    fun extractsArcFusionGlobalContentWhenDomIsEmpty() {
        val html =
            """
            <html><head><meta property="og:title" content="Transit Expansion Approved"/></head>
            <body><div id="fusion-app"></div>
            <script>
            Fusion.globalContent={"headlines":{"basic":"Transit Expansion Approved"},"content_elements":[
              {"type":"text","content":"City planners approved the new rail corridor linking downtown neighborhoods to the airport with <b>unanimous</b> support."},
              {"type":"header","content":"Construction timeline"},
              {"type":"text","content":"Groundbreaking is scheduled for next spring, with full passenger service expected to begin within four years."},
              {"type":"list","items":[{"content":"Twelve new accessible stations will serve commuter suburbs along the western line."}]}
            ]};
            </script></body></html>
            """.trimIndent()
        val extracted = ArticleExtractor.extract(html, "https://example.com/transit")
        val paragraphs = extracted.blocks.filterIsInstance<ArticleBlock.Paragraph>().map { it.text }
        val headings = extracted.blocks.filterIsInstance<ArticleBlock.Heading>().map { it.text }
        assertEquals(listOf("Construction timeline"), headings)
        assertEquals(3, paragraphs.size)
        assertTrue(paragraphs[0].contains("with unanimous support."))
        assertTrue(paragraphs[2].contains("Twelve new accessible stations"))
    }

    @Test
    fun extractsNextDataHydrationBlocksWhenDomIsShell() {
        val html =
            """
            <html><head><meta property="og:title" content="Solar Grid Milestone"/></head>
            <body><div id="__next"></div>
            <script id="__NEXT_DATA__" type="application/json">
            {
              "props": {
                "pageProps": {
                  "data": {
                    "context": {
                      "elements": [
                        {"type": "paragraph", "fields": [{"value": "Utility-scale solar installations supplied more than half of daytime electricity demand across the region on Friday."}]},
                        {"type": "heading", "fields": [{"value": "Storage capacity expands"}]},
                        {"type": "paragraph", "fields": [{"value": "Grid operators credited newly commissioned battery parks for smoothing evening demand peaks without backup gas plants."}]}
                      ]
                    }
                  }
                }
              }
            }
            </script></body></html>
            """.trimIndent()
        val extracted = ArticleExtractor.extract(html, "https://example.com/solar")
        val paragraphs = extracted.blocks.filterIsInstance<ArticleBlock.Paragraph>().map { it.text }
        val headings = extracted.blocks.filterIsInstance<ArticleBlock.Heading>().map { it.text }
        assertEquals(listOf("Storage capacity expands"), headings)
        assertEquals(2, paragraphs.size)
        assertTrue(paragraphs[0].contains("daytime electricity demand"))
        assertTrue(paragraphs[1].contains("battery parks"))
    }

    @Test
    fun prefersJsonLdOverTruncatedDomAndKeepsRichDomOverFlatJsonLd() {
        val truncatedDomHtml =
            """
            <html><head><meta property="og:title" content="Harbor Bridge Reopens After Repairs"/>
            <script type="application/ld+json">
            {"@type":"NewsArticle","headline":"Harbor Bridge Reopens After Repairs","articleBody":"Commuters returned to the Harbor Bridge early Friday after crews finished replacing the damaged steel suspension cables overnight.\n\nTransportation engineers conducted overnight load tests with heavy trucks before giving safety clearance at dawn.\n\nLocal merchants welcomed the reopening after two weeks of detours cut foot traffic across the waterfront district.\n\nOfficials said permanent structural sensors will now monitor vibration across every span in real time."}
            </script></head>
            <body><article>
            <p>Commuters returned to the Harbor Bridge early Friday after crews finished repairs.</p>
            </article></body></html>
            """.trimIndent()
        val rescued = ArticleExtractor.extract(truncatedDomHtml, "https://example.com/bridge")
        assertEquals(4, rescued.blocks.filterIsInstance<ArticleBlock.Paragraph>().size)

        val richDomHtml =
            """
            <html><head><meta property="og:title" content="Harbor Bridge Reopens After Repairs"/>
            <script type="application/ld+json">
            {"@type":"NewsArticle","headline":"Harbor Bridge Reopens After Repairs","articleBody":"Commuters returned to the Harbor Bridge early Friday after crews finished replacing the damaged steel suspension cables overnight. Transportation engineers conducted overnight load tests with heavy trucks before giving safety clearance at dawn."}
            </script></head>
            <body><article>
            <p>Commuters returned to the Harbor Bridge early Friday after crews finished replacing the damaged steel suspension cables overnight.</p>
            <h2>Safety checks complete</h2>
            <p>Transportation engineers conducted overnight load tests with heavy trucks before giving safety clearance at dawn.</p>
            </article></body></html>
            """.trimIndent()
        val domPreferred = ArticleExtractor.extract(richDomHtml, "https://example.com/bridge")
        assertTrue(domPreferred.blocks.any { it is ArticleBlock.Heading && it.text == "Safety checks complete" })
        assertEquals(2, domPreferred.blocks.filterIsInstance<ArticleBlock.Paragraph>().size)
    }
}
