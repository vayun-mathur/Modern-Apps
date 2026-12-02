package com.vayunmathur.openassistant.platform

import com.vayunmathur.library.intents.music.NowPlayingData
import com.vayunmathur.library.intents.music.PlaylistSummaryData
import com.vayunmathur.library.intents.music.PlaylistTracksData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pins the host-side shape of the music tool summaries. */
class MusicSummarizerTest {

    @Test
    fun nowPlayingSummarizesPlayingAndEmpty() {
        assertEquals("Nothing is playing", summarizeNowPlaying(NowPlayingData()))
        val text = summarizeNowPlaying(
            NowPlayingData("Song", "Artist", "Album", isPlaying = true, positionSec = 12, durationSec = 180),
        )
        assertTrue(text.contains("Song"))
        assertTrue(text.contains("playing"))
    }

    @Test
    fun playlistsSummarizeIdsNamesCounts() {
        assertEquals("No playlists found", summarizePlaylists(emptyList()))
        val text = summarizePlaylists(listOf(PlaylistSummaryData(7, "Road Mix", 12)))
        assertTrue(text.contains("playlist_id=7"))
        assertTrue(text.contains("Road Mix"))
        assertTrue(text.contains("12 tracks"))
    }

    @Test
    fun playlistTracksSummarizeTitlesAndMissing() {
        assertEquals("Playlist not found", summarizePlaylistTracks(PlaylistTracksData(9, "", 0, emptyList())))
        val text = summarizePlaylistTracks(PlaylistTracksData(7, "Road Mix", 15, listOf("Alpha", "Beta")))
        assertTrue(text.contains("Road Mix"))
        assertTrue(text.contains("15 tracks"))
        assertTrue(text.contains("Alpha"))
    }
}
