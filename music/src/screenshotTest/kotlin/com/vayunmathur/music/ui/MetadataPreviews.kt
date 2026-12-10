package com.vayunmathur.music.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.net.toUri
import androidx.media3.common.Player
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Scaffold
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.music.Route
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.data.Album
import com.vayunmathur.music.data.Artist
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.ui.components.MusicTabsBar
import com.vayunmathur.music.ui.dialogs.AddToPlaylistDialogContent
import com.vayunmathur.music.ui.dialogs.CreatePlaylistDialog
import com.vayunmathur.music.ui.dialogs.DeletePlaylistDialogContent
import com.vayunmathur.music.ui.dialogs.RenamePlaylistDialogContent
import com.vayunmathur.music.ui.components.NowPlayingBar
import com.vayunmathur.music.platform.AlbumDetailUiState
import com.vayunmathur.music.platform.MusicActions
import com.vayunmathur.music.platform.NowPlayingUiState
import com.vayunmathur.music.platform.SongsUiState

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Expanded desktop window for the wide player+queue layout. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=420"

/**
 * Store listing images for `:music`. See `common-conventions-preview-metadata`.
 *
 * Each preview needs @PreviewTest as well as @Preview: @Preview alone renders in Studio but
 * is not collected as a screenshot test. Previews must also be class members, not top-level
 * functions. Order comes from the function names (Preview1…, Preview2…).
 *
 * Nothing here touches MediaStore. The sample tracks carry plausible `content://` URIs
 * because the screens build MediaItems from them, but [com.vayunmathur.music.platform.AlbumArt]
 * short-circuits to its placeholder under `LocalInspectionMode`, so no thumbnail is ever
 * read off the device — which is also why the artwork tiles render as glyphs rather than
 * covers.
 */
class MetadataPreviews {

    private fun song(
        id: Long,
        title: String,
        artist: String,
        artistId: Long,
        album: String,
        albumId: Long,
        durationMs: Long,
        trackNumber: Int,
    ) = Music(
        id = id,
        title = title,
        artist = artist,
        artistId = artistId,
        album = album,
        albumId = albumId,
        uri = "content://media/external/audio/media/$id",
        duration = durationMs,
        trackNumber = trackNumber,
        year = 2024,
    )

    private val library = listOf(
        song(1, "Midnight Drive", "The Neon Owls", 10, "After Hours", 100, 254_000, 1),
        song(2, "Golden Hour", "The Neon Owls", 10, "After Hours", 100, 211_000, 2),
        song(3, "Paper Planes", "Marina Vale", 11, "Coastlines", 101, 187_000, 1),
        song(4, "Coastlines", "Marina Vale", 11, "Coastlines", 101, 232_000, 2),
        song(5, "Slow Mornings", "Kite & Ember", 12, "Homebound", 102, 199_000, 1),
        song(6, "City Lights", "Kite & Ember", 12, "Homebound", 102, 243_000, 2),
        song(7, "Wildflower", "June Sparrow", 13, "Meadow", 103, 176_000, 1),
        song(8, "Riptide Blue", "June Sparrow", 13, "Meadow", 103, 268_000, 2),
    )

    private val nowPlaying = NowPlayingUiState(
        title = "Midnight Drive",
        artist = "The Neon Owls",
        album = "After Hours",
        artworkUri = "content://media/external/audio/albumart/100".toUri(),
        isPlaying = true,
        positionMs = 96_000,
        durationMs = 254_000,
        shuffle = true,
        repeatMode = Player.REPEAT_MODE_ALL,
        artistId = 10,
        albumId = 100,
        sourceId = "all_songs",
        sourceName = "All Songs",
    )

    private val backStack = NavBackStack<Route>(arrayOf(Route.Home))

    /**
     * The docked mini player. [NowPlayingBar] takes plain values now rather than a `Player`, so the
     * preview feeds it straight from [nowPlaying] - no fake player needed. Shared keys are off:
     * there is no navigation here to morph into.
     */
    @Composable
    private fun PreviewNowPlayingBar() {
        NowPlayingBar(
            songId = nowPlaying.songId,
            title = nowPlaying.title,
            artist = nowPlaying.artist,
            artworkUri = nowPlaying.artworkUri,
            isPlaying = nowPlaying.isPlaying,
            owsSharedKeys = false,
            onOpen = {},
            onTogglePlayPause = {},
            onSkipNext = {},
        )
    }

    /**
     * The tab scaffolding [MusicTabsScreen] puts around every tab: the mini player docked
     * over the four-tab bar. Rebuilt here rather than reused because the real one owns a
     * pager and kicks off a MediaStore sync.
     */
    @Composable
    private fun Tabbed(selectedTab: Int, content: @Composable () -> Unit) {
        DynamicTheme(darkTheme = true) {
            Scaffold(
                bottomBar = {
                    Column(Modifier.fillMaxWidth()) {
                        PreviewNowPlayingBar()
                        MusicTabsBar(selectedTab = selectedTab, onSelectTab = {})
                    }
                },
            ) { padding ->
                Box(Modifier.padding(bottom = padding.calculateBottomPadding())) { content() }
            }
        }
    }

    @PreviewTest
    @Preview(name = "1-home", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Songs() {
        Tabbed(selectedTab = 0) {
            SongsScreen(
                state = SongsUiState(songs = library, playingSongId = 1),
                actions = MusicActions.Noop,
                backStack = backStack,
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-song", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2NowPlaying() {
        DynamicTheme(darkTheme = true) {
            NowPlayingScreen(
                state = nowPlaying,
                actions = MusicActions.Noop,
                backStack = backStack,
            )
        }
    }

    @PreviewTest
    @Preview(name = "6-album-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Album() {
        DynamicTheme(darkTheme = true) {
            AlbumDetailContent(
                state = AlbumDetailUiState(
                    albumId = 100,
                    name = "After Hours",
                    artUri = "content://media/external/audio/albumart/100".toUri(),
                    artistName = "The Neon Owls",
                    artistId = 10,
                    info = "2024 • 8 songs • 29:10",
                    tracks = listOf(
                        song(1, "Midnight Drive", "The Neon Owls", 10, "After Hours", 100, 254_000, 1),
                        song(2, "Golden Hour", "The Neon Owls", 10, "After Hours", 100, 211_000, 2),
                        song(9, "Long Way Home", "The Neon Owls", 10, "After Hours", 100, 198_000, 3),
                        song(10, "Static Bloom", "The Neon Owls", 10, "After Hours", 100, 226_000, 4),
                        song(11, "Neon Rain", "The Neon Owls", 10, "After Hours", 100, 241_000, 5),
                        song(12, "Afterglow", "The Neon Owls", 10, "After Hours", 100, 220_000, 6),
                    ),
                    playingSongId = 1,
                ),
                actions = MusicActions.Noop,
                backStack = backStack,
                bottomBar = { PreviewNowPlayingBar() },
            )
        }
    }

    @PreviewTest
    @Preview(name = "13-song-expanded", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview4Expanded() {
        DynamicTheme(darkTheme = true) {
            NowPlayingWideLayout(
                player = {
                    NowPlayingScreen(
                        state = nowPlaying,
                        actions = MusicActions.Noop,
                        backStack = backStack,
                    )
                },
                queue = {
                    SongsScreen(
                        state = SongsUiState(songs = library, playingSongId = 1),
                        actions = MusicActions.Noop,
                        backStack = backStack,
                    )
                },
            )
        }
    }

    private val albums = listOf(
        Album(100, "After Hours", "content://media/external/audio/albumart/100"),
        Album(101, "Coastlines", "content://media/external/audio/albumart/101"),
        Album(102, "Homebound", "content://media/external/audio/albumart/102"),
        Album(103, "Meadow", "content://media/external/audio/albumart/103"),
    )

    private val artists = listOf(
        Artist(10, "The Neon Owls", "content://media/external/audio/artists/10"),
        Artist(11, "Marina Vale", "content://media/external/audio/artists/11"),
        Artist(12, "Kite & Ember", "content://media/external/audio/artists/12"),
        Artist(13, "June Sparrow", "content://media/external/audio/artists/13"),
    )

    private val playlists = listOf(
        Playlist(1, "Driving"),
        Playlist(2, "Morning"),
        Playlist(3, "Focus"),
    )

    @PreviewTest
    @Preview(name = "2-albums", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun PreviewAlbums() {
        Tabbed(selectedTab = 1) {
            AlbumsContent(
                backStack = backStack,
                albums = albums,
                loaded = true,
                artistLabel = { album ->
                    com.vayunmathur.library.ui.Text(
                        when (album.id) {
                            100L -> "The Neon Owls"
                            101L -> "Marina Vale"
                            102L -> "Kite & Ember"
                            else -> "June Sparrow"
                        },
                    )
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-artists", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun PreviewArtists() {
        Tabbed(selectedTab = 2) {
            ArtistsContent(
                backStack = backStack,
                artists = artists,
                loaded = true,
                artUris = { emptyList() },
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-playlists", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun PreviewPlaylists() {
        Tabbed(selectedTab = 3) {
            PlaylistsContent(
                backStack = backStack,
                playlists = playlists,
                loaded = true,
                emptyAction = {},
                artUris = { emptyList() },
            )
        }
    }

    @PreviewTest
    @Preview(name = "7-artist-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun PreviewArtistDetail() {
        DynamicTheme(darkTheme = true) {
            ArtistDetailContent(
                backStack = backStack,
                artist = artists[0],
                tracks = library.filter { it.artistId == 10L },
                albums = albums.filter { it.id == 100L },
                totalDurationMs = 465_000,
                isPlaying = { it.id == 1L },
                onPlay = {},
                onShuffle = {},
                onAlbumClick = {},
                onTrackClick = { _, _ -> },
                bottomBar = { PreviewNowPlayingBar() },
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "8-playlist-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun PreviewPlaylistDetail() {
        DynamicTheme(darkTheme = true) {
            PlaylistDetailContent(
                playlist = playlists[0],
                tracks = library.take(4),
                isPlaying = { it.id == 1L },
                onDeleteRequest = {},
                onRenameRequest = {},
                onPlay = {},
                onShuffle = {},
                onTrackClick = { _, _ -> },
                onRemoveTrack = {},
                bottomBar = { PreviewNowPlayingBar() },
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "9-add-to-playlist-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun PreviewAddToPlaylistDialog() {
        DynamicTheme(darkTheme = true) {
            AddToPlaylistDialogContent(
                playlists = playlists,
                onCreate = {},
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "10-create-playlist-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun PreviewCreatePlaylistDialog() {
        DynamicTheme(darkTheme = true) {
            CreatePlaylistDialog(onDismiss = {}, onCreate = {})
        }
    }

    @PreviewTest
    @Preview(name = "11-delete-playlist-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun PreviewDeletePlaylistDialog() {
        DynamicTheme(darkTheme = true) {
            DeletePlaylistDialogContent(name = "Driving", onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "12-rename-playlist-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun PreviewRenamePlaylistDialog() {
        DynamicTheme(darkTheme = true) {
            RenamePlaylistDialogContent(initialName = "Driving", onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "14-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview14Loading() {
        Tabbed(selectedTab = 0) {
            MusicLoadingScreen()
        }
    }
}
