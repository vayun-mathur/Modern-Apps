package com.vayunmathur.music.wear.data

import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearOpKind
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.library.wearlink.music.WearPlaylist
import com.vayunmathur.library.wearlink.music.WearTrack
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression: pending ops were never dropped, so [WearLinkBridge.flushPending]
 * resent every op ever queued on each reconnect — a reflected
 * TOGGLE_PLAY_PAUSE un-paused, SKIP_NEXT skipped again, SEEK jumped back.
 */
class WearPendingOpsTest {

    private val toggle = WearMusicOp(WearOpKind.TOGGLE_PLAY_PAUSE)
    private val skip = WearMusicOp(WearOpKind.SKIP_NEXT)
    private val seek = WearMusicOp(WearOpKind.SEEK, positionMs = 30_000L)
    private val play = WearMusicOp(WearOpKind.PLAY_TRACKS, trackIds = listOf(1L, 2L), startIndex = 1)
    private val addToPlaylist =
        WearMusicOp(WearOpKind.ADD_TO_PLAYLIST, trackIds = listOf(7L), entityId = 42L)
    private val createPlaylist = WearMusicOp(WearOpKind.CREATE_PLAYLIST, text = "Road")

    @Test
    fun playbackReflectionDropsTransportOps() {
        assertEquals(
            emptyList(),
            pendingOpsAfterPlayback(listOf(toggle, skip, seek, play)),
        )
    }

    @Test
    fun playbackReflectionKeepsLibraryOpsInOrder() {
        assertEquals(
            listOf(addToPlaylist, createPlaylist),
            pendingOpsAfterPlayback(listOf(toggle, addToPlaylist, skip, createPlaylist)),
        )
    }

    @Test
    fun playbackReflectionOnEmptyStaysEmpty() {
        assertEquals(emptyList(), pendingOpsAfterPlayback(emptyList()))
    }

    @Test
    fun playlistDetailContainingTrackDropsAddToPlaylist() {
        val snapshot = WearPageSnapshot(
            page = WearPageId(WearPageKey.PLAYLIST_DETAIL, entityId = 42L),
            tracks = listOf(WearTrack(5L, "Other"), WearTrack(7L, "Added")),
        )
        assertEquals(emptyList(), pendingOpsAfterPage(listOf(addToPlaylist), snapshot))
    }

    @Test
    fun playlistDetailMissingTrackOrWrongPlaylistKeepsAddToPlaylist() {
        val missing = WearPageSnapshot(
            page = WearPageId(WearPageKey.PLAYLIST_DETAIL, entityId = 42L),
            tracks = listOf(WearTrack(5L, "Other")),
        )
        val wrongPlaylist = WearPageSnapshot(
            page = WearPageId(WearPageKey.PLAYLIST_DETAIL, entityId = 9L),
            tracks = listOf(WearTrack(7L, "Added")),
        )
        assertEquals(listOf(addToPlaylist), pendingOpsAfterPage(listOf(addToPlaylist), missing))
        assertEquals(listOf(addToPlaylist), pendingOpsAfterPage(listOf(addToPlaylist), wrongPlaylist))
    }

    @Test
    fun playlistListContainingNameDropsCreatePlaylistOnly() {
        val snapshot = WearPageSnapshot(
            page = WearPageId(WearPageKey.PLAYLISTS),
            playlists = listOf(WearPlaylist(3L, "Road")),
        )
        assertEquals(
            listOf(addToPlaylist),
            pendingOpsAfterPage(listOf(createPlaylist, addToPlaylist), snapshot),
        )
        val other = snapshot.copy(playlists = listOf(WearPlaylist(3L, "Sea")))
        assertEquals(listOf(createPlaylist), pendingOpsAfterPage(listOf(createPlaylist), other))
    }

    @Test
    fun unrelatedPageDropsNothing() {
        val snapshot = WearPageSnapshot(
            page = WearPageId(WearPageKey.HOME),
            tracks = listOf(WearTrack(7L, "Added")),
        )
        assertEquals(
            listOf(addToPlaylist, createPlaylist, toggle),
            pendingOpsAfterPage(listOf(addToPlaylist, createPlaylist, toggle), snapshot),
        )
    }
}
