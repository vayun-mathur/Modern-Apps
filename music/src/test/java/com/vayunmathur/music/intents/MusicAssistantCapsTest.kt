package com.vayunmathur.music.intents

import com.vayunmathur.library.intents.music.MAX_MUSIC_PLAYLISTS
import com.vayunmathur.library.intents.music.MAX_PLAYLIST_TRACK_TITLES
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.data.Playlist
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the provider-side caps of the music assistant reads: playlist lists
 * stop at 10 names/counts, playlist track windows stop at 10 titles, and
 * now-playing text is truncated to its stated field caps.
 */
class MusicAssistantCapsTest {

    private fun song(id: Long, title: String) = Music(
        id = id, title = title, artist = "Artist", artistId = 1, album = "Album",
        albumId = 7, uri = "content://media/$id", duration = 180_000,
        trackNumber = 1, year = 2020, discNumber = 1,
    )

    @Test
    fun playlistListIsCappedAtTenWithCounts() {
        val playlists = (1L..25L).map { Playlist(id = it, name = "Mix $it") }
        val counts = playlists.associate { it.id to (it.id * 2).toInt() }
        val result = playlistSummaries(playlists, counts, query = "", limit = 99)
        assertEquals(MAX_MUSIC_PLAYLISTS, result.size)
        assertEquals(10, result.size)
        assertEquals("Mix 1", result.first().name)
        assertEquals(2, result.first().trackCount)
    }

    @Test
    fun playlistListFiltersByNameAndClampsLowLimits() {
        val playlists = listOf(Playlist(id = 1, name = "Road Mix"), Playlist(id = 2, name = "Gym"))
        val result = playlistSummaries(playlists, mapOf(1L to 3, 2L to 4), query = "road", limit = 0)
        assertEquals(listOf("Road Mix"), result.map { it.name })
    }

    @Test
    fun playlistTracksAreCappedAtTenTitlesInStoredOrder() {
        val songs = (1L..15L).map { song(it, "Track $it") }
        val result = playlistTracks(playlistId = 5, playlistName = "Mix", songsInOrder = songs, query = "", limit = 99)
        assertEquals(MAX_PLAYLIST_TRACK_TITLES, result.titles.size)
        assertEquals(10, result.titles.size)
        assertEquals(15, result.trackCount)
        assertEquals("Track 1", result.titles.first())
        assertEquals("Track 10", result.titles.last())
    }

    @Test
    fun playlistTracksFilterByTitleQuery() {
        val songs = listOf(song(1, "Alpha"), song(2, "Beta"), song(3, "Alphabet"))
        val result = playlistTracks(playlistId = 5, playlistName = "Mix", songsInOrder = songs, query = "alpha", limit = 10)
        assertEquals(listOf("Alpha", "Alphabet"), result.titles)
        assertEquals(3, result.trackCount)
    }

    @Test
    fun nowPlayingTruncatesAndConvertsToSeconds() {
        val data = nowPlayingData(
            title = "T".repeat(200), artist = "A".repeat(100), album = "B".repeat(100),
            isPlaying = true, positionMs = 65_400, durationMs = 180_000,
        )
        assertEquals(120, data.title!!.length)
        assertEquals(80, data.artist!!.length)
        assertEquals(80, data.album!!.length)
        assertEquals(65L, data.positionSec)
        assertEquals(180L, data.durationSec)
        assertTrue(data.isPlaying)
    }

    @Test
    fun nowPlayingIsEmptyWhenNoTitle() {
        val data = nowPlayingData(
            title = null, artist = null, album = null,
            isPlaying = false, positionMs = 0, durationMs = 0,
        )
        assertEquals(null, data.title)
        assertEquals(null, data.positionSec)
    }
}
