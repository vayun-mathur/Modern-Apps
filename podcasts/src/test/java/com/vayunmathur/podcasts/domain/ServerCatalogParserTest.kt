package com.vayunmathur.podcasts.domain

import com.vayunmathur.podcasts.network.Networking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerCatalogParserTest {
    @Test
    fun parsesFirstPartyCatalogAndCategories() {
        val catalogJson =
            """
            {
              "generated_at": "2026-12-27T12:00:00Z",
              "categories": [
                { "id": "technology", "name": "Technology", "show_count": 120 }
              ],
              "shows": [
                {
                  "id": "99pi",
                  "title": "99% Invisible",
                  "author": "Roman Mars",
                  "description": "<p>Design in everyday life.</p>",
                  "artwork_url": "https://static.maproj.org/podcasts/v1/art/99pi.jpg",
                  "categories": ["Design", "Technology"],
                  "language": "en",
                  "latest_episode_at": "2026-12-26T18:00:00Z",
                  "episode_count": 580
                }
              ]
            }
            """.trimIndent()

        assertEquals("2026-12-27T12:00:00Z", ServerCatalogParser.generatedAtStamp(catalogJson))
        val catalog = ServerCatalogParser.parseCatalog(catalogJson, Networking::feedJsonUrl)
        assertNotNull(catalog)
        assertEquals(1, catalog.categories.size)
        assertEquals("Technology", catalog.categories.first().name)
        assertEquals(1, catalog.shows.size)
        val show = catalog.shows.first()
        assertEquals("99pi", show.id)
        assertEquals("https://static.maproj.org/podcasts/v1/feeds/99pi.json", show.feedJsonUrl)
        assertEquals("Design in everyday life.", show.description)
    }

    @Test
    fun parsesFirstPartyFeedSnapshotWithChapters() {
        val feedJson =
            """
            {
              "generated_at": "2026-12-27T12:00:00Z",
              "show": {
                "id": "99pi",
                "title": "99% Invisible",
                "author": "Roman Mars",
                "artwork_url": "https://static.maproj.org/podcasts/v1/art/99pi.jpg"
              },
              "episodes": [
                {
                  "id": "ep-601",
                  "title": "The Hidden Grid",
                  "description": "Power lines and substations.",
                  "audio_url": "https://cdn.example.com/ep601.mp3",
                  "duration_sec": 2415,
                  "published_at": "2026-12-26T18:00:00Z",
                  "episode_number": 601,
                  "season_number": 12,
                  "chapters": [
                    { "title": "Intro", "start_ms": 0 },
                    { "title": "Substations", "start_sec": 180 }
                  ]
                }
              ]
            }
            """.trimIndent()

        val snap = ServerCatalogParser.parseFeedSnapshot(feedJson, Networking::feedJsonUrl)
        assertNotNull(snap)
        assertEquals(1, snap.episodes.size)
        val ep = snap.episodes.first()
        assertEquals("ep-601", ep.guid)
        assertEquals(2_415_000L, ep.durationMs)
        assertEquals(2, ep.chapters.size)
        assertEquals(180_000L, ep.chapters[1].startMs)
    }

    @Test
    fun parsesLatestIndexAndHandlesMalformedJsonGracefully() {
        val latestJson =
            """
            {
              "generated_at": "2026-12-27T12:00:00Z",
              "episodes": [
                {
                  "show_id": "99pi",
                  "id": "ep-601",
                  "title": "The Hidden Grid",
                  "audio_url": "https://cdn.example.com/ep601.mp3",
                  "duration": "40:15"
                }
              ]
            }
            """.trimIndent()
        val latest = ServerCatalogParser.parseLatest(latestJson)
        assertEquals(1, latest.size)
        assertEquals("99pi", latest.first().first)
        assertEquals(2_415_000L, latest.first().second.durationMs)

        assertNull(ServerCatalogParser.parseCatalog("{broken", Networking::feedJsonUrl))
        assertTrue(ServerCatalogParser.parseCategories("[]").isEmpty())
    }
}
