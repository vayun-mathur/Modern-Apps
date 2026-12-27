package com.vayunmathur.podcasts.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RssPodcastParserTest {
    @Test
    fun parsesRss2WithItunesPodcast2AndPodloveChapters() {
        val feed = RssPodcastParser.parse(SAMPLE_RSS_XML)
        assertNotNull(feed)
        assertEquals("Signal & Craft", feed.title)
        assertEquals("Mina Okafor", feed.author)
        assertEquals("Engineering & design stories.", feed.description)
        assertEquals("https://static.maproj.org/podcasts/v1/art/signal.jpg", feed.artworkUrl)
        assertEquals(listOf("Technology", "Design"), feed.categories)
        assertEquals(1, feed.episodes.size)

        val ep = feed.episodes.first()
        assertEquals("ep-42", ep.guid)
        assertEquals("Undersea Fiber", ep.title)
        assertEquals("https://cdn.example.com/ep42.mp3", ep.audioUrl)
        assertEquals(42_000_000L, ep.fileSizeBytes)
        assertEquals(3_723_000L, ep.durationMs)
        assertEquals(3, ep.seasonNumber)
        assertEquals(42, ep.episodeNumber)
        assertEquals("https://cdn.example.com/ep42.chapters.json", ep.chaptersUrl)
        assertTrue(ep.description.contains("First paragraph."))
        assertTrue(ep.description.contains("• Cable ships"))
        assertEquals(2, ep.chapters.size)
        assertEquals("Intro", ep.chapters[0].title)
        assertEquals(330_000L, ep.chapters[0].endMs)
        assertEquals("Deep Trench", ep.chapters[1].title)
        assertEquals(330_000L, ep.chapters[1].startMs)
        assertEquals("https://example.com/trench", ep.chapters[1].url)
    }

    @Test
    fun parsesAtom1FeedWithEnclosureLink() {
        val feed = RssPodcastParser.parse(SAMPLE_ATOM_XML)
        assertNotNull(feed)
        assertEquals("Atom Cast", feed.title)
        assertEquals("Alex Rivera", feed.author)
        assertEquals("https://example.com/logo.png", feed.artworkUrl)
        assertEquals(listOf("Science"), feed.categories)
        assertEquals(1, feed.episodes.size)
        val ep = feed.episodes.first()
        assertEquals("Orbital Mechanics", ep.title)
        assertEquals("https://example.com/ep1.ogg", ep.audioUrl)
        assertEquals("audio/ogg", ep.audioMimeType)
        assertEquals(2_710_000L, ep.durationMs)
        assertTrue(ep.publishedAtMillis > 0L)
    }

    @Test
    fun ignoresMalformedAndEmptyXmlWithoutThrowing() {
        assertNull(RssPodcastParser.parse(""))
        assertNull(RssPodcastParser.parse("not xml at all"))
        val partial =
            RssPodcastParser.parse(
                "<rss><channel><title>Truncated</title><item><title>No Enclosure</title></item></channel>",
            )
        assertNotNull(partial)
        assertEquals("Truncated", partial.title)
        assertTrue(partial.episodes.isEmpty())
    }

    private companion object {
        val SAMPLE_RSS_XML =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"
                 xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
                 xmlns:podcast="https://podcastindex.org/namespace/1.0"
                 xmlns:psc="http://podlove.org/simple-chapters"
                 xmlns:content="http://purl.org/rss/1.0/modules/content/">
              <channel>
                <title>Signal &amp; Craft</title>
                <itunes:author>Mina Okafor</itunes:author>
                <description><![CDATA[<p>Engineering &amp; design stories.</p>]]></description>
                <language>en-us</language>
                <itunes:image href="https://static.maproj.org/podcasts/v1/art/signal.jpg" />
                <itunes:category text="Technology" />
                <itunes:category text="Design" />
                <item>
                  <guid>ep-42</guid>
                  <title>Undersea Fiber</title>
                  <pubDate>Sat, 26 Dec 2026 18:00:00 GMT</pubDate>
                  <itunes:duration>01:02:03</itunes:duration>
                  <itunes:season>3</itunes:season>
                  <itunes:episode>42</itunes:episode>
                  <enclosure url="https://cdn.example.com/ep42.mp3" length="42000000" type="audio/mpeg" />
                  <content:encoded><![CDATA[<p>First paragraph.</p><ul><li>Cable ships</li><li>Repeaters</li></ul>]]></content:encoded>
                  <podcast:chapters url="https://cdn.example.com/ep42.chapters.json" type="application/json+chapters" />
                  <psc:chapters version="1.2">
                    <psc:chapter start="00:00:00.000" title="Intro" />
                    <psc:chapter start="00:05:30" title="Deep Trench" href="https://example.com/trench" />
                  </psc:chapters>
                </item>
              </channel>
            </rss>
            """.trimIndent()

        val SAMPLE_ATOM_XML =
            """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
              <title>Atom Cast</title>
              <subtitle>Clean audio notes</subtitle>
              <author><name>Alex Rivera</name></author>
              <logo>https://example.com/logo.png</logo>
              <category term="Science" />
              <entry>
                <id>tag:example.com,2026:1</id>
                <title>Orbital Mechanics</title>
                <published>2026-12-25T10:30:00Z</published>
                <itunes:duration>45:10</itunes:duration>
                <link rel="enclosure" type="audio/ogg" length="123456" href="https://example.com/ep1.ogg" />
                <summary>Lagrange points explained.</summary>
              </entry>
            </feed>
            """.trimIndent()
    }
}
