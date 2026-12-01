package com.vayunmathur.music.ui

import com.vayunmathur.music.data.Music
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression tests for [queueOriginSongs], the queue panel's "up next" slice.
 *
 * The bug pinned here: with origin [1, 2, 3] and song 3 (the last one)
 * playing, the upcoming slice is empty, and the old `ifEmpty { origin }`
 * fallback replaced that empty slice with the whole origin — so at the end
 * of every queue the panel showed every already-played song as upcoming.
 * The fallback exists only for the *unknown* current song (null or not in
 * the origin), where showing the origin beats an empty panel.
 */
class NowPlayingQueueOriginTest {

    private fun song(id: Long, title: String, albumId: Long = 21L, artistId: Long = 11L) = Music(
        id = id,
        title = title,
        artist = "Artist",
        artistId = artistId,
        album = "Album",
        albumId = albumId,
        uri = "content://media/external/audio/media/$id",
        duration = 180_000L,
        trackNumber = id.toInt(),
        year = 2020,
        discNumber = 1,
    )

    private val songs = listOf(
        song(1L, "Alpha"),
        song(2L, "Beta"),
        song(3L, "Gamma"),
    )

    @Test
    fun lastSongInQueueHasNoUpcomingSongs() {
        val origin = queueOriginSongs(songs, emptyList(), sourceId = null, currentSongId = 3L)
        assertTrue(origin.songs.isEmpty(), "queue end must show nothing upcoming, was ${origin.songs.map { it.id }}")
    }

    @Test
    fun lastSongOfAlbumAndPlaylistOriginsHaveNoUpcomingSongs() {
        val album = queueOriginSongs(songs, emptyList(), sourceId = "album_21", currentSongId = 3L)
        assertTrue(album.songs.isEmpty())
        val playlist = queueOriginSongs(songs, listOf(1L, 2L, 3L), sourceId = "playlist_7", currentSongId = 3L)
        assertTrue(playlist.songs.isEmpty())
    }

    @Test
    fun upcomingAfterMiddleSongExcludesPlayedAndCurrent() {
        val origin = queueOriginSongs(songs, emptyList(), sourceId = null, currentSongId = 1L)
        // All-songs origin is title-sorted (Alpha, Beta, Gamma).
        assertEquals(listOf(2L, 3L), origin.songs.map { it.id })
    }

    @Test
    fun unknownOrAbsentCurrentSongStillShowsWholeOrigin() {
        val absent = queueOriginSongs(songs, emptyList(), sourceId = null, currentSongId = null)
        assertEquals(listOf(1L, 2L, 3L), absent.songs.map { it.id })
        val stale = queueOriginSongs(songs, emptyList(), sourceId = null, currentSongId = 99L)
        assertEquals(listOf(1L, 2L, 3L), stale.songs.map { it.id })
    }
}
