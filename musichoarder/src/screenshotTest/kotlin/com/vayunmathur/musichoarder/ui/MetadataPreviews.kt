package com.vayunmathur.musichoarder.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.musichoarder.Route
import com.vayunmathur.musichoarder.data.QueueTrackEntity
import com.vayunmathur.musichoarder.domain.AudioFormat
import com.vayunmathur.musichoarder.domain.CollectionKind
import com.vayunmathur.musichoarder.domain.DownloadState
import com.vayunmathur.musichoarder.domain.FolderLayout
import com.vayunmathur.musichoarder.domain.HoarderSettings
import com.vayunmathur.musichoarder.domain.MusicCollection
import com.vayunmathur.musichoarder.domain.MusicTrack
import com.vayunmathur.musichoarder.domain.SearchResultItem
import com.vayunmathur.musichoarder.domain.SearchScope
import com.vayunmathur.musichoarder.platform.HoarderUiState
import com.vayunmathur.musichoarder.ui.dialogs.ClearCompletedDialog
import com.vayunmathur.musichoarder.ui.dialogs.PasteUrlDialog
import com.vayunmathur.musichoarder.ui.dialogs.TagEditorDialog

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

/**
 * Store-listing and route-coverage previews for `:musichoarder`.
 * Covers every leaf of `Route` (Loading, tabs, CollectionDetail, and all dialog routes).
 */
class MetadataPreviews {
    @PreviewTest
    @Preview(name = "1-discover", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Discover() {
        HoarderPreviewTheme {
            val stack = rememberNavBackStack<Route>(Route.Discover)
            HoarderTabsScreen(stack, sampleUiState, Route.Discover, {})
        }
    }

    @PreviewTest
    @Preview(name = "2-collection-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2CollectionDetail() {
        HoarderPreviewTheme {
            CollectionDetailScreen(
                collection = sampleCollection,
                fallbackTitle = sampleCollection.title,
                isLoading = false,
                errorMessage = null,
                onAction = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-queue", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Queue() {
        HoarderPreviewTheme {
            val stack = rememberNavBackStack<Route>(Route.Queue)
            HoarderTabsScreen(stack, sampleUiState, Route.Queue, {})
        }
    }

    @PreviewTest
    @Preview(name = "4-library", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4Library() {
        HoarderPreviewTheme {
            val stack = rememberNavBackStack<Route>(Route.Library)
            HoarderTabsScreen(stack, sampleUiState, Route.Library, {})
        }
    }

    @PreviewTest
    @Preview(name = "5-settings", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5Settings() {
        HoarderPreviewTheme {
            val stack = rememberNavBackStack<Route>(Route.Settings)
            HoarderTabsScreen(stack, sampleUiState, Route.Settings, {})
        }
    }

    @PreviewTest
    @Preview(name = "6-discover-expanded", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview6DiscoverExpanded() {
        HoarderPreviewTheme {
            val stack = rememberNavBackStack<Route>(Route.Discover)
            HoarderTabsScreen(stack, sampleUiState, Route.Discover, {})
        }
    }

    @PreviewTest
    @Preview(name = "7-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview7Loading() {
        HoarderPreviewTheme {
            val stack = rememberNavBackStack<Route>(Route.Loading)
            HoarderTabsScreen(stack, HoarderUiState(), Route.Loading, {})
        }
    }

    @PreviewTest
    @Preview(name = "8-paste-url-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview8PasteUrlDialog() {
        HoarderPreviewTheme {
            PasteUrlDialog(onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "9-tag-editor-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview9TagEditorDialog() {
        HoarderPreviewTheme {
            TagEditorDialog(track = sampleCompletedTracks.first(), onSave = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "10-clear-completed-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview10ClearCompletedDialog() {
        HoarderPreviewTheme {
            ClearCompletedDialog(onConfirm = {}, onDismiss = {})
        }
    }
}

@Composable
internal fun HoarderPreviewTheme(content: @Composable () -> Unit) {
    DynamicTheme(content = content)
}

internal val sampleTracks =
    listOf(
        MusicTrack(
            videoId = "trk00000001",
            title = "Digital Love",
            artist = "Daft Punk",
            albumArtist = "Daft Punk",
            album = "Discovery",
            trackNumber = 3,
            trackTotal = 14,
            year = "2001",
            durationSeconds = 301,
        ),
        MusicTrack(
            videoId = "trk00000002",
            title = "Aerodynamic",
            artist = "Daft Punk",
            albumArtist = "Daft Punk",
            album = "Discovery",
            trackNumber = 2,
            trackTotal = 14,
            year = "2001",
            durationSeconds = 212,
        ),
        MusicTrack(
            videoId = "trk00000003",
            title = "Voyager",
            artist = "Daft Punk",
            albumArtist = "Daft Punk",
            album = "Discovery",
            trackNumber = 10,
            trackTotal = 14,
            year = "2001",
            durationSeconds = 227,
        ),
    )

internal val sampleCollection =
    MusicCollection(
        browseId = "MPREb_discovery",
        playlistId = "OLAK5uy_discovery",
        title = "Discovery",
        subtitle = "Album · Daft Punk · 2001 · 14 songs",
        artist = "Daft Punk",
        year = "2001",
        kind = CollectionKind.ALBUM,
        tracks = sampleTracks,
        continuationToken = "NEXT_TOKEN",
    )

internal val sampleQueueTracks =
    listOf(
        QueueTrackEntity(
            videoId = "trk00000001",
            title = "Digital Love",
            artist = "Daft Punk",
            album = "Discovery",
            format = AudioFormat.M4A.name,
            status = DownloadState.DOWNLOADING.name,
            progressPercent = 64,
            addedAtMillis = 1_767_225_600_000L,
        ),
        QueueTrackEntity(
            videoId = "trk00000002",
            title = "Aerodynamic",
            artist = "Daft Punk",
            album = "Discovery",
            format = AudioFormat.OPUS.name,
            status = DownloadState.TAGGING.name,
            progressPercent = 99,
            addedAtMillis = 1_767_225_601_000L,
        ),
        QueueTrackEntity(
            videoId = "trk00000003",
            title = "Voyager",
            artist = "Daft Punk",
            album = "Discovery",
            format = AudioFormat.M4A.name,
            status = DownloadState.QUEUED.name,
            addedAtMillis = 1_767_225_602_000L,
        ),
        QueueTrackEntity(
            videoId = "trk00000004",
            title = "Harder, Better, Faster, Stronger",
            artist = "Daft Punk",
            album = "Discovery",
            format = AudioFormat.M4A.name,
            status = DownloadState.PAUSED.name,
            addedAtMillis = 1_767_225_603_000L,
        ),
        QueueTrackEntity(
            videoId = "trk00000005",
            title = "Crescendolls",
            artist = "Daft Punk",
            album = "Discovery",
            format = AudioFormat.M4A.name,
            status = DownloadState.FAILED.name,
            addedAtMillis = 1_767_225_604_000L,
        ),
    )

internal val sampleCompletedTracks =
    listOf(
        QueueTrackEntity(
            videoId = "done0000001",
            title = "One More Time",
            artist = "Daft Punk",
            albumArtist = "Daft Punk",
            album = "Discovery",
            trackNumber = 1,
            trackTotal = 14,
            year = "2001",
            genre = "French House",
            lyrics = "One more time, we're gonna celebrate",
            format = AudioFormat.M4A.name,
            status = DownloadState.DONE.name,
            progressPercent = 100,
            relativePath = "Music/Daft Punk/Discovery/",
            fileName = "01 - One More Time.m4a",
            completedAtMillis = 1_767_225_700_000L,
        ),
        QueueTrackEntity(
            videoId = "done0000002",
            title = "Something About Us",
            artist = "Daft Punk",
            albumArtist = "Daft Punk",
            album = "Discovery",
            trackNumber = 9,
            trackTotal = 14,
            year = "2001",
            genre = "Electronic",
            format = AudioFormat.OPUS.name,
            status = DownloadState.DONE.name,
            progressPercent = 100,
            relativePath = "Music/Daft Punk/Discovery/",
            fileName = "09 - Something About Us.opus",
            completedAtMillis = 1_767_225_710_000L,
        ),
    )

internal val sampleUiState =
    HoarderUiState(
        hasLoaded = true,
        searchQuery = "Daft Punk",
        searchScope = SearchScope.SONGS,
        searchResults =
            listOf(
                SearchResultItem.Song(sampleTracks[0]),
                SearchResultItem.Album(
                    browseId = "MPREb_discovery",
                    playlistId = "OLAK5uy_discovery",
                    title = "Discovery",
                    artist = "Daft Punk",
                    year = "2001",
                    thumbnailUrl = "",
                ),
                SearchResultItem.Playlist(
                    browseId = "VLPL_synth",
                    playlistId = "PL_synth",
                    title = "Late Night Synthwave",
                    author = "Curator",
                    trackCountText = "48 songs",
                    thumbnailUrl = "",
                ),
                SearchResultItem.Artist(
                    browseId = "UC_daftpunk",
                    title = "Daft Punk",
                    subtitle = "3.4M subscribers",
                    thumbnailUrl = "",
                ),
            ),
        activeCollection = sampleCollection,
        queueTracks = sampleQueueTracks,
        completedTracks = sampleCompletedTracks,
        settings =
            HoarderSettings(
                preferredFormat = AudioFormat.M4A,
                maxConcurrency = 4,
                folderLayout = FolderLayout.ARTIST_ALBUM,
            ),
    )
