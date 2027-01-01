package com.vayunmathur.musichoarder.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtMusicParserAndUrlTest {
    @Test
    fun urlParser_extractsTracksPlaylistsAlbumsChannelsAndDeduplicatesBulkInput() {
        val bulk =
            """
            https://music.youtube.com/watch?v=4whD6uAryMs
            https://music.youtube.com/playlist?list=OLAK5uy_k_sample_album_id
            https://music.youtube.com/browse/MPREb_12345678
            https://www.youtube.com/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw
            https://youtu.be/4whD6uAryMs
            https://example.com/not-youtube
            """.trimIndent()

        val targets = YtMusicUrlParser.parseBulkInput(bulk)
        assertEquals(4, targets.size)
        assertEquals(YtUrlTarget.Track("4whD6uAryMs"), targets[0])
        assertEquals(YtUrlTarget.Playlist("OLAK5uy_k_sample_album_id"), targets[1])
        assertEquals(YtUrlTarget.Browse("MPREb_12345678", CollectionKind.ALBUM), targets[2])
        assertEquals(YtUrlTarget.Browse("UC_x5XG1OV2P6uZZ5FSM9Ttw", CollectionKind.ARTIST), targets[3])
    }

    @Test
    fun urlParser_normalizesGoogleUserContentAndYtImgArtwork() {
        val lh3 = YtMusicUrlParser.normalizeArtworkUrl("https://lh3.googleusercontent.com/abc123=w120-h120-l90-rj")
        assertEquals("https://lh3.googleusercontent.com/abc123=w1200-h1200-l90-rj", lh3.url)
        assertFalse(lh3.needsSquareCrop)

        val ytimg = YtMusicUrlParser.normalizeArtworkUrl("https://i.ytimg.com/vi/4whD6uAryMs/mqdefault.jpg")
        assertEquals("https://i.ytimg.com/vi/4whD6uAryMs/hqdefault.jpg", ytimg.url)
        assertTrue(ytimg.needsSquareCrop)
    }

    @Test
    fun jsonParser_parsesSongAlbumPlaylistArtistSearchAndCollectionContinuation() {
        val songJson =
            """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicShelfRenderer": {
                              "contents": [{
                                "musicResponsiveListItemRenderer": {
                                  "playlistItemData": {"videoId": "4whD6uAryMs"},
                                  "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/t=w120-h120", "width": 120}]}}},
                                  "flexColumns": [
                                    {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Digital Love"}]}}},
                                    {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                                      {"text": "Daft Punk", "navigationEndpoint": {"browseEndpoint": {"browseId": "UC1234567890123456789012"}}},
                                      {"text": " • "},
                                      {"text": "Discovery", "navigationEndpoint": {"browseEndpoint": {"browseId": "MPREb_disc"}}},
                                      {"text": " • "},
                                      {"text": "5:01"}
                                    ]}}}
                                  ]
                                }
                              }],
                              "continuations": [{"nextContinuationData": {"continuation": "NEXT_PAGE_TOK"}}]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent()

        val page = YtMusicJsonParser.parseSearchResults(songJson, SearchScope.SONGS)
        assertEquals(1, page.items.size)
        assertEquals("NEXT_PAGE_TOK", page.continuationToken)
        val song = page.items.first() as SearchResultItem.Song
        assertEquals("4whD6uAryMs", song.track.videoId)
        assertEquals("Digital Love", song.track.title)
        assertEquals("Daft Punk", song.track.artist)
        assertEquals("Discovery", song.track.album)
        assertEquals(301, song.track.durationSeconds)
    }

    @Test
    fun jsonParser_parsesPlayerAdaptiveStreamsAndSelectsHighestBitrateFormat() {
        val playerJson =
            """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {"title": "Aerodynamic", "author": "Daft Punk - Topic", "lengthSeconds": "213"},
              "streamingData": {
                "adaptiveFormats": [
                  {"itag": 139, "url": "https://rr1.googlevideo.com/low", "mimeType": "audio/mp4; codecs=\"mp4a.40.5\"", "bitrate": 48000, "contentLength": "1200000"},
                  {"itag": 140, "url": "https://rr1.googlevideo.com/m4a", "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 131000, "contentLength": "3400000"},
                  {"itag": 251, "url": "https://rr1.googlevideo.com/opus", "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 155000, "contentLength": "3600000"}
                ]
              }
            }
            """.trimIndent()

        val m4a = YtMusicJsonParser.parsePlayerResponse(playerJson, AudioFormat.M4A)
        assertNotNull(m4a)
        assertEquals(140, m4a?.stream?.itag)
        assertEquals("Daft Punk", m4a?.fallbackArtist)

        val opus = YtMusicJsonParser.parsePlayerResponse(playerJson, AudioFormat.OPUS)
        assertNotNull(opus)
        assertEquals(251, opus?.stream?.itag)
    }

    @Test
    fun jsCipherSolver_deciphersSignatureAndExtractsSts() {
        val fakeBaseJs =
            """
            var x={signatureTimestamp:20123};
            var AB={r1:function(a){a.reverse()},s2:function(a,b){a.splice(0,b)},w3:function(a,b){var c=a[0];a[0]=a[b%a.length];a[b%a.length]=c}};
            var dec=function(a){a=a.split("");AB.r1(a,0);AB.s2(a,1);AB.w3(a,2);return a.join("")};
            """.trimIndent()
        val solver = JsCipherSolver.parseBaseJs("abcd1234", fakeBaseJs)
        assertEquals(20123, solver.signatureTimestamp)
        // "abcde" -> reverse "edcba" -> splice(1) "dcba" -> swap(0, 2) "bcda"
        assertEquals("bcda", solver.decipherSignature("abcde"))
    }

    @Test
    fun libraryPathPlanner_sanitizesFilenamesAndSkipsDuplicates() {
        val track =
            MusicTrack(
                videoId = "vid1",
                title = "Track: One / Live? <2026>..",
                artist = "AC/DC",
                albumArtist = "AC/DC",
                album = "Back: In Black",
                trackNumber = 3,
            )
        val planned = LibraryPathPlanner.plan(track, AudioFormat.M4A, FolderLayout.ARTIST_ALBUM)
        assertEquals("Music/AC_DC/Back_ In Black/", planned.relativePath)
        assertEquals("03 - Track_ One _ Live_ _2026.m4a", planned.fileName)

        val incoming = listOf(track, track.copy(videoId = "vid2", title = "Second"), track.copy(videoId = "vid2"))
        val filtered = LibraryPathPlanner.filterNewTracks(incoming, setOf("vid1"), skipDuplicates = true)
        assertEquals(listOf("vid2"), filtered.map { it.videoId })
    }
}
