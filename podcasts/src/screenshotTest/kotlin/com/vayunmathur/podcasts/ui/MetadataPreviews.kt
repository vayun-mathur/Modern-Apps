package com.vayunmathur.podcasts.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.podcasts.Route
import com.vayunmathur.podcasts.data.Audiobook
import com.vayunmathur.podcasts.data.Bookmark
import com.vayunmathur.podcasts.data.DownloadStatus
import com.vayunmathur.podcasts.data.MediaKind
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.domain.ChapterMark
import com.vayunmathur.podcasts.domain.ChaptersParser
import com.vayunmathur.podcasts.domain.PlayableItem
import com.vayunmathur.podcasts.domain.SleepTimerMode
import com.vayunmathur.podcasts.domain.SleepTimerState
import com.vayunmathur.podcasts.platform.NowPlayingState
import com.vayunmathur.podcasts.platform.PodcastsSettingsState
import com.vayunmathur.podcasts.platform.PodcastsUiState
import com.vayunmathur.podcasts.platform.QueueEntryUi
import com.vayunmathur.podcasts.ui.dialogs.AddBookmarkDialog
import com.vayunmathur.podcasts.ui.dialogs.BookmarksDialog
import com.vayunmathur.podcasts.ui.dialogs.ChaptersDialog
import com.vayunmathur.podcasts.ui.dialogs.PlaybackSpeedDialog
import com.vayunmathur.podcasts.ui.dialogs.SleepTimerDialog
import com.vayunmathur.podcasts.ui.dialogs.SubscribeRssDialog

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

/**
 * Store-listing and route-coverage previews for `:podcasts`.
 * Covers every leaf of `Route` (tabs, details, player, settings, and all dialog routes).
 */
class MetadataPreviews {
    @PreviewTest
    @Preview(name = "1-latest", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Latest() {
        PodcastsPreviewTheme {
            val stack = rememberNavBackStack<Route>(Route.Latest)
            PodcastsTabsScreen(stack, sampleState, Route.Latest, {}, PodcastsSafLaunchers())
        }
    }

    @PreviewTest
    @Preview(name = "2-shows", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Shows() {
        PodcastsPreviewTheme {
            val stack = rememberNavBackStack<Route>(Route.Shows)
            PodcastsTabsScreen(stack, sampleState, Route.Shows, {}, PodcastsSafLaunchers())
        }
    }

    @PreviewTest
    @Preview(name = "3-now-playing", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3NowPlaying() {
        PodcastsPreviewTheme {
            NowPlayingScreen(
                state = sampleNowPlaying,
                onAction = {},
                nav = NowPlayingNav({}, {}, { _, _ -> }, { _, _ -> }, {}, {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-audiobooks", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4Audiobooks() {
        PodcastsPreviewTheme {
            val stack = rememberNavBackStack<Route>(Route.Audiobooks)
            PodcastsTabsScreen(stack, sampleState, Route.Audiobooks, {}, PodcastsSafLaunchers())
        }
    }

    @PreviewTest
    @Preview(name = "5-queue", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5Queue() {
        PodcastsPreviewTheme {
            val stack = rememberNavBackStack<Route>(Route.Queue)
            PodcastsTabsScreen(stack, sampleState, Route.Queue, {}, PodcastsSafLaunchers())
        }
    }

    @PreviewTest
    @Preview(name = "6-latest-expanded", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview6LatestExpanded() {
        PodcastsPreviewTheme {
            val stack = rememberNavBackStack<Route>(Route.Latest)
            PodcastsTabsScreen(stack, sampleState, Route.Latest, {}, PodcastsSafLaunchers())
        }
    }

    @PreviewTest
    @Preview(name = "7-downloads", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7Downloads() {
        PodcastsPreviewTheme {
            DownloadsScreen(sampleState, {}, {}, {})
        }
    }

    @PreviewTest
    @Preview(name = "8-show-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8ShowDetail() {
        PodcastsPreviewTheme {
            ShowDetailScreen(sampleShows.first(), sampleEpisodes, {}, {}, {})
        }
    }

    @PreviewTest
    @Preview(name = "9-episode-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9EpisodeDetail() {
        PodcastsPreviewTheme {
            EpisodeDetailScreen(
                episode = sampleEpisodes.first(),
                show = sampleShows.first(),
                onAction = {},
                nav = EpisodeDetailNav({}, {}, {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "10-audiobook-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10AudiobookDetail() {
        PodcastsPreviewTheme {
            AudiobookDetailScreen(
                book = sampleBooks.first(),
                bookmarks = sampleBookmarks,
                onAction = {},
                nav = AudiobookDetailNav({ _, _ -> }, {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "11-settings", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview11Settings() {
        PodcastsPreviewTheme {
            SettingsScreen(PodcastsSettingsState(), {}, PodcastsSafLaunchers(), {})
        }
    }

    @PreviewTest
    @Preview(name = "12-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview12Loading() {
        PodcastsPreviewTheme {
            PodcastsLoadingScreen()
        }
    }

    @PreviewTest
    @Preview(name = "13-subscribe-rss-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview13SubscribeRssDialog() {
        PodcastsPreviewTheme {
            SubscribeRssDialog(onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "14-playback-speed-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview14PlaybackSpeedDialog() {
        PodcastsPreviewTheme {
            PlaybackSpeedDialog(currentSpeed = 1.25f, onSelectSpeed = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "15-sleep-timer-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview15SleepTimerDialog() {
        PodcastsPreviewTheme {
            SleepTimerDialog(
                currentState = SleepTimerState(SleepTimerMode.Minutes(15), 872_000L),
                onSelectMode = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "16-chapters-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview16ChaptersDialog() {
        PodcastsPreviewTheme {
            ChaptersDialog(
                chapters = sampleChapters,
                activeChapterStartMs = sampleChapters[1].startMs,
                onSelectChapter = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "17-bookmarks-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview17BookmarksDialog() {
        PodcastsPreviewTheme {
            BookmarksDialog(
                bookmarks = sampleBookmarks,
                onSeekTo = {},
                onDelete = {},
                onAddClick = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "18-add-bookmark-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview18AddBookmarkDialog() {
        PodcastsPreviewTheme {
            AddBookmarkDialog(positionMs = 754_000L, onSave = {}, onDismiss = {})
        }
    }
}

@Composable
internal fun PodcastsPreviewTheme(content: @Composable () -> Unit) {
    DynamicTheme(darkTheme = true) { content() }
}

internal val sampleChapters =
    listOf(
        ChapterMark("Opening Notes", 0L, 180_000L),
        ChapterMark("How Undersea Cables Work", 180_000L, 960_000L),
        ChapterMark("Repair Ships at Sea", 960_000L, 1_800_000L),
    )

internal val sampleShows =
    listOf(
        PodcastShow(
            id = "srv:signal",
            title = "Signal & Craft",
            author = "Mina Okafor",
            description = "Deep dives into everyday engineering, infrastructure, and audio design.",
            feedUrl = "https://static.maproj.org/podcasts/v1/feeds/signal.json",
            catalogId = "signal",
            categories = "Technology, Design",
            subscribed = true,
        ),
        PodcastShow(
            id = "srv:history",
            title = "Long Arcs",
            author = "David Lindholm",
            description = "Narrative history told through primary letters and maps.",
            feedUrl = "https://static.maproj.org/podcasts/v1/feeds/history.json",
            catalogId = "history",
            categories = "History",
            subscribed = false,
        ),
    )

internal val sampleEpisodes =
    listOf(
        PodcastEpisode(
            id = "ep:1",
            showId = "srv:signal",
            title = "Undersea Fiber and the Ships That Mend It",
            description = "Ninety-eight percent of international traffic crosses ocean-floor cables.",
            audioUrl = "https://example.com/ep1.mp3",
            durationMs = 2_415_000L,
            positionMs = 640_000L,
            episodeNumber = 42,
            seasonNumber = 3,
            chaptersJson = ChaptersParser.encodeChapters(sampleChapters),
            downloadStatus = DownloadStatus.DOWNLOADED,
            downloadProgress = 100,
            fileSizeBytes = 38_400_000L,
        ),
        PodcastEpisode(
            id = "ep:2",
            showId = "srv:signal",
            title = "Acoustic Traps in Concert Halls",
            description = "Why wooden diffusers change how orchestras sound from the balcony.",
            audioUrl = "https://example.com/ep2.mp3",
            durationMs = 1_920_000L,
            episodeNumber = 41,
            downloadStatus = DownloadStatus.DOWNLOADING,
            downloadProgress = 45,
            fileSizeBytes = 29_100_000L,
        ),
        PodcastEpisode(
            id = "ep:3",
            showId = "srv:signal",
            title = "Clockmaking Before Quartz",
            description = "Escapements, temperature compensation, and marine chronometers.",
            audioUrl = "https://example.com/ep3.mp3",
            durationMs = 2_100_000L,
            played = true,
            downloadStatus = DownloadStatus.NONE,
        ),
    )

internal val sampleBooks =
    listOf(
        Audiobook(
            id = "book:1",
            title = "The Left Hand of Winter",
            author = "N. K. Mercer",
            contentUri = "content://example/book1.m4b",
            durationMs = 32_400_000L,
            positionMs = 8_760_000L,
            playbackSpeed = 1.25f,
            chaptersJson = ChaptersParser.encodeChapters(sampleChapters),
            fileSizeBytes = 280_000_000L,
        ),
    )

internal val sampleBookmarks =
    listOf(
        Bookmark(
            id = 1L,
            mediaId = "book:1",
            mediaType = MediaKind.AUDIOBOOK,
            positionMs = 754_000L,
            note = "Great explanation of the polar expedition route",
            createdAtMillis = 1_760_000_000_000L,
        ),
    )

internal val sampleNowPlaying =
    NowPlayingState(
        item =
            PlayableItem(
                id = "ep:1",
                isAudiobook = false,
                title = "Undersea Fiber and the Ships That Mend It",
                subtitle = "Signal & Craft",
                mediaUri = "https://example.com/ep1.mp3",
                artworkUri = null,
                durationMs = 2_415_000L,
                resumePositionMs = 640_000L,
                playbackSpeed = 1.25f,
                chapters = sampleChapters,
            ),
        isPlaying = true,
        positionMs = 640_000L,
        durationMs = 2_415_000L,
        playbackSpeed = 1.25f,
        sleepTimer = SleepTimerState(SleepTimerMode.Minutes(15), 872_000L),
        activeChapter = sampleChapters[1],
    )

internal val sampleState =
    PodcastsUiState(
        hasLoaded = true,
        allShows = sampleShows,
        showsById = sampleShows.associateBy { it.id },
        subscribedEpisodes = sampleEpisodes,
        downloads = sampleEpisodes.filter { it.downloadStatus != DownloadStatus.NONE },
        queueEntries =
            listOf(
                QueueEntryUi(
                    itemId = "ep:1",
                    isAudiobook = false,
                    title = "Undersea Fiber and the Ships That Mend It",
                    subtitle = "Signal & Craft",
                    artworkUri = null,
                    durationMs = 2_415_000L,
                    positionMs = 640_000L,
                ),
                QueueEntryUi(
                    itemId = "book:1",
                    isAudiobook = true,
                    title = "The Left Hand of Winter",
                    subtitle = "N. K. Mercer",
                    artworkUri = null,
                    durationMs = 32_400_000L,
                    positionMs = 8_760_000L,
                ),
            ),
        audiobooks = sampleBooks,
        bookmarks = sampleBookmarks,
        nowPlaying = sampleNowPlaying,
    )
