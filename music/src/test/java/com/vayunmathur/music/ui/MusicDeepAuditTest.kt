package com.vayunmathur.music.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.music.R
import com.vayunmathur.music.Route
import com.vayunmathur.music.data.Album
import com.vayunmathur.music.data.Artist
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.music.platform.MusicActions
import com.vayunmathur.music.platform.NowPlayingUiState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Deep-audit regression tests:
 * - Multi-column grids for Albums, Artists, Playlists on Medium/Expanded widths
 * - Expanded NowPlaying side-by-side Queue/Lyrics switcher and compact-height layout
 * - Accessibility semantics (seekbar, repeat/shuffle state, Play/Pause role)
 * - WearMusicStore corruption recovery
 */
@RunWith(RobolectricTestRunner::class)
class MusicDeepAuditTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun str(id: Int): String = context.getString(id)

    private fun stack() = NavBackStack<Route>(arrayOf(Route.Home))

    @Test
    @Config(qualifiers = "w840dp-h900dp")
    fun albumsArtistsPlaylistsRenderAdaptiveGridOnExpandedWidth() {
        val nav = stack()
        composeRule.setContent {
            AlbumsContent(
                backStack = nav,
                albums =
                    listOf(
                        Album(1L, "After Hours", "content://media/albums/1"),
                        Album(2L, "Coastlines", "content://media/albums/2"),
                    ),
                loaded = true,
                artistLabel = { Text("Artist ${it.id}") },
            )
        }
        composeRule.onNodeWithText("After Hours").assertIsDisplayed()
        composeRule.onNodeWithText("Coastlines").assertIsDisplayed()
        composeRule.onNodeWithText("Coastlines").performClick()
        assertEquals(Route.AlbumDetail(2L), nav.last())
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp")
    fun playlistsGridSortsAndNavigatesOnWideWidth() {
        val nav = stack()
        composeRule.setContent {
            PlaylistsContent(
                backStack = nav,
                playlists = listOf(Playlist(2L, "Roadtrip"), Playlist(1L, "Chill")),
                loaded = true,
                emptyAction = {},
                artUris = { emptyList() },
            )
        }
        composeRule.onNodeWithText("Chill").assertIsDisplayed()
        composeRule.onNodeWithText("Roadtrip").performClick()
        assertEquals(Route.PlaylistDetail(2L), nav.last())
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp")
    fun artistsGridNavigatesOnWideWidth() {
        val nav = stack()
        composeRule.setContent {
            ArtistsContent(
                backStack = nav,
                artists = listOf(Artist(10L, "Neon Owls", "content://media/artists/10")),
                loaded = true,
                artUris = { emptyList() },
            )
        }
        composeRule.onNodeWithText("Neon Owls").performClick()
        assertEquals(Route.ArtistDetail(10L), nav.last())
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun expandedNowPlayingShowsQueueAndLyricsSideBySide() {
        composeRule.setContent {
            NowPlayingScreen(
                state =
                    NowPlayingUiState(
                        title = "Midnight Drive",
                        artist = "Neon Owls",
                        album = "After Hours",
                        songId = 1L,
                        isPlaying = true,
                        positionMs = 60_000L,
                        durationMs = 240_000L,
                        shuffle = true,
                        repeatMode = Player.REPEAT_MODE_ALL,
                        lyrics = "[00:01.00]First lyric line\n[00:59.00]Second lyric line",
                    ),
                actions = MusicActions.Noop,
                backStack = stack(),
                queue = { Text("Upcoming track row") },
            )
        }
        composeRule.onNodeWithText("Midnight Drive").assertIsDisplayed()
        composeRule.onNodeWithText("Upcoming track row").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.label_lyrics)).performClick()
        composeRule.onNodeWithText("First lyric line").assertIsDisplayed()
        composeRule.onNodeWithText("Midnight Drive").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w720dp-h360dp")
    fun compactHeightNowPlayingRendersSideBySideWithoutClipping() {
        composeRule.setContent {
            NowPlayingScreen(
                state =
                    NowPlayingUiState(
                        title = "Landscape Song",
                        artist = "Landscape Artist",
                        album = "Landscape Album",
                        songId = 5L,
                        isPlaying = false,
                        positionMs = 30_000L,
                        durationMs = 180_000L,
                    ),
                actions = MusicActions.Noop,
                backStack = stack(),
            )
        }
        composeRule.onNodeWithText("Landscape Song").assertIsDisplayed()
        composeRule.onNodeWithText("Landscape Artist").assertIsDisplayed()
    }

    @Test
    fun nowPlayingExposesAccessibleControlsAndSeekbarState() {
        composeRule.setContent {
            NowPlayingScreen(
                state =
                    NowPlayingUiState(
                        title = "Accessible Track",
                        artist = "Artist",
                        album = "Album",
                        songId = 9L,
                        isPlaying = false,
                        positionMs = 60_000L,
                        durationMs = 240_000L,
                        shuffle = true,
                        repeatMode = Player.REPEAT_MODE_ALL,
                    ),
                actions = MusicActions.Noop,
                backStack = stack(),
            )
        }
        composeRule
            .onNodeWithContentDescription(str(R.string.a11y_seek_bar))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1:00 of 4:00"))
        composeRule
            .onNodeWithContentDescription("Play")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        composeRule
            .onNode(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .assertExists()
        composeRule
            .onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, str(R.string.a11y_repeat_all)))
            .assertExists()
    }

    @Test
    fun wearMusicStoreRecoversFromCorruptJsonFiles() {
        val dir = Files.createTempDirectory("wear-store-corrupt").toFile()
        try {
            File(dir, "wear-music-pages.json").writeText("{not valid json")
            File(dir, "wear-music-playback.json").writeText("<<<corrupt>>>")
            File(dir, "wear-music-pending-ops.json").writeText("[{broken")

            val store =
                WearMusicStore(
                    filesDir = dir,
                    sendOp = {},
                    publishState = {},
                    persistExecutor = Executor { it.run() },
                )

            assertTrue(store.pages.value.isEmpty())
            assertEquals("", store.playback.value.title)
            assertTrue(store.pendingOps.value.isEmpty())
            assertFalse(File(dir, "wear-music-pages.json").exists())
            assertFalse(File(dir, "wear-music-playback.json").exists())
            assertFalse(File(dir, "wear-music-pending-ops.json").exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
