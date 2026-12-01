package com.vayunmathur.music.sync

import com.vayunmathur.music.data.Music
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression test: a Wear "play album" (and the watch album page) played/listed
 * an album in the library's title order instead of disc/track order.
 *
 * Exact failing input before the fix: title-sorted library
 * [Bravo(disc1,track2), Alpha(disc2,track1), Zulu(disc1,track1)] for album 7 —
 * filtering it played Bravo, Alpha, Zulu. Every other album consumer (phone
 * album screen, assistant intent, car tree, up-next queue) plays Zulu, Bravo,
 * Alpha.
 */
class WearAlbumOrderTest {

    private fun song(
        id: Long,
        title: String,
        albumId: Long = 7,
        disc: Int = 1,
        track: Int = 0,
    ) = Music(
        id = id, title = title, artist = "Artist", artistId = 1, album = "Album",
        albumId = albumId, uri = "content://media/$id", duration = 180_000,
        trackNumber = track, year = 2020, discNumber = disc,
    )

    // Title-sorted, as MusicRepository hands the library over.
    private val library = listOf(
        song(3, "Bravo", disc = 1, track = 2),
        song(2, "Alpha", disc = 2, track = 1),
        song(1, "Zulu", disc = 1, track = 1),
        song(9, "Other album", albumId = 8),
    )

    @Test
    fun albumTracksAreInDiscTrackOrderNotTitleOrder() {
        val tracks = WearMusicSync.wearAlbumTracks(library, albumId = 7)
        assertEquals(listOf(1L, 3L, 2L), tracks.map { it.id })
    }

    @Test
    fun albumTracksExcludeOtherAlbumsAndHandleEmpty() {
        assertEquals(listOf(9L), WearMusicSync.wearAlbumTracks(library, albumId = 8).map { it.id })
        assertTrue(WearMusicSync.wearAlbumTracks(library, albumId = 99).isEmpty())
        assertTrue(WearMusicSync.wearAlbumTracks(emptyList(), albumId = 7).isEmpty())
    }

    @Test
    fun albumTracksBreakTrackTiesByTitle() {
        val tied = listOf(
            song(5, "Beta", disc = 1, track = 1),
            song(4, "Alpha", disc = 1, track = 1),
        )
        assertEquals(listOf(4L, 5L), WearMusicSync.wearAlbumTracks(tied, albumId = 7).map { it.id })
    }
}
