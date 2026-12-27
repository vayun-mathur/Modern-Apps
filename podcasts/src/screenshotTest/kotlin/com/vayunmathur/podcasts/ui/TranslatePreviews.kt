package com.vayunmathur.podcasts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.data.DownloadStatus
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.domain.SearchArchiveManifest
import com.vayunmathur.podcasts.platform.NowPlayingState
import com.vayunmathur.podcasts.platform.PodcastsSettingsState
import com.vayunmathur.podcasts.platform.PodcastsUiState
import com.vayunmathur.podcasts.platform.SearchIndexState
import com.vayunmathur.podcasts.ui.dialogs.BookmarksDialog
import com.vayunmathur.podcasts.ui.dialogs.ChaptersDialog

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Non-store screenshot captures (`group = "translate"`) covering empty states,
 * offline notices, not-found screens, snackbars, and action labels so every
 * translatable string in `:podcasts` gets an exact bounding box in `strings.json`.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-latest-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90LatestEmpty() {
        PodcastsPreviewTheme {
            LatestScreen(
                state = PodcastsUiState(hasLoaded = true, catalogSyncFailed = true),
                onAction = {},
                onOpenEpisode = {},
                onOpenDownloads = {},
                onOpenSettings = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-latest-search-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91LatestSearchEmpty() {
        PodcastsPreviewTheme {
            LatestScreen(
                state = sampleState.copy(searchQuery = "quantum"),
                onAction = {},
                onOpenEpisode = {},
                onOpenDownloads = {},
                onOpenSettings = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-shows-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ShowsEmpty() {
        PodcastsPreviewTheme {
            ShowsScreen(
                state = PodcastsUiState(hasLoaded = true),
                onAction = {},
                onOpenShow = {},
                onOpenAddRss = {},
                launchers = PodcastsSafLaunchers(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-queue-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93QueueEmpty() {
        PodcastsPreviewTheme {
            QueueScreen(entries = emptyList(), onAction = {})
        }
    }

    @PreviewTest
    @Preview(name = "94-downloads-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94DownloadsEmpty() {
        PodcastsPreviewTheme {
            DownloadsScreen(
                state = PodcastsUiState(hasLoaded = true),
                onAction = {},
                onOpenEpisode = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-audiobooks-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95AudiobooksEmpty() {
        PodcastsPreviewTheme {
            AudiobooksScreen(
                state = PodcastsUiState(hasLoaded = true),
                onAction = {},
                onOpenAudiobook = {},
                launchers = PodcastsSafLaunchers(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96DetailPlaceholder() {
        PodcastsPreviewTheme {
            Surface(modifier = Modifier.fillMaxSize()) {
                PodcastsDetailPlaceholder()
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-not-found-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97NotFoundStates() {
        PodcastsPreviewTheme {
            ShowDetailScreen(show = null, episodes = emptyList(), onAction = {}, onOpenEpisode = {}, onBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "98-show-no-episodes", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98ShowNoEpisodes() {
        PodcastsPreviewTheme {
            ShowDetailScreen(
                show = sampleShows[1],
                episodes = emptyList(),
                onAction = {},
                onOpenEpisode = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-episode-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99EpisodeNotFound() {
        PodcastsPreviewTheme {
            EpisodeDetailScreen(
                episode = null,
                show = null,
                onAction = {},
                nav = EpisodeDetailNav({}, {}, {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "100-episode-unplayed-fresh", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100EpisodeUnplayedFresh() {
        PodcastsPreviewTheme {
            EpisodeDetailScreen(
                episode =
                    PodcastEpisode(
                        id = "ep:fresh",
                        showId = "srv:signal",
                        title = "Fresh Episode",
                        description = "Notes",
                        audioUrl = "https://example.com/fresh.mp3",
                        durationMs = 1_200_000L,
                        positionMs = 0L,
                        played = true,
                        downloadStatus = DownloadStatus.NONE,
                    ),
                show = sampleShows.first(),
                onAction = {},
                nav = EpisodeDetailNav({}, {}, {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-audiobook-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101AudiobookNotFound() {
        PodcastsPreviewTheme {
            AudiobookDetailScreen(
                book = null,
                bookmarks = emptyList(),
                onAction = {},
                nav = AudiobookDetailNav({ _, _ -> }, {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "102-now-playing-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102NowPlayingEmpty() {
        PodcastsPreviewTheme {
            NowPlayingScreen(
                state = NowPlayingState(),
                onAction = {},
                nav = NowPlayingNav({}, {}, { _, _ -> }, { _, _ -> }, {}, {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "103-chapters-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103ChaptersEmpty() {
        PodcastsPreviewTheme {
            ChaptersDialog(chapters = emptyList(), activeChapterStartMs = null, onSelectChapter = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "104-bookmarks-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104BookmarksEmpty() {
        PodcastsPreviewTheme {
            BookmarksDialog(
                bookmarks = emptyList(),
                onSeekTo = {},
                onDelete = {},
                onAddClick = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "105-download-failed-row", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105DownloadFailedRow() {
        PodcastsPreviewTheme {
            val failedEp =
                sampleEpisodes.first().copy(
                    id = "ep:failed",
                    downloadStatus = DownloadStatus.FAILED,
                    positionMs = 0L,
                )
            DownloadsScreen(
                state = sampleState.copy(downloads = listOf(failedEp)),
                onAction = {},
                onOpenEpisode = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "106-feedback-snackbars-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106FeedbackSnackbarsA() {
        PodcastsPreviewTheme {
            FeedbackStringsSheet(
                messages =
                    listOf(
                        stringResource(R.string.msg_refresh_failed),
                        stringResource(R.string.msg_subscribed_show, "Signal & Craft"),
                        stringResource(R.string.msg_rss_subscribe_failed),
                        stringResource(R.string.msg_added_to_queue),
                        stringResource(R.string.msg_download_complete),
                        stringResource(R.string.msg_download_failed),
                        stringResource(R.string.msg_downloads_cleared),
                        stringResource(R.string.msg_bookmark_saved),
                        stringResource(R.string.msg_audiobook_imported, "The Left Hand of Winter"),
                        stringResource(R.string.msg_audiobook_import_failed),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "107-feedback-snackbars-b", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107FeedbackSnackbarsB() {
        PodcastsPreviewTheme {
            FeedbackStringsSheet(
                messages =
                    listOf(
                        pluralStringResource(R.plurals.msg_audiobooks_imported, 3, 3),
                        pluralStringResource(R.plurals.msg_opml_imported, 5, 5),
                        stringResource(R.string.msg_opml_import_failed),
                        stringResource(R.string.msg_opml_exported),
                        stringResource(R.string.msg_opml_export_failed),
                        stringResource(R.string.add_to_queue),
                        stringResource(R.string.downloaded),
                        stringResource(R.string.episode_number_label, 42),
                        stringResource(R.string.season_episode_label, 3, 42),
                        stringResource(R.string.audiobook_chapters_count, 12),
                        stringResource(R.string.dialog_subscribe_rss_placeholder),
                        stringResource(R.string.dialog_add_bookmark_placeholder),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "108-shows-offline-search", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108ShowsOfflineSearch() {
        PodcastsPreviewTheme {
            val offlineShow =
                PodcastShow(
                    id = "387129",
                    title = "99% Invisible",
                    author = "Roman Mars",
                    description = "Design and architecture in everyday life.",
                    feedUrl = "https://static.maproj.org/podcasts/v1/feeds/387129.json",
                    catalogId = "387129",
                    categories = "Arts, Design",
                )
            ShowsScreen(
                state =
                    sampleState.copy(
                        searchQuery = "invisible",
                        searchIndex =
                            SearchIndexState(
                                isInstalled = true,
                                installedVersion = "20261227",
                                installedFeedCount = 853_813L,
                            ),
                        offlineSearchResults = listOf(offlineShow),
                    ),
                onAction = {},
                onOpenShow = {},
                onOpenAddRss = {},
                launchers = PodcastsSafLaunchers(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "109-shows-offline-downloading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109ShowsOfflineDownloading() {
        PodcastsPreviewTheme {
            ShowsScreen(
                state =
                    sampleState.copy(
                        searchIndex =
                            SearchIndexState(
                                isDownloading = true,
                                downloadedBytes = 155L * 1024L * 1024L,
                                totalBytes = 345L * 1024L * 1024L,
                            ),
                    ),
                onAction = {},
                onOpenShow = {},
                onOpenAddRss = {},
                launchers = PodcastsSafLaunchers(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "110-shows-offline-update", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110ShowsOfflineUpdate() {
        PodcastsPreviewTheme {
            ShowsScreen(
                state =
                    sampleState.copy(
                        searchIndex =
                            SearchIndexState(
                                isInstalled = true,
                                installedVersion = "20261227",
                                installedFeedCount = 853_813L,
                                latestManifest =
                                    SearchArchiveManifest(
                                        version = "20261228",
                                        url = "https://static.maproj.org/podcasts/v1/podcasts_search.db.gz",
                                        sha256 = "0000",
                                        sizeBytes = 361_612_182L,
                                        feedCount = 853_813L,
                                    ),
                            ),
                    ),
                onAction = {},
                onOpenShow = {},
                onOpenAddRss = {},
                launchers = PodcastsSafLaunchers(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "111-settings-offline-installed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111SettingsOfflineInstalled() {
        PodcastsPreviewTheme {
            SettingsScreen(
                settings = PodcastsSettingsState(),
                onAction = {},
                launchers = PodcastsSafLaunchers(),
                onBack = {},
                searchIndex =
                    SearchIndexState(
                        isInstalled = true,
                        installedVersion = "20261227",
                        installedFeedCount = 853_813L,
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "112-offline-search-messages", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112OfflineSearchMessages() {
        PodcastsPreviewTheme {
            FeedbackStringsSheet(
                messages =
                    listOf(
                        stringResource(R.string.offline_search_downloading),
                        stringResource(R.string.offline_search_remove_confirm),
                        stringResource(R.string.msg_offline_search_installed),
                        stringResource(R.string.msg_offline_search_removed),
                        stringResource(R.string.msg_offline_search_up_to_date),
                        stringResource(R.string.msg_offline_search_manifest_ready, "20261227"),
                        stringResource(R.string.msg_offline_search_failed),
                        stringResource(R.string.msg_offline_search_check_failed),
                    ),
            )
        }
    }
}

@Composable
private fun FeedbackStringsSheet(messages: List<String>) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                messages.forEach { msg ->
                    Surface(
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
