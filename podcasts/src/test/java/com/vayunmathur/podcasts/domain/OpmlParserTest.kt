package com.vayunmathur.podcasts.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpmlParserTest {
    @Test
    fun parsesNestedFoldersDeduplicatesAndRejectsNonHttp() {
        val opml =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <opml version="2.0">
              <head><title>My Feeds</title></head>
              <body>
                <outline text="Technology">
                  <outline type="rss" text="Signal &amp; Craft" xmlUrl="https://example.com/signal.xml" htmlUrl="https://example.com" />
                  <outline type="rss" title="Duplicate" xmlUrl="https://example.com/signal.xml" />
                  <outline type="rss" text="Unsafe" xmlUrl="file:///etc/passwd" />
                </outline>
                <outline type="rss" text="History Daily" xmlUrl="https://example.com/history.rss" />
              </body>
            </opml>
            """.trimIndent()

        val feeds = OpmlParser.parse(opml)
        assertEquals(2, feeds.size)
        assertEquals("Signal & Craft", feeds[0].title)
        assertEquals("https://example.com/signal.xml", feeds[0].xmlUrl)
        assertEquals("Technology", feeds[0].category)
        assertEquals("History Daily", feeds[1].title)
        assertEquals(null, feeds[1].category)
    }

    @Test
    fun exportsAndRoundTripsSpecialCharacters() {
        val original =
            listOf(
                OpmlFeed("Q&A \"Daily\"", "https://example.com/qa.xml", "https://example.com/qa"),
                OpmlFeed("Books & Ideas", "https://example.com/books.rss"),
            )
        val xml = OpmlParser.export(original, "Podcasts Export")
        assertTrue(xml.contains("<opml version=\"2.0\">"))
        val roundTripped = OpmlParser.parse(xml)
        assertEquals(2, roundTripped.size)
        assertEquals("Q&A \"Daily\"", roundTripped[0].title)
        assertEquals("https://example.com/qa.xml", roundTripped[0].xmlUrl)
        assertEquals("Books & Ideas", roundTripped[1].title)
    }
}
