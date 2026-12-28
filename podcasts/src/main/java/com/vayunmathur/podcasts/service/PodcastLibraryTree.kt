package com.vayunmathur.podcasts.service

import android.content.Context
import androidx.media3.common.MediaItem
import com.vayunmathur.library.log.Log
import com.vayunmathur.podcasts.data.Audiobook
import com.vayunmathur.podcasts.data.DownloadStatus
import com.vayunmathur.podcasts.data.MediaKind
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.data.PodcastsRepository
import com.vayunmathur.podcasts.data.QueueItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * In-memory Android Auto media browse tree backed by [PodcastsRepository]'s Room flows.
 *
 * Exposes five top-level car tabs (`Latest Episodes`, `Shows`, `Downloads`, `Audiobooks`,
 * `Queue`), show drill-downs, search, and playable item resolution with standard
 * `MediaConstants` content-style hints and download-status metadata.
 */
class PodcastLibraryTree private constructor(
    private val scope: CoroutineScope?,
) {
    @Volatile
    private var snapshot = Snapshot()

    /** Invoked whenever the underlying Room snapshot updates. */
    var onLibraryChanged: (() -> Unit)? = null

    /** Creates a live tree observing [PodcastsRepository] for [context]. */
    constructor(context: Context) : this(CoroutineScope(Dispatchers.Default + SupervisorJob())) {
        val repo = PodcastsRepository.get(context.applicationContext)
        scope?.launch {
            combine(
                repo.subscribedShows,
                repo.subscribedEpisodes,
                repo.downloads,
                repo.library.audiobooks,
                repo.library.queue,
            ) { shows, episodes, downloads, audiobooks, queue ->
                Snapshot(shows, episodes, downloads, audiobooks, queue)
            }.catch { error ->
                Log.error(TAG, "Podcast library observation failed", error)
            }.collect { snap ->
                snapshot = snap
                onLibraryChanged?.invoke()
            }
        }
    }

    /** Creates an in-memory tree with no Room collector (for pure unit tests). */
    internal constructor() : this(scope = null)

    /** Replaces the in-memory snapshot directly (used by unit tests). */
    internal fun updateSnapshot(
        shows: List<PodcastShow> = emptyList(),
        episodes: List<PodcastEpisode> = emptyList(),
        downloads: List<PodcastEpisode> = emptyList(),
        audiobooks: List<Audiobook> = emptyList(),
        queue: List<QueueItem> = emptyList(),
    ) {
        snapshot = Snapshot(shows, episodes, downloads, audiobooks, queue)
        onLibraryChanged?.invoke()
    }

    /** Cancels background Room observation. */
    fun release() {
        scope?.cancel()
    }

    /** Browse parent IDs that Android Auto should re-query when Room changes. */
    fun refreshableParents(): List<String> = listOf(ROOT) + TAB_IDS

    /** Number of immediate children under [parentId]. */
    fun childCount(parentId: String): Int = children(parentId).size

    /** Root browsable node for [PodcastPlaybackService.onGetLibraryRoot]. */
    fun rootItem(): MediaItem = PodcastLibraryMediaItems.rootItem()

    /** Returns the immediate children of [parentId]. */
    fun children(parentId: String): List<MediaItem> =
        when {
            parentId == ROOT -> PodcastLibraryMediaItems.rootTabs()
            parentId == TAB_LATEST -> latestChildren()
            parentId == TAB_SHOWS ->
                snapshot.shows
                    .sortedBy { it.title.lowercase() }
                    .map(PodcastLibraryMediaItems::showNode)
            parentId == TAB_DOWNLOADS -> downloadedChildren()
            parentId == TAB_AUDIOBOOKS -> audiobookChildren()
            parentId == TAB_QUEUE -> queueChildren()
            parentId.startsWith(PREFIX_SHOW) -> showEpisodes(parentId.removePrefix(PREFIX_SHOW))
            else -> emptyList()
        }

    /** Resolves any browse or playable [mediaId] to its display [MediaItem]. */
    fun item(mediaId: String): MediaItem? {
        val snap = snapshot
        val showsById = snap.shows.associateBy { it.id }
        return when {
            mediaId == ROOT -> rootItem()
            mediaId in TAB_IDS -> PodcastLibraryMediaItems.rootTabs().firstOrNull { it.mediaId == mediaId }
            mediaId.startsWith(PREFIX_SHOW) -> {
                val showId = mediaId.removePrefix(PREFIX_SHOW)
                showsById[showId]?.let(PodcastLibraryMediaItems::showNode)
            }
            mediaId.startsWith(PREFIX_EPISODE) -> {
                val epId = mediaId.removePrefix(PREFIX_EPISODE)
                findEpisode(snap, epId)?.let { ep ->
                    PodcastLibraryMediaItems.episodeItem(ep, showsById[ep.showId], null, includeMediaUri = false)
                }
            }
            mediaId.startsWith(PREFIX_AUDIOBOOK) -> {
                val bookId = mediaId.removePrefix(PREFIX_AUDIOBOOK)
                snap.audiobooks.firstOrNull { it.id == bookId }?.let { book ->
                    PodcastLibraryMediaItems.audiobookItem(book, null, includeMediaUri = false)
                }
            }
            else -> {
                findEpisode(snap, mediaId)?.let { ep ->
                    PodcastLibraryMediaItems.episodeItem(ep, showsById[ep.showId], null, includeMediaUri = false)
                } ?: snap.audiobooks.firstOrNull { it.id == mediaId }?.let { book ->
                    PodcastLibraryMediaItems.audiobookItem(book, null, includeMediaUri = false)
                }
            }
        }
    }

    /** Resolves [mediaId] into a concrete playable [MediaItem] carrying its audio URI. */
    fun resolveForPlayback(mediaId: String): MediaItem? {
        val snap = snapshot
        val showsById = snap.shows.associateBy { it.id }
        val normalizedEpId = mediaId.removePrefix(PREFIX_EPISODE)
        val normalizedBookId = mediaId.removePrefix(PREFIX_AUDIOBOOK)
        val ep = findEpisode(snap, normalizedEpId)
        if (ep != null) {
            return PodcastLibraryMediaItems.episodeItem(ep, showsById[ep.showId], null, includeMediaUri = true)
        }
        val book = snap.audiobooks.firstOrNull { it.id == normalizedBookId }
        return book?.let { PodcastLibraryMediaItems.audiobookItem(it, null, includeMediaUri = true) }
    }

    /** Mixed browse + playable results for Android Auto search. */
    fun searchResults(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val snap = snapshot
        val showsById = snap.shows.associateBy { it.id }
        val showHits =
            snap.shows
                .filter { it.title.contains(q, ignoreCase = true) || it.author.contains(q, ignoreCase = true) }
                .map(PodcastLibraryMediaItems::showNode)
        val episodeHits =
            allEpisodes(snap)
                .filter { ep ->
                    val showTitle = showsById[ep.showId]?.title.orEmpty()
                    ep.title.contains(q, ignoreCase = true) || showTitle.contains(q, ignoreCase = true)
                }.take(SEARCH_ITEM_CAP)
                .map { ep ->
                    PodcastLibraryMediaItems.episodeItem(
                        ep,
                        showsById[ep.showId],
                        GROUP_LATEST,
                        includeMediaUri = false,
                    )
                }
        val bookHits =
            snap.audiobooks
                .filter { it.title.contains(q, ignoreCase = true) || it.author.contains(q, ignoreCase = true) }
                .map { book ->
                    PodcastLibraryMediaItems.audiobookItem(book, GROUP_AUDIOBOOKS, includeMediaUri = false)
                }
        return showHits + episodeHits + bookHits
    }

    /** Resolves a voice `"play <query>"` request to playable episodes or audiobooks. */
    fun searchPlayableItems(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val snap = snapshot
        val showsById = snap.shows.associateBy { it.id }
        val matchedEpisodes =
            allEpisodes(snap)
                .filter { ep ->
                    val showTitle = showsById[ep.showId]?.title.orEmpty()
                    ep.title.contains(q, ignoreCase = true) || showTitle.contains(q, ignoreCase = true)
                }.take(VOICE_PLAY_CAP)
                .map { ep ->
                    PodcastLibraryMediaItems.episodeItem(ep, showsById[ep.showId], null, includeMediaUri = true)
                }
        if (matchedEpisodes.isNotEmpty()) return matchedEpisodes
        return snap.audiobooks
            .filter { it.title.contains(q, ignoreCase = true) || it.author.contains(q, ignoreCase = true) }
            .take(VOICE_PLAY_CAP)
            .map { book -> PodcastLibraryMediaItems.audiobookItem(book, null, includeMediaUri = true) }
    }

    private fun latestChildren(): List<MediaItem> {
        val snap = snapshot
        val showsById = snap.shows.associateBy { it.id }
        return snap.episodes
            .sortedByDescending { it.publishedAtMillis }
            .take(TAB_ITEM_CAP)
            .map { ep ->
                PodcastLibraryMediaItems.episodeItem(ep, showsById[ep.showId], GROUP_LATEST, includeMediaUri = false)
            }
    }

    private fun downloadedChildren(): List<MediaItem> {
        val snap = snapshot
        val showsById = snap.shows.associateBy { it.id }
        return snap.downloads
            .filter { it.downloadStatus == DownloadStatus.DOWNLOADED }
            .sortedByDescending { it.publishedAtMillis }
            .map { ep ->
                PodcastLibraryMediaItems.episodeItem(ep, showsById[ep.showId], GROUP_DOWNLOADS, includeMediaUri = false)
            }
    }

    private fun audiobookChildren(): List<MediaItem> =
        snapshot.audiobooks.map { book ->
            PodcastLibraryMediaItems.audiobookItem(book, GROUP_AUDIOBOOKS, includeMediaUri = false)
        }

    private fun queueChildren(): List<MediaItem> {
        val snap = snapshot
        val showsById = snap.shows.associateBy { it.id }
        val episodesById = allEpisodes(snap).associateBy { it.id }
        val booksById = snap.audiobooks.associateBy { it.id }
        return snap.queue.sortedBy { it.sortOrder }.mapNotNull { entry ->
            if (entry.itemType == MediaKind.AUDIOBOOK) {
                booksById[entry.itemId]?.let { book ->
                    PodcastLibraryMediaItems.audiobookItem(book, GROUP_QUEUE, includeMediaUri = false)
                }
            } else {
                episodesById[entry.itemId]?.let { ep ->
                    PodcastLibraryMediaItems.episodeItem(ep, showsById[ep.showId], GROUP_QUEUE, includeMediaUri = false)
                }
            }
        }
    }

    private fun showEpisodes(showId: String): List<MediaItem> {
        val snap = snapshot
        val show = snap.shows.firstOrNull { it.id == showId }
        return allEpisodes(snap)
            .filter { it.showId == showId }
            .sortedByDescending { it.publishedAtMillis }
            .take(TAB_ITEM_CAP)
            .map { ep -> PodcastLibraryMediaItems.episodeItem(ep, show, show?.title, includeMediaUri = false) }
    }

    private fun allEpisodes(snap: Snapshot): List<PodcastEpisode> =
        (snap.episodes + snap.downloads).distinctBy { it.id }

    private fun findEpisode(
        snap: Snapshot,
        episodeId: String,
    ): PodcastEpisode? =
        snap.episodes.firstOrNull { it.id == episodeId }
            ?: snap.downloads.firstOrNull { it.id == episodeId }

    private data class Snapshot(
        val shows: List<PodcastShow> = emptyList(),
        val episodes: List<PodcastEpisode> = emptyList(),
        val downloads: List<PodcastEpisode> = emptyList(),
        val audiobooks: List<Audiobook> = emptyList(),
        val queue: List<QueueItem> = emptyList(),
    )

    /** Browse IDs, prefixes, and Android Auto group title constants for [PodcastLibraryTree]. */
    companion object {
        private const val TAG = "PodcastLibraryTree"
        private const val TAB_ITEM_CAP = 50
        private const val SEARCH_ITEM_CAP = 25
        private const val VOICE_PLAY_CAP = 10

        const val ROOT = "podcasts_root"
        const val TAB_LATEST = "tab_latest"
        const val TAB_SHOWS = "tab_shows"
        const val TAB_DOWNLOADS = "tab_downloads"
        const val TAB_AUDIOBOOKS = "tab_audiobooks"
        const val TAB_QUEUE = "tab_queue"

        const val GROUP_LATEST = "Latest Episodes"
        const val GROUP_SHOWS = "Shows"
        const val GROUP_DOWNLOADS = "Downloads"
        const val GROUP_AUDIOBOOKS = "Audiobooks"
        const val GROUP_QUEUE = "Queue"

        const val PREFIX_SHOW = "show_"
        const val PREFIX_EPISODE = "episode_"
        const val PREFIX_AUDIOBOOK = "audiobook_"

        private val TAB_IDS = listOf(TAB_LATEST, TAB_SHOWS, TAB_DOWNLOADS, TAB_AUDIOBOOKS, TAB_QUEUE)
    }
}
