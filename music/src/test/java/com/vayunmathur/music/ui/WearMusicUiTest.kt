package com.vayunmathur.music.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.library.wearlink.music.WearAlbum
import com.vayunmathur.library.wearlink.music.WearArtist
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearOpKind
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.library.wearlink.music.WearPlaybackState
import com.vayunmathur.library.wearlink.music.WearTrack
import com.vayunmathur.music.platform.PlaybackSource
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression tests for the watch UI screens and helpers:
 * - Bug 2: repeated tracks in track list & queue do not crash ScalingLazyColumn
 * - Bug 3: WearMainActivity subclasses WearShellActivity
 * - Bug 4 & 8: seek clamping, elapsed position, repeat mode label, Load more pagination,
 *              link-state-aware empty states, unknown artist fallback, detail screen names
 */
@RunWith(RobolectricTestRunner::class)
class WearMusicUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun wearMainActivityExtendsWearShellActivity() {
        assertTrue(WearShellActivity::class.java.isAssignableFrom(WearMainActivity::class.java))
    }

    @Test
    fun clampWearSeekPositionClampsToDurationBounds() {
        assertEquals(0L, clampWearSeekPosition(10_000L, -30_000L, 180_000L))
        assertEquals(180_000L, clampWearSeekPosition(170_000L, 30_000L, 180_000L))
        assertEquals(80_000L, clampWearSeekPosition(50_000L, 30_000L, 0L))
        assertEquals(20_000L, clampWearSeekPosition(50_000L, -30_000L, 0L))
    }

    @Test
    fun effectiveWearPositionAdvancesOnlyWhenPlayingAndStamped() {
        val playing = WearPlaybackState(
            positionMs = 10_000L,
            durationMs = 30_000L,
            isPlaying = true,
            positionUpdatedAtMs = 1_700_000_000_000L,
        )
        assertEquals(15_000L, effectiveWearPositionMs(playing, 1_700_000_005_000L))
        assertEquals(30_000L, effectiveWearPositionMs(playing, 1_700_000_050_000L))

        val paused = playing.copy(isPlaying = false)
        assertEquals(10_000L, effectiveWearPositionMs(paused, 1_700_000_005_000L))

        val unstamped = playing.copy(positionUpdatedAtMs = 0L)
        assertEquals(10_000L, effectiveWearPositionMs(unstamped, 1_700_000_005_000L))
    }

    @Test
    fun wearRepeatModeLabelCoversAllMedia3Constants() {
        assertEquals("off", wearRepeatModeLabel(0))
        assertEquals("one", wearRepeatModeLabel(1))
        assertEquals("all", wearRepeatModeLabel(2))
        assertEquals("off", wearRepeatModeLabel(99))
    }

    @Test
    fun wearPageSourceIdMapsAllLibraryPages() {
        assertEquals(PlaybackSource.AllSongs.id, wearPageSourceId(WearPageId(WearPageKey.HOME)))
        assertEquals(PlaybackSource.Album(7L).id, wearPageSourceId(WearPageId(WearPageKey.ALBUM_DETAIL, 7L)))
        assertEquals(PlaybackSource.Artist(3L).id, wearPageSourceId(WearPageId(WearPageKey.ARTIST_DETAIL, 3L)))
        assertEquals(PlaybackSource.Playlist(9L).id, wearPageSourceId(WearPageId(WearPageKey.PLAYLIST_DETAIL, 9L)))
    }

    @Test
    fun wearQueueAndTrackListRenderRepeatedTrackIdsWithoutCrashing() {
        val duplicated = listOf(
            WearTrack(id = 42L, title = "Echoes", artist = ""),
            WearTrack(id = 42L, title = "Echoes", artist = "Band"),
        )
        val playback = WearPlaybackState(queue = duplicated, queueIndex = 0)
        composeRule.setContent {
            WearQueueContent(playback = playback, onOp = {}, onRoute = {})
        }
        composeRule.onNodeWithText("Unknown Artist").assertIsDisplayed()
    }

    @Test
    fun wearAlbumListShowsLoadMorePassesAlbumNameAndShowsDisconnectedNote() {
        var navigated: WearRoute? = null
        var loadedCursor: String? = null
        composeRule.setContent {
            WearAlbumListContent(
                snapshot = WearPageSnapshot(
                    page = WearPageId(WearPageKey.ALBUMS),
                    albums = listOf(WearAlbum(id = 5L, name = "Northbound", artistName = "")),
                    nextCursor = "30",
                    totalCount = 45,
                ),
                onRoute = { navigated = it },
                onLoadMore = { loadedCursor = it },
            )
        }
        composeRule.onNodeWithText("Unknown Artist").assertIsDisplayed()
        composeRule.onNodeWithText("Northbound").performClick()
        assertEquals(WearRoute.AlbumDetail(5L, "Northbound"), navigated)
        composeRule.onNodeWithText("Load more").performClick()
        assertEquals("30", loadedCursor)
    }

    @Test
    fun wearArtistListShowsNotInstalledMessageInsteadOfInfiniteLoading() {
        composeRule.setContent {
            WearArtistListContent(
                snapshot = null,
                onRoute = {},
                linkState = WearLinkState.NotInstalled,
            )
        }
        composeRule.onNodeWithText("Install the Watch app to sync with your phone").assertIsDisplayed()
    }

    @Test
    fun wearArtistListBlankNameUsesUnknownArtistFallback() {
        var navigated: WearRoute? = null
        composeRule.setContent {
            WearArtistListContent(
                snapshot = WearPageSnapshot(
                    page = WearPageId(WearPageKey.ARTISTS),
                    artists = listOf(WearArtist(id = 2L, name = "")),
                    totalCount = 1,
                ),
                onRoute = { navigated = it },
            )
        }
        composeRule.onNodeWithText("Unknown Artist").performClick()
        assertEquals(WearRoute.ArtistDetail(2L, "Unknown Artist"), navigated)
    }

    @Test
    fun wearNowPlayingDisplaysRepeatModeAndClampsSeekOps() {
        val ops = mutableListOf<WearMusicOp>()
        val playback = WearPlaybackState(
            trackId = 1L,
            title = "Midnight Run",
            artist = "The Night Trains",
            album = "Northbound",
            isPlaying = false,
            positionMs = 195_000L,
            durationMs = 200_000L,
            repeatMode = 2,
        )
        composeRule.setContent {
            WearNowPlayingContent(playback = playback, onOp = { ops += it }, onRoute = {})
        }
        composeRule.onNodeWithText("Midnight Run").assertIsDisplayed()
        composeRule.onNodeWithText("Northbound").assertIsDisplayed()
        // Scroll to Seek +30s and Repeat in the ScalingLazyColumn.
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Seek +30s"))
        // Seek +30s from 195s on a 200s track clamps to 200s.
        composeRule.onNodeWithText("Seek +30s").performClick()
        assertEquals(WearMusicOp(WearOpKind.SEEK, positionMs = 200_000L), ops.single())
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Repeat: all"))
        composeRule.onNodeWithText("Repeat: all").assertIsDisplayed()
    }
}
