package com.vayunmathur.music.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import androidx.media3.common.Player
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.carhost.CarTemplateView
import com.vayunmathur.library.carhost.HostTemplate
import com.vayunmathur.library.carhost.HostUiRow
import com.vayunmathur.library.carhost.HostUiSection
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.PermissionWall
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.ui.TopAppBarDefaults
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.music.R
import com.vayunmathur.music.Route
import com.vayunmathur.music.data.Album
import com.vayunmathur.music.data.Artist
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.intents.AudioPreviewOverlay
import com.vayunmathur.music.platform.AlbumDetailUiState
import com.vayunmathur.music.platform.CastPlayback
import com.vayunmathur.music.platform.Lyrics
import com.vayunmathur.music.platform.MusicActions
import com.vayunmathur.music.platform.NowPlayingUiState
import com.vayunmathur.music.platform.SongsUiState
import com.vayunmathur.music.ui.components.CastButtonContent
import com.vayunmathur.music.ui.components.MusicTabsBar
import com.vayunmathur.music.ui.components.NewPlaylistFab
import com.vayunmathur.music.ui.components.NowPlayingBar
import com.vayunmathur.music.ui.dialogs.AddToPlaylistDialogContent
import com.vayunmathur.music.ui.dialogs.CreatePlaylistDialog
import com.vayunmathur.music.ui.dialogs.DeletePlaylistDialogContent
import com.vayunmathur.music.ui.dialogs.RenamePlaylistDialogContent

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val CAR = "spec:width=1024dp,height=600dp,dpi=160"

/**
 * Translation-context previews (`group = "translate"`) covering non-store UI states:
 * empty states, dialogs, permission gates, cast states/snackbars, audio preview popup,
 * lyrics/repeat/shuffle states, and Android Auto browse rows.
 */
class TranslatePreviews {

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
    )

    private val albums = listOf(
        Album(100, "After Hours", "content://media/external/audio/albumart/100"),
    )

    private val playlists = listOf(
        Playlist(1, "Driving"),
        Playlist(2, "Morning"),
        Playlist(3, "Focus"),
    )

    private val nowPlaying = NowPlayingUiState(
        songId = 1,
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

    @Composable
    private fun PreviewNowPlayingBar(
        title: String = nowPlaying.title,
        artist: String = nowPlaying.artist,
    ) {
        NowPlayingBar(
            songId = nowPlaying.songId,
            title = title,
            artist = artist,
            artworkUri = nowPlaying.artworkUri,
            isPlaying = nowPlaying.isPlaying,
            owsSharedKeys = false,
            onOpen = {},
            onTogglePlayPause = {},
            onSkipNext = {},
        )
    }

    @Composable
    private fun Tabbed(selectedTab: Int, content: @Composable () -> Unit) {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                topBar = {},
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
    @Preview(name = "90-empty-songs", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90EmptySongs() {
        Tabbed(selectedTab = 0) {
            SongsScreen(
                state = SongsUiState(songs = emptyList(), loading = false),
                actions = MusicActions.Noop,
                backStack = backStack,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-empty-albums", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91EmptyAlbums() {
        Tabbed(selectedTab = 1) {
            AlbumsContent(
                backStack = backStack,
                albums = emptyList(),
                loaded = true,
                artistLabel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-empty-artists", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92EmptyArtists() {
        Tabbed(selectedTab = 2) {
            ArtistsContent(
                backStack = backStack,
                artists = emptyList(),
                loaded = true,
                artUris = { emptyList() },
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-empty-playlists", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93EmptyPlaylists() {
        Tabbed(selectedTab = 3) {
            PlaylistsContent(
                backStack = backStack,
                playlists = emptyList(),
                loaded = true,
                emptyAction = { NewPlaylistFab(backStack) },
                artUris = { emptyList() },
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-artist-detail", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94ArtistDetail() {
        DynamicTheme(darkTheme = true) {
            ArtistDetailContent(
                backStack = backStack,
                artist = Artist(14, "", ""),
                tracks = library.filter { it.artistId == 10L },
                albums = albums,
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
    @Preview(name = "95-playlist-detail", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95PlaylistDetail() {
        DynamicTheme(darkTheme = true) {
            PlaylistDetailContent(
                playlist = playlists[0],
                tracks = library,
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
    @Preview(name = "96-album-detail-info", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96AlbumDetailInfo() {
        DynamicTheme(darkTheme = true) {
            val countText = pluralStringResource(R.plurals.num_songs_format, 4, 4)
            AlbumDetailContent(
                state = AlbumDetailUiState(
                    albumId = 100,
                    name = "After Hours",
                    artUri = "content://media/external/audio/albumart/100".toUri(),
                    artistName = "",
                    artistId = null,
                    info = stringResource(R.string.album_info_format, "The Neon Owls", "2024", countText, "14:44"),
                    tracks = library,
                    playingSongId = 1,
                ),
                actions = MusicActions.Noop,
                backStack = backStack,
                bottomBar = { PreviewNowPlayingBar() },
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-add-to-playlist-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97AddToPlaylistDialog() {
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
    @Preview(name = "98-create-playlist-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98CreatePlaylistDialog() {
        DynamicTheme(darkTheme = true) {
            CreatePlaylistDialog(onDismiss = {}, onCreate = {})
        }
    }

    @PreviewTest
    @Preview(name = "99-delete-playlist-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99DeletePlaylistDialog() {
        DynamicTheme(darkTheme = true) {
            DeletePlaylistDialogContent(name = "Driving", onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "990-rename-playlist-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview990RenamePlaylistDialog() {
        DynamicTheme(darkTheme = true) {
            RenamePlaylistDialogContent(initialName = "Driving", onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "991-now-playing-repeat-one", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview991NowPlayingRepeatOne() {
        DynamicTheme(darkTheme = true) {
            NowPlayingScreen(
                state = nowPlaying.copy(
                    repeatMode = Player.REPEAT_MODE_ONE,
                    shuffle = false,
                ),
                actions = MusicActions.Noop,
                backStack = backStack,
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "992-now-playing-lyrics-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview992NowPlayingLyricsEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                topBar = {
                    TopAppBar(
                        title = {},
                        navigationIcon = { IconNavigation(backStack) },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    )
                },
            ) { padding ->
                PlayerColumn(
                    state = nowPlaying.copy(repeatMode = Player.REPEAT_MODE_OFF, shuffle = true),
                    actions = MusicActions.Noop,
                    backStack = backStack,
                    songId = 1,
                    leaving = false,
                    lyrics = Lyrics.None,
                    currentIndex = -1,
                    showLyrics = true,
                    onToggleLyrics = {},
                    modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 28.dp),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "993-unknown-metadata-queue", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview993UnknownMetadataQueue() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                topBar = {},
                bottomBar = {
                    PreviewNowPlayingBar(
                        title = stringResource(R.string.unknown_title),
                        artist = stringResource(R.string.unknown_artist),
                    )
                },
            ) { padding ->
                QueueList(
                    songs = listOf(
                        song(99, "", stringResource(R.string.unknown_artist), 0, "", 0, 180_000, 1),
                    ) + library,
                    playingSongId = 99,
                    title = stringResource(R.string.label_queue),
                    onJump = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "994-permissions-audio", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview994PermissionsAudio() {
        DynamicTheme(darkTheme = true) {
            val label = stringResource(R.string.grant_audio_permissions)
            AppScaffold(topBar = {}) { padding ->
                Box(Modifier.padding(padding).fillMaxSize()) {
                    PermissionWall(title = label, actionLabel = label, onRequest = {})
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "995-permissions-storage", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview995PermissionsStorage() {
        DynamicTheme(darkTheme = true) {
            val label = stringResource(R.string.grant_storage_permissions)
            AppScaffold(topBar = {}) { padding ->
                Box(Modifier.padding(padding).fillMaxSize()) {
                    PermissionWall(title = label, actionLabel = label, onRequest = {})
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "996-audio-preview-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview996AudioPreviewError() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                AudioPreviewOverlay(
                    title = stringResource(R.string.audio_preview_default_title),
                    isPlaying = false,
                    duration = 254_000L,
                    position = 96_000f,
                    playbackFailed = true,
                    onScrub = {},
                    onScrubFinished = {},
                    onTogglePlayPause = {},
                    onClose = {},
                )
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "997-cast-connecting-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview997CastConnectingError() {
        CastPreviewHost(
            castState = CastPlayback.State.Connecting,
            preparing = false,
            snackbarMessage = stringResource(R.string.cast_connect_failed),
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "998-cast-preparing-picker-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview998CastPreparingPickerError() {
        CastPreviewHost(
            castState = CastPlayback.State.Casting("Living Room TV"),
            preparing = true,
            snackbarMessage = stringResource(R.string.cast_picker_unavailable),
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "999-cast-connected", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999CastConnected() {
        CastPreviewHost(
            castState = CastPlayback.State.Casting("Living Room TV"),
            preparing = false,
            snackbarMessage = null,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun CastPreviewHost(
        castState: CastPlayback.State,
        preparing: Boolean,
        snackbarMessage: String?,
    ) {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                topBar = {
                    TopAppBar(
                        title = {},
                        navigationIcon = { IconNavigation(backStack) },
                        actions = {
                            CastButtonContent(
                                castState = castState,
                                preparing = preparing,
                                canStartCast = true,
                                onStartCast = {},
                                onStopCast = {},
                            )
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    )
                },
                snackbarHost = {
                    if (snackbarMessage != null) {
                        Snackbar(modifier = Modifier.padding(16.dp)) {
                            Text(snackbarMessage)
                        }
                    }
                },
            ) { padding ->
                PlayerColumn(
                    state = nowPlaying,
                    actions = MusicActions.Noop,
                    backStack = backStack,
                    songId = 1,
                    leaving = false,
                    lyrics = Lyrics.None,
                    currentIndex = -1,
                    showLyrics = false,
                    onToggleLyrics = {},
                    modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 28.dp),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "9991-car-browse-translate", device = CAR, group = "translate", showSystemUi = false)
    @Composable
    fun Preview9991CarBrowseTranslate() {
        val context = LocalContext.current
        val art = remember { IconCompat.createWithResource(context, R.drawable.car_sample_album_art) }
        val itemCount = pluralStringResource(R.plurals.car_item_count, 6, 6)
        val emptyText = stringResource(R.string.car_empty)
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                CarTemplateView(
                    HostTemplate.TemplateList(
                        sections = listOf(
                            HostUiSection(
                                header = stringResource(R.string.label_albums),
                                rows = listOf(
                                    HostUiRow(title = "After Hours", texts = listOf(itemCount), image = art) {},
                                    HostUiRow(title = emptyText) {},
                                ),
                            ),
                        ),
                    ),
                )
            }
        }
    }
}
