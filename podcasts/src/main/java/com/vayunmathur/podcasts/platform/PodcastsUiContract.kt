package com.vayunmathur.podcasts.platform

import android.net.Uri
import com.vayunmathur.podcasts.data.Audiobook
import com.vayunmathur.podcasts.data.Bookmark
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.domain.ChapterMark
import com.vayunmathur.podcasts.domain.LatestFilter
import com.vayunmathur.podcasts.domain.PlayableItem
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.domain.SearchArchiveManifest
import com.vayunmathur.podcasts.domain.SleepTimerMode
import com.vayunmathur.podcasts.domain.SleepTimerState

/** Resolved Up Next queue entry ready for display and playback. */
data class QueueEntryUi(
    val itemId: String,
    val isAudiobook: Boolean,
    val title: String,
    val subtitle: String,
    val artworkUri: String?,
    val durationMs: Long,
    val positionMs: Long,
)

/** Live playback state surfaced to the mini-player bar and Now Playing screen. */
data class NowPlayingState(
    val item: PlayableItem? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = PlaybackDomain.DEFAULT_SPEED,
    val sleepTimer: SleepTimerState = SleepTimerState(),
    val activeChapter: ChapterMark? = null,
    val skipBackSeconds: Int = PlaybackDomain.DEFAULT_SKIP_BACK_SEC,
    val skipForwardSeconds: Int = PlaybackDomain.DEFAULT_SKIP_FORWARD_SEC,
)

/** User settings snapshot surfaced on the Settings screen. */
data class PodcastsSettingsState(
    val defaultSpeed: Float = PlaybackDomain.DEFAULT_SPEED,
    val skipBackSeconds: Int = PlaybackDomain.DEFAULT_SKIP_BACK_SEC,
    val skipForwardSeconds: Int = PlaybackDomain.DEFAULT_SKIP_FORWARD_SEC,
    val autoDeletePlayed: Boolean = true,
)

/** Live install and download status of the offline 853k-feed SQLite + FTS5 search index. */
data class SearchIndexState(
    val isInstalled: Boolean = false,
    val installedVersion: String = "",
    val installedFeedCount: Long = 0L,
    val latestManifest: SearchArchiveManifest? = null,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    /** Determinate progress fraction in `[0f, 1f]` when [totalBytes] is known. */
    val progressFraction: Float
        get() =
            if (totalBytes > 0L) {
                (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }

    /** True when a fetched manifest carries a newer version than the installed index. */
    val hasUpdate: Boolean
        get() {
            val latest = latestManifest ?: return false
            return isInstalled && latest.version.isNotBlank() && latest.version != installedVersion
        }
}

/** Complete immutable UI snapshot for the podcasts and audiobooks screens. */
data class PodcastsUiState(
    val hasLoaded: Boolean = false,
    val isRefreshing: Boolean = false,
    val catalogSyncFailed: Boolean = false,
    val searchQuery: String = "",
    val latestFilter: LatestFilter = LatestFilter.ALL,
    val selectedCategory: String? = null,
    val allShows: List<PodcastShow> = emptyList(),
    val showsById: Map<String, PodcastShow> = emptyMap(),
    val offlineSearchResults: List<PodcastShow> = emptyList(),
    val searchIndex: SearchIndexState = SearchIndexState(),
    val subscribedEpisodes: List<PodcastEpisode> = emptyList(),
    val downloads: List<PodcastEpisode> = emptyList(),
    val queueEntries: List<QueueEntryUi> = emptyList(),
    val audiobooks: List<Audiobook> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    val nowPlaying: NowPlayingState = NowPlayingState(),
    val settings: PodcastsSettingsState = PodcastsSettingsState(),
)

/** Unidirectional user actions dispatched from stateless UI screens into [PodcastsViewModel]. */
sealed interface PodcastAction {
    /** Updates the in-app search query. */
    data class Search(
        val query: String,
    ) : PodcastAction

    /** Selects the filter chip on the Latest inbox screen. */
    data class SelectLatestFilter(
        val filter: LatestFilter,
    ) : PodcastAction

    /** Selects a category filter chip on the Shows/Discover screen. */
    data class SelectCategory(
        val category: String?,
    ) : PodcastAction

    /** Triggers a pull-to-refresh of the first-party catalog and subscribed feeds. */
    data object Refresh : PodcastAction

    /** Subscribes or unsubscribes a podcast show. */
    data class SetSubscribed(
        val showId: String,
        val subscribed: Boolean,
    ) : PodcastAction

    /** Subscribes to a user-entered private RSS/Atom feed URL. */
    data class SubscribePrivateRss(
        val url: String,
    ) : PodcastAction

    /** Starts playing a podcast episode. */
    data class PlayEpisode(
        val episode: PodcastEpisode,
    ) : PodcastAction

    /** Starts playing a local audiobook. */
    data class PlayAudiobook(
        val book: Audiobook,
    ) : PodcastAction

    /** Starts playing an item from the Up Next queue. */
    data class PlayQueueEntry(
        val entry: QueueEntryUi,
    ) : PodcastAction

    /** Adds an episode to the Up Next queue. */
    data class EnqueueEpisode(
        val episodeId: String,
        val playNext: Boolean = false,
    ) : PodcastAction

    /** Reorders an item in the Up Next queue. */
    data class MoveQueueItem(
        val fromIndex: Int,
        val toIndex: Int,
    ) : PodcastAction

    /** Removes one item from the Up Next queue. */
    data class RemoveFromQueue(
        val itemId: String,
    ) : PodcastAction

    /** Clears every item from the Up Next queue. */
    data object ClearQueue : PodcastAction

    /** Starts downloading an episode audio file to app storage. */
    data class DownloadEpisode(
        val episodeId: String,
    ) : PodcastAction

    /** Deletes one downloaded episode audio file. */
    data class DeleteDownload(
        val episodeId: String,
    ) : PodcastAction

    /** Deletes all downloaded episode audio files. */
    data object DeleteAllDownloads : PodcastAction

    /** Toggles played state on an episode. */
    data class SetEpisodePlayed(
        val episodeId: String,
        val played: Boolean,
    ) : PodcastAction

    /** Toggles active playback play/pause. */
    data object TogglePlayPause : PodcastAction

    /** Seeks active playback to [positionMs]. */
    data class SeekTo(
        val positionMs: Long,
    ) : PodcastAction

    /** Skips backward by the configured skip-back interval. */
    data object SkipBack : PodcastAction

    /** Skips forward by the configured skip-forward interval. */
    data object SkipForward : PodcastAction

    /** Sets playback speed (`0.5×`–`3.0×`) for the current item. */
    data class SetSpeed(
        val speed: Float,
    ) : PodcastAction

    /** Sets per-book playback speed for a specific audiobook. */
    data class SetAudiobookSpeed(
        val bookId: String,
        val speed: Float,
    ) : PodcastAction

    /** Sets or cancels the sleep timer. */
    data class SetSleepTimer(
        val mode: SleepTimerMode,
    ) : PodcastAction

    /** Adds a timestamped bookmark note on an episode or audiobook. */
    data class AddBookmark(
        val mediaId: String,
        val isAudiobook: Boolean,
        val positionMs: Long,
        val note: String,
    ) : PodcastAction

    /** Deletes a saved bookmark by ID. */
    data class DeleteBookmark(
        val bookmarkId: Long,
    ) : PodcastAction

    /** Removes a locally imported audiobook from the library. */
    data class DeleteAudiobook(
        val bookId: String,
    ) : PodcastAction

    /** Imports one SAF audiobook file URI. */
    data class ImportAudiobookFile(
        val uri: Uri,
    ) : PodcastAction

    /** Imports all supported audiobook files under a SAF folder URI. */
    data class ImportAudiobookFolder(
        val treeUri: Uri,
    ) : PodcastAction

    /** Imports podcast subscriptions from a SAF OPML file URI. */
    data class ImportOpml(
        val uri: Uri,
    ) : PodcastAction

    /** Exports subscribed shows as OPML 2.0 XML to a SAF output URI. */
    data class ExportOpml(
        val uri: Uri,
    ) : PodcastAction

    /** Updates user preferences from Settings. */
    data class UpdateSettings(
        val defaultSpeed: Float? = null,
        val skipBackSeconds: Int? = null,
        val skipForwardSeconds: Int? = null,
        val autoDeletePlayed: Boolean? = null,
    ) : PodcastAction

    /** Checks `static.maproj.org/podcasts/v1/search-manifest.json` for a newer offline search index. */
    data object CheckSearchIndexManifest : PodcastAction

    /** Streams and installs the first-party 853k-feed offline SQLite + FTS5 search index. */
    data object DownloadSearchIndex : PodcastAction

    /** Cancels an in-flight offline search index download. */
    data object CancelSearchIndexDownload : PodcastAction

    /** Deletes the downloaded offline search index from app storage. */
    data object RemoveSearchIndex : PodcastAction

    /** Persists a show tapped from the offline 853k directory and fetches its feed snapshot if available. */
    data class OpenOfflineShow(
        val show: PodcastShow,
    ) : PodcastAction

    /** Subscribes or unsubscribes a show discovered via the offline 853k directory. */
    data class SetOfflineShowSubscribed(
        val show: PodcastShow,
        val subscribed: Boolean,
    ) : PodcastAction
}
