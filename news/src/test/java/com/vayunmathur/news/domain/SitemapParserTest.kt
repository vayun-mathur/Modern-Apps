package com.vayunmathur.news.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SitemapParserTest {
    @Test
    fun newsUrlsetParsesTitleDateKeywordsAndImage() {
        val xml =
            """
            <urlset xmlns:news="http://www.google.com/schemas/sitemap-news/0.9"
                    xmlns:image="http://www.google.com/schemas/sitemap-image/1.1">
              <url><loc>https://example.com/a1</loc>
                <news:news><news:publication><news:name>Ex</news:name><news:language>en</news:language></news:publication>
                <news:publication_date>2026-11-23T10:00:00+00:00</news:publication_date>
                <news:title>First &amp; Foremost</news:title><news:keywords>alpha, beta</news:keywords></news:news>
                <image:image><image:loc>https://example.com/a1.jpg</image:loc></image:image></url>
              <url><loc>https://example.com/a2</loc><lastmod>2026-11-22T09:00:00Z</lastmod></url>
            </urlset>
            """.trimIndent()
        val parsed = SitemapParser.parse(xml, "ex")
        assertEquals(2, parsed.articles.size)
        val first = parsed.articles[0]
        assertEquals("First & Foremost", first.title)
        assertEquals(listOf("alpha", "beta"), first.keywords)
        assertEquals("https://example.com/a1.jpg", first.imageUrl)
        assertTrue(first.publishedAtMillis > 0L)
        assertEquals("https://example.com/a2", parsed.articles[1].title)
    }

    @Test
    fun sitemapIndexYieldsChildren() {
        val xml =
            """
            <sitemapindex><sitemap><loc>https://example.com/s1.xml</loc></sitemap>
            <sitemap><loc>https://example.com/s2.xml</loc></sitemap></sitemapindex>
            """.trimIndent()
        val parsed = SitemapParser.parse(xml, "ex")
        assertEquals(listOf("https://example.com/s1.xml", "https://example.com/s2.xml"), parsed.childSitemaps)
        assertTrue(parsed.articles.isEmpty())
    }

    @Test
    fun rssItemsParse() {
        val xml =
            """
            <rss><channel><item><title>Story</title><link>https://example.com/s</link>
            <pubDate>Mon, 23 Nov 2026 10:00:00 GMT</pubDate></item></channel></rss>
            """.trimIndent()
        val parsed = SitemapParser.parse(xml, "ex")
        assertEquals(1, parsed.articles.size)
        assertEquals("Story", parsed.articles[0].title)
        assertTrue(parsed.articles[0].publishedAtMillis > 0L)
    }

    @Test
    fun rdfRssItemsWithRdfAboutAttributeParse() {
        // RSS 1.0/RDF (e.g. tagesschau's newsticker.rdf, in the catalog):
        // every <item> carries an rdf:about attribute, and the channel
        // carries an <items> table of contents that is not an item.
        val xml =
            """
            <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"
                     xmlns:dc="http://purl.org/dc/elements/1.1/">
              <channel rdf:about="https://example.com/"><title>Example</title>
                <items><rdf:Seq><rdf:li rdf:resource="https://example.com/a"/></rdf:Seq></items>
              </channel>
              <item rdf:about="https://example.com/a"><title>Story A</title>
                <link>https://example.com/a</link><dc:date>2026-11-23T10:00:00Z</dc:date></item>
              <item rdf:about="https://example.com/b"><title>Story B</title>
                <link>https://example.com/b</link><dc:date>2026-11-23T09:00:00Z</dc:date></item>
            </rdf:RDF>
            """.trimIndent()
        val parsed = SitemapParser.parse(xml, "tagesschau")
        assertEquals(listOf("Story A", "Story B"), parsed.articles.map { it.title })
        assertEquals(
            listOf("https://example.com/a", "https://example.com/b"),
            parsed.articles.map { it.url },
        )
        assertTrue(parsed.articles.all { it.publishedAtMillis > 0L })
    }

    @Test
    fun atomEntriesWithAttributesParse() {
        val xml =
            """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry xml:lang="en"><title>Atom Story</title>
                <link href="https://example.com/atom-a"/>
                <published>2026-11-23T10:00:00Z</published></entry>
            </feed>
            """.trimIndent()
        val parsed = SitemapParser.parse(xml, "ex")
        assertEquals(1, parsed.articles.size)
        assertEquals("Atom Story", parsed.articles[0].title)
        assertEquals("https://example.com/atom-a", parsed.articles[0].url)
        assertTrue(parsed.articles[0].publishedAtMillis > 0L)
    }

    @Test
    fun bbcSizeUrlsetParsesWithinBound() {
        // Regression for the 2026-11-23 ANR: the old whole-document regex
        // findAll burned 22s of main-thread CPU on a sitemap this size.
        val xml =
            buildString {
                append("<urlset xmlns:news=\"http://www.google.com/schemas/sitemap-news/0.9\">")
                repeat(996) { i ->
                    append("<url><loc>https://example.com/a").append(i).append("</loc>")
                    append("<news:news><news:publication_date>2026-11-23T10:00:00+00:00</news:publication_date>")
                    append("<news:title>Story ").append(i).append("</news:title></news:news></url>")
                }
                append("</urlset>")
            }
        val startedNanos = System.nanoTime()
        val parsed = SitemapParser.parse(xml, "bbc")
        val elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000
        assertEquals(996, parsed.articles.size)
        assertEquals("Story 995", parsed.articles.last().title)
        assertTrue(elapsedMs < 2_000, "996-URL parse took ${elapsedMs}ms, bound is 2000ms")
    }

    @Test
    fun malformedInputNeverThrows() {
        assertTrue(SitemapParser.parse("not xml at all", "ex").articles.isEmpty())
        assertTrue(SitemapParser.parse("", "ex").articles.isEmpty())
    }
}
