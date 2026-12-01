package com.vayunmathur.music.platform

import com.vayunmathur.music.data.Music
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression test for playlist playback/display order.
 *
 * A playlist's membership rows are its order (the assistant intent and
 * Wear companion play them that way). Filtering the title-sorted library
 * by membership instead reordered every playlist alphabetically on the
 * phone screens and in the car tree.
 */
class PlaylistOrderTest {

    private fun song(id: Long, title: String) = Music(
        id = id, title = title, artist = "Artist", artistId = 1, album = "Album",
        albumId = 7, uri = "content://media/$id", duration = 180_000,
        trackNumber = 1, year = 2020, discNumber = 1,
    )

    // Title-sorted, as MusicRepository.getSongs hands the library over:
    // Alpha(2), Beta(1), Gamma(3).
    private val library = listOf(song(2, "Alpha"), song(1, "Beta"), song(3, "Gamma"))

    @Test
    fun playlistKeepsStoredMembershipOrderNotLibraryTitleOrder() {
        // Stored order: Gamma was added first, then Beta.
        val ordered = playlistSongsInOrder(library, listOf(3L, 1L))
        assertEquals(listOf(3L, 1L), ordered.map { it.id })
        assertEquals(listOf("Gamma", "Beta"), ordered.map { it.title })
    }

    @Test
    fun playlistSkipsMissingIdsAndKeepsFirstPositionOfDuplicates() {
        val ordered = playlistSongsInOrder(library, listOf(3L, 99L, 1L, 3L))
        assertEquals(listOf(3L, 1L), ordered.map { it.id })
    }

    @Test
    fun emptyMembershipGivesEmptyPlaylist() {
        assertTrue(playlistSongsInOrder(library, emptyList()).isEmpty())
        assertTrue(playlistSongsInOrder(emptyList(), listOf(1L)).isEmpty())
    }
}
