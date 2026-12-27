package com.vayunmathur.podcasts.ui

import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.podcasts.Route
import com.vayunmathur.podcasts.domain.ChaptersParser
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.platform.PodcastsUiState
import com.vayunmathur.podcasts.platform.PodcastsViewModel
import com.vayunmathur.podcasts.ui.dialogs.AddBookmarkDialog
import com.vayunmathur.podcasts.ui.dialogs.BookmarksDialog
import com.vayunmathur.podcasts.ui.dialogs.ChaptersDialog
import com.vayunmathur.podcasts.ui.dialogs.PlaybackSpeedDialog
import com.vayunmathur.podcasts.ui.dialogs.SleepTimerDialog
import com.vayunmathur.podcasts.ui.dialogs.SubscribeRssDialog

/** Shared SAF file/folder/OPML picker launchers owned by `Navigation`. */
data class PodcastsSafLaunchers(
    val onImportAudiobookFile: () -> Unit = {},
    val onImportAudiobookFolder: () -> Unit = {},
    val onImportOpml: () -> Unit = {},
    val onExportOpml: () -> Unit = {},
)

/** Registers startup loading and the four primary tab destinations. */
internal fun EntryProviderScope<Route>.registerPodcastTabEntries(
    backStack: NavBackStack<Route>,
    viewModel: PodcastsViewModel,
    onAction: (PodcastAction) -> Unit,
    launchers: PodcastsSafLaunchers,
) {
    val tabMeta = ListPage(detailPlaceholder = { PodcastsDetailPlaceholder() }) + SiblingPage()
    entry<Route.Loading>(metadata = LoadingPage()) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        PodcastsTabsScreen(backStack, state, Route.Loading, onAction, launchers)
    }
    entry<Route.Latest>(metadata = tabMeta) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        PodcastsTabsScreen(backStack, state, Route.Latest, onAction, launchers)
    }
    entry<Route.Shows>(metadata = tabMeta) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        PodcastsTabsScreen(backStack, state, Route.Shows, onAction, launchers)
    }
    entry<Route.Queue>(metadata = tabMeta) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        PodcastsTabsScreen(backStack, state, Route.Queue, onAction, launchers)
    }
    entry<Route.Audiobooks>(metadata = tabMeta) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        PodcastsTabsScreen(backStack, state, Route.Audiobooks, onAction, launchers)
    }
}

/** Registers detail, downloads, now-playing, and settings destinations. */
internal fun EntryProviderScope<Route>.registerPodcastDetailEntries(
    backStack: NavBackStack<Route>,
    viewModel: PodcastsViewModel,
    onAction: (PodcastAction) -> Unit,
    launchers: PodcastsSafLaunchers,
) {
    entry<Route.Downloads>(metadata = DetailPage()) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        DownloadsScreen(
            state = state,
            onAction = onAction,
            onOpenEpisode = { backStack.add(Route.EpisodeDetail(it)) },
            onBack = { backStack.pop() },
        )
    }
    entry<Route.ShowDetail>(metadata = ListDetailPage()) { route ->
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val episodes by viewModel.episodesForShow(route.showId).collectAsStateWithLifecycle(emptyList())
        val show = state.showsById[route.showId] ?: state.offlineSearchResults.firstOrNull { it.id == route.showId }
        ShowDetailScreen(
            show = show,
            episodes = episodes,
            onAction = onAction,
            onOpenEpisode = { backStack.add(Route.EpisodeDetail(it)) },
            onBack = { backStack.pop() },
        )
    }
    entry<Route.EpisodeDetail>(metadata = ListDetailPage()) { route ->
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val ep = (state.subscribedEpisodes + state.downloads).firstOrNull { it.id == route.episodeId }
        val show = ep?.let { state.showsById[it.showId] }
        EpisodeDetailScreen(
            episode = ep,
            show = show,
            onAction = onAction,
            nav =
                EpisodeDetailNav(
                    onOpenChapters = { backStack.add(Route.ChaptersDialog(it, isAudiobook = false)) },
                    onOpenBookmarks = { backStack.add(Route.BookmarksDialog(it, isAudiobook = false)) },
                    onBack = { backStack.pop() },
                ),
        )
    }
    entry<Route.AudiobookDetail>(metadata = ListDetailPage()) { route ->
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val book = state.audiobooks.firstOrNull { it.id == route.bookId }
        val bookMarks = state.bookmarks.filter { it.mediaId == route.bookId }
        AudiobookDetailScreen(
            book = book,
            bookmarks = bookMarks,
            onAction = onAction,
            nav =
                AudiobookDetailNav(
                    onAddBookmark = { id, pos -> backStack.add(Route.AddBookmarkDialog(id, true, pos)) },
                    onBack = { backStack.pop() },
                ),
        )
    }
    entry<Route.NowPlaying>(metadata = DetailPage()) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        NowPlayingScreen(
            state = state.nowPlaying,
            onAction = onAction,
            nav =
                NowPlayingNav(
                    onOpenSpeed = { backStack.add(Route.PlaybackSpeedDialog) },
                    onOpenSleepTimer = { backStack.add(Route.SleepTimerDialog) },
                    onOpenChapters = { id, book -> backStack.add(Route.ChaptersDialog(id, book)) },
                    onOpenBookmarks = { id, book -> backStack.add(Route.BookmarksDialog(id, book)) },
                    onOpenQueue = { backStack.reset(Route.Queue) },
                    onBack = { backStack.pop() },
                ),
        )
    }
    entry<Route.Settings>(metadata = DetailPage()) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        SettingsScreen(
            settings = state.settings,
            onAction = onAction,
            launchers = launchers,
            onBack = { backStack.pop() },
            searchIndex = state.searchIndex,
        )
    }
}

/** Registers all dialog routes (`DialogPage()` metadata). */
internal fun EntryProviderScope<Route>.registerPodcastDialogEntries(
    backStack: NavBackStack<Route>,
    viewModel: PodcastsViewModel,
    onAction: (PodcastAction) -> Unit,
) {
    entry<Route.SubscribeRssDialog>(metadata = DialogPage()) {
        SubscribeRssDialog(
            onConfirm = { url -> onAction(PodcastAction.SubscribePrivateRss(url)) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.PlaybackSpeedDialog>(metadata = DialogPage()) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        PlaybackSpeedDialog(
            currentSpeed = state.nowPlaying.playbackSpeed,
            onSelectSpeed = { onAction(PodcastAction.SetSpeed(it)) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.SleepTimerDialog>(metadata = DialogPage()) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        SleepTimerDialog(
            currentState = state.nowPlaying.sleepTimer,
            onSelectMode = { onAction(PodcastAction.SetSleepTimer(it)) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.ChaptersDialog>(metadata = DialogPage()) { route ->
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val chapters = resolveChapters(state, route.mediaId, route.isAudiobook)
        val activeStart =
            if (state.nowPlaying.item?.id == route.mediaId) state.nowPlaying.activeChapter?.startMs else null
        ChaptersDialog(
            chapters = chapters,
            activeChapterStartMs = activeStart,
            onSelectChapter = { pos -> onAction(PodcastAction.SeekTo(pos)) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.BookmarksDialog>(metadata = DialogPage()) { route ->
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val marks = state.bookmarks.filter { it.mediaId == route.mediaId }
        val currentPos = if (state.nowPlaying.item?.id == route.mediaId) state.nowPlaying.positionMs else 0L
        BookmarksDialog(
            bookmarks = marks,
            onSeekTo = { pos -> onAction(PodcastAction.SeekTo(pos)) },
            onDelete = { id -> onAction(PodcastAction.DeleteBookmark(id)) },
            onAddClick = {
                backStack.pop()
                backStack.add(Route.AddBookmarkDialog(route.mediaId, route.isAudiobook, currentPos))
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.AddBookmarkDialog>(metadata = DialogPage()) { route ->
        AddBookmarkDialog(
            positionMs = route.positionMs,
            onSave = { note ->
                onAction(PodcastAction.AddBookmark(route.mediaId, route.isAudiobook, route.positionMs, note))
            },
            onDismiss = { backStack.pop() },
        )
    }
}

private fun resolveChapters(
    state: PodcastsUiState,
    mediaId: String,
    isAudiobook: Boolean,
) = when {
    state.nowPlaying.item?.id == mediaId &&
        state.nowPlaying.item.chapters
            .isNotEmpty() ->
        state.nowPlaying.item.chapters
    isAudiobook ->
        state.audiobooks
            .firstOrNull { it.id == mediaId }
            ?.chaptersJson
            ?.let(ChaptersParser::decodeChapters)
            .orEmpty()
    else ->
        (state.subscribedEpisodes + state.downloads)
            .firstOrNull { it.id == mediaId }
            ?.chaptersJson
            ?.let(ChaptersParser::decodeChapters)
            .orEmpty()
}
