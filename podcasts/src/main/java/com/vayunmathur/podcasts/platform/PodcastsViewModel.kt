package com.vayunmathur.podcasts.platform

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.data.Audiobook
import com.vayunmathur.podcasts.data.MediaKind
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.data.PodcastsPrefs
import com.vayunmathur.podcasts.data.PodcastsRepository
import com.vayunmathur.podcasts.domain.ChapterMark
import com.vayunmathur.podcasts.domain.ChaptersParser
import com.vayunmathur.podcasts.domain.LatestFilter
import com.vayunmathur.podcasts.domain.PlayableItem
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.domain.SleepTimerState
import com.vayunmathur.podcasts.network.Networking
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Dependency bundle for constructing [PodcastsViewModel]. */
data class PodcastsDeps(
    val repository: PodcastsRepository,
    val prefs: PodcastsPrefs,
    val playback: PlaybackController,
    val importer: AudiobookImporter,
    val offlineCatalogIndex: OfflineCatalogIndex,
    val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
)

/**
 * Main ViewModel orchestrating Room feeds/audiobooks/queue/bookmarks, `PodcastsPrefs`,
 * first-party `static.maproj.org/podcasts/v1/` catalog sync, and [PlaybackController].
 */
class PodcastsViewModel(
    application: Application,
    private val deps: PodcastsDeps,
) : AndroidViewModel(application) {
    private val _hasLoaded = MutableStateFlow(false)
    val hasLoaded: StateFlow<Boolean> = _hasLoaded

    private val refreshingFlow = MutableStateFlow(false)
    private val catalogSyncFailedFlow = MutableStateFlow(false)
    private val latestFilterFlow = MutableStateFlow(LatestFilter.ALL)
    private val selectedCategoryFlow = MutableStateFlow<String?>(null)
    private val searchQueryFlow = MutableStateFlow(deps.savedStateHandle.get<String>(KEY_SEARCH).orEmpty())
    private val searchIndexStateFlow = MutableStateFlow(SearchIndexState())
    private val offlineSearchResultsFlow = MutableStateFlow<List<PodcastShow>>(emptyList())
    private val offlineIndexBumpFlow = MutableStateFlow(0)
    private var searchIndexDownloadJob: Job? = null

    private val searchIndexOps =
        SearchIndexSyncOps(
            app = application,
            index = deps.offlineCatalogIndex,
            prefs = deps.prefs,
            stateFlow = searchIndexStateFlow,
            ioDispatcher = deps.ioDispatcher,
            onIndexChanged = { offlineIndexBumpFlow.value += 1 },
        )

    private val settingsFlow: Flow<PodcastsSettingsState> =
        combine(
            deps.prefs.defaultPlaybackSpeed,
            deps.prefs.skipBackSeconds,
            deps.prefs.skipForwardSeconds,
            deps.prefs.autoDeletePlayed,
        ) { speed, back, fwd, autoDel ->
            PodcastsSettingsState(speed, back, fwd, autoDel)
        }

    private val nowPlayingFlow: Flow<NowPlayingState> =
        combine(
            combine(
                deps.playback.currentItem,
                deps.playback.isPlaying,
                deps.playback.positionMs,
                deps.playback.durationMs,
            ) { item, playing, pos, dur -> NowPlayingCore(item, playing, pos, dur) },
            combine(
                deps.playback.playbackSpeed,
                deps.playback.sleepTimer,
                deps.playback.activeChapter,
                settingsFlow,
            ) { speed, timer, chapter, cfg -> NowPlayingExtras(speed, timer, chapter, cfg) },
        ) { core, extras ->
            NowPlayingState(
                item = core.item,
                isPlaying = core.isPlaying,
                positionMs = core.positionMs,
                durationMs = core.durationMs,
                playbackSpeed = extras.speed,
                sleepTimer = extras.sleepTimer,
                activeChapter = extras.activeChapter,
                skipBackSeconds = extras.settings.skipBackSeconds,
                skipForwardSeconds = extras.settings.skipForwardSeconds,
            )
        }

    private val dbSnapshotFlow =
        combine(
            combine(
                deps.repository.allShows,
                deps.repository.subscribedEpisodes,
                deps.repository.downloads,
            ) { s, e, d -> Triple(s, e, d) },
            combine(
                deps.repository.library.queue,
                deps.repository.library.audiobooks,
                deps.repository.library.allBookmarks,
            ) { q, b, m -> Triple(q, b, m) },
        ) { pod, lib ->
            _hasLoaded.value = true
            pod to lib
        }

    private val controlsFlow =
        combine(
            refreshingFlow,
            catalogSyncFailedFlow,
            searchQueryFlow,
            latestFilterFlow,
            selectedCategoryFlow,
        ) { r, f, q, lf, cat ->
            UiControls(r, f, q, lf, cat)
        }

    private val offlineSearchFlow =
        combine(searchIndexStateFlow, offlineSearchResultsFlow) { idx, results -> idx to results }

    /** Combined immutable UI state observed by all screens. */
    val uiState: StateFlow<PodcastsUiState> =
        combine(
            dbSnapshotFlow,
            controlsFlow,
            nowPlayingFlow,
            settingsFlow,
            offlineSearchFlow,
        ) { (pod, lib), ctrl, np, settings, (idxState, offlineRaw) ->
            val showsById = pod.first.associateBy { it.id }
            val syncedOffline =
                offlineRaw.map { hit ->
                    val existing = showsById[hit.id]
                    if (existing != null) existing else hit
                }
            PodcastsUiState(
                hasLoaded = true,
                isRefreshing = ctrl.isRefreshing,
                catalogSyncFailed = ctrl.catalogSyncFailed,
                searchQuery = ctrl.searchQuery,
                latestFilter = ctrl.latestFilter,
                selectedCategory = ctrl.selectedCategory,
                allShows = pod.first,
                showsById = showsById,
                offlineSearchResults = syncedOffline,
                searchIndex = idxState,
                subscribedEpisodes = pod.second,
                downloads = pod.third,
                queueEntries = resolveQueueEntries(lib.first, pod.second, pod.third, showsById, lib.second),
                audiobooks = lib.second,
                bookmarks = lib.third,
                nowPlaying = np,
                settings = settings,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), PodcastsUiState())

    init {
        deps.playback.setOnItemCompletedListener(::advanceQueueAfter)
        viewModelScope.launch { searchIndexOps.refreshInstalledState() }
        viewModelScope.launch { observeOfflineSearch() }
        viewModelScope.launch {
            deps.repository.allShows.first()
            _hasLoaded.value = true
            val ok = deps.repository.syncCatalogAndSubscriptions()
            catalogSyncFailedFlow.value = !ok
        }
    }

    override fun onCleared() {
        deps.offlineCatalogIndex.close()
        super.onCleared()
    }

    /** Observes episodes belonging to [showId]. */
    fun episodesForShow(showId: String): Flow<List<PodcastEpisode>> = deps.repository.observeEpisodesForShow(showId)

    /** Dispatches any user [PodcastAction] cleanly to playback, Room, network, or SAF. */
    fun dispatch(action: PodcastAction) {
        if (handleFeedAction(action)) return
        if (handleSearchIndexAction(action)) return
        if (handleQueueAndDownloadAction(action)) return
        if (handlePlaybackAction(action)) return
        handleImportAndSettingsAction(action)
    }

    private fun handleSearchIndexAction(action: PodcastAction): Boolean {
        when (action) {
            PodcastAction.CheckSearchIndexManifest ->
                viewModelScope.launch { searchIndexOps.checkManifest() }
            PodcastAction.DownloadSearchIndex -> {
                if (searchIndexDownloadJob?.isActive != true) {
                    searchIndexDownloadJob = viewModelScope.launch { searchIndexOps.downloadIndex() }
                }
            }
            PodcastAction.CancelSearchIndexDownload -> {
                searchIndexDownloadJob?.cancel()
                searchIndexDownloadJob = null
            }
            PodcastAction.RemoveSearchIndex ->
                viewModelScope.launch { searchIndexOps.removeIndex() }
            is PodcastAction.OpenOfflineShow ->
                viewModelScope.launch { deps.repository.ensureOfflineShow(action.show, subscribe = null) }
            is PodcastAction.SetOfflineShowSubscribed ->
                viewModelScope.launch {
                    deps.repository.ensureOfflineShow(action.show, subscribe = action.subscribed)
                }
            else -> return false
        }
        return true
    }

    private fun handleFeedAction(action: PodcastAction): Boolean {
        when (action) {
            is PodcastAction.Search -> {
                searchQueryFlow.value = action.query
                deps.savedStateHandle[KEY_SEARCH] = action.query
            }
            is PodcastAction.SelectLatestFilter -> latestFilterFlow.value = action.filter
            is PodcastAction.SelectCategory -> selectedCategoryFlow.value = action.category
            PodcastAction.Refresh -> refreshAll()
            is PodcastAction.SetSubscribed ->
                viewModelScope.launch { deps.repository.setSubscribed(action.showId, action.subscribed) }
            is PodcastAction.SubscribePrivateRss -> subscribePrivateRss(action.url)
            else -> return false
        }
        return true
    }

    private fun handleQueueAndDownloadAction(action: PodcastAction): Boolean {
        when (action) {
            is PodcastAction.EnqueueEpisode ->
                viewModelScope.launch {
                    deps.repository.library.enqueue(action.episodeId, MediaKind.EPISODE, action.playNext)
                    showMessage(R.string.msg_added_to_queue)
                }
            is PodcastAction.MoveQueueItem ->
                viewModelScope.launch { deps.repository.library.moveQueueItem(action.fromIndex, action.toIndex) }
            is PodcastAction.RemoveFromQueue ->
                viewModelScope.launch { deps.repository.library.removeFromQueue(action.itemId) }
            PodcastAction.ClearQueue -> viewModelScope.launch { deps.repository.library.clearQueue() }
            is PodcastAction.DownloadEpisode ->
                viewModelScope.launch {
                    val ok = deps.repository.downloadEpisode(action.episodeId)
                    showMessage(if (ok) R.string.msg_download_complete else R.string.msg_download_failed)
                }
            is PodcastAction.DeleteDownload ->
                viewModelScope.launch { deps.repository.deleteDownload(action.episodeId) }
            PodcastAction.DeleteAllDownloads ->
                viewModelScope.launch {
                    deps.repository.deleteAllDownloads()
                    showMessage(R.string.msg_downloads_cleared)
                }
            is PodcastAction.SetEpisodePlayed ->
                viewModelScope.launch { deps.repository.setEpisodePlayed(action.episodeId, action.played) }
            else -> return false
        }
        return true
    }

    private fun handlePlaybackAction(action: PodcastAction): Boolean {
        when (action) {
            is PodcastAction.PlayEpisode -> playEpisode(action.episode)
            is PodcastAction.PlayAudiobook -> playAudiobook(action.book)
            is PodcastAction.PlayQueueEntry -> playQueueEntry(action.entry)
            PodcastAction.TogglePlayPause -> deps.playback.togglePlayPause()
            is PodcastAction.SeekTo -> deps.playback.seekTo(action.positionMs)
            PodcastAction.SkipBack -> deps.playback.skipBack(uiState.value.settings.skipBackSeconds)
            PodcastAction.SkipForward -> deps.playback.skipForward(uiState.value.settings.skipForwardSeconds)
            is PodcastAction.SetSpeed -> deps.playback.setSpeed(action.speed)
            is PodcastAction.SetSleepTimer -> deps.playback.setSleepTimer(action.mode)
            else -> return false
        }
        return true
    }

    private fun handleImportAndSettingsAction(action: PodcastAction) {
        when (action) {
            is PodcastAction.SetAudiobookSpeed ->
                viewModelScope.launch {
                    deps.repository.library.setAudiobookSpeed(action.bookId, action.speed)
                    if (deps.playback.currentItem.value
                            ?.id == action.bookId
                    ) {
                        deps.playback.setSpeed(action.speed)
                    }
                }
            is PodcastAction.AddBookmark ->
                viewModelScope.launch {
                    deps.repository.library.addBookmark(
                        action.mediaId,
                        action.isAudiobook,
                        action.positionMs,
                        action.note,
                    )
                    showMessage(R.string.msg_bookmark_saved)
                }
            is PodcastAction.DeleteBookmark ->
                viewModelScope.launch { deps.repository.library.deleteBookmark(action.bookmarkId) }
            is PodcastAction.DeleteAudiobook ->
                viewModelScope.launch { deps.repository.library.deleteAudiobook(action.bookId) }
            is PodcastAction.ImportAudiobookFile -> importAudiobookFile(action.uri)
            is PodcastAction.ImportAudiobookFolder -> importAudiobookFolder(action.treeUri)
            is PodcastAction.ImportOpml -> importOpml(action.uri)
            is PodcastAction.ExportOpml -> exportOpml(action.uri)
            is PodcastAction.UpdateSettings -> updateSettings(action)
            else -> Unit
        }
    }

    private suspend fun observeOfflineSearch() {
        combine(searchQueryFlow, selectedCategoryFlow, offlineIndexBumpFlow) { q, cat, _ -> q to cat }
            .collectLatest { (query, category) ->
                if (query.isBlank()) {
                    offlineSearchResultsFlow.value = emptyList()
                    return@collectLatest
                }
                val hits =
                    withContext(deps.ioDispatcher) {
                        if (!deps.offlineCatalogIndex.isAvailable()) {
                            emptyList()
                        } else {
                            deps.offlineCatalogIndex
                                .search(query = query, category = category)
                                .map { entry ->
                                    OfflineCatalogIndex.toPodcastShow(entry, Networking::feedJsonUrl)
                                }
                        }
                    }
                offlineSearchResultsFlow.value = hits
            }
    }

    private fun refreshAll() {
        if (refreshingFlow.value) return
        viewModelScope.launch {
            refreshingFlow.value = true
            val ok = deps.repository.syncCatalogAndSubscriptions()
            catalogSyncFailedFlow.value = !ok
            refreshingFlow.value = false
            if (!ok) showMessage(R.string.msg_refresh_failed)
        }
    }

    private fun subscribePrivateRss(url: String) {
        viewModelScope.launch {
            refreshingFlow.value = true
            val added = deps.repository.subscribePrivateRss(url)
            refreshingFlow.value = false
            if (added != null) {
                AppMessages.show(getApplication<Application>().getString(R.string.msg_subscribed_show, added.title))
            } else {
                showMessage(R.string.msg_rss_subscribe_failed)
            }
        }
    }

    private fun playEpisode(episode: PodcastEpisode) {
        viewModelScope.launch {
            val show = deps.repository.showById(episode.showId)
            val chapters = deps.repository.fetchExternalChaptersIfNeeded(episode)
            val localPath = episode.localFilePath?.takeIf { File(it).isFile }
            val mediaUri = localPath?.let { Uri.fromFile(File(it)).toString() } ?: episode.audioUrl
            val defaultSpeed = deps.prefs.defaultPlaybackSpeed.first()
            val showSpeed = show?.playbackSpeed?.takeIf { it != PlaybackDomain.DEFAULT_SPEED } ?: defaultSpeed
            deps.playback.playItem(
                PlayableItem(
                    id = episode.id,
                    isAudiobook = false,
                    title = episode.title,
                    subtitle = show?.title.orEmpty(),
                    mediaUri = mediaUri,
                    artworkUri = episode.artworkUrl ?: show?.artworkUrl,
                    durationMs = episode.durationMs,
                    resumePositionMs = episode.positionMs,
                    playbackSpeed = showSpeed,
                    chapters = chapters,
                ),
            )
        }
    }

    private fun playAudiobook(book: Audiobook) {
        deps.playback.playItem(
            PlayableItem(
                id = book.id,
                isAudiobook = true,
                title = book.title,
                subtitle = book.author,
                mediaUri = book.contentUri,
                artworkUri = book.coverPath?.let { Uri.fromFile(File(it)).toString() },
                durationMs = book.durationMs,
                resumePositionMs = book.positionMs,
                playbackSpeed = book.playbackSpeed,
                chapters = ChaptersParser.decodeChapters(book.chaptersJson),
            ),
        )
    }

    private fun playQueueEntry(entry: QueueEntryUi) {
        viewModelScope.launch {
            if (entry.isAudiobook) {
                deps.repository.library
                    .audiobookById(entry.itemId)
                    ?.let(::playAudiobook)
            } else {
                deps.repository.episodeById(entry.itemId)?.let(::playEpisode)
            }
        }
    }

    private fun importAudiobookFile(uri: Uri) {
        viewModelScope.launch {
            val book = deps.importer.importFile(uri)
            if (book != null) {
                deps.repository.library.upsertAudiobook(book)
                AppMessages.show(getApplication<Application>().getString(R.string.msg_audiobook_imported, book.title))
            } else {
                showMessage(R.string.msg_audiobook_import_failed)
            }
        }
    }

    private fun importAudiobookFolder(treeUri: Uri) {
        viewModelScope.launch {
            val books = deps.importer.importFolder(treeUri)
            for (book in books) deps.repository.library.upsertAudiobook(book)
            if (books.isNotEmpty()) {
                val msg =
                    getApplication<Application>()
                        .resources
                        .getQuantityString(R.plurals.msg_audiobooks_imported, books.size, books.size)
                AppMessages.show(msg)
            } else {
                showMessage(R.string.msg_audiobook_import_failed)
            }
        }
    }

    private fun importOpml(uri: Uri) {
        viewModelScope.launch {
            val xml = readSafText(getApplication(), uri, deps.ioDispatcher)
            if (xml == null) {
                showMessage(R.string.msg_opml_import_failed)
                return@launch
            }
            val count = deps.repository.importOpml(xml)
            if (count > 0) {
                val msg =
                    getApplication<Application>()
                        .resources
                        .getQuantityString(R.plurals.msg_opml_imported, count, count)
                AppMessages.show(msg)
                val ok = deps.repository.syncCatalogAndSubscriptions()
                catalogSyncFailedFlow.value = !ok
            } else {
                showMessage(R.string.msg_opml_import_failed)
            }
        }
    }

    private fun exportOpml(uri: Uri) {
        viewModelScope.launch {
            val ok = writeSafText(getApplication(), uri, deps.repository.exportOpml(), deps.ioDispatcher)
            showMessage(if (ok) R.string.msg_opml_exported else R.string.msg_opml_export_failed)
        }
    }

    private fun updateSettings(action: PodcastAction.UpdateSettings) {
        viewModelScope.launch {
            action.defaultSpeed?.let { deps.prefs.setDefaultPlaybackSpeed(it) }
            action.skipBackSeconds?.let { deps.prefs.setSkipBackSeconds(it) }
            action.skipForwardSeconds?.let { deps.prefs.setSkipForwardSeconds(it) }
            action.autoDeletePlayed?.let { deps.prefs.setAutoDeletePlayed(it) }
        }
    }

    private suspend fun advanceQueueAfter(finished: PlayableItem) {
        deps.repository.library.removeFromQueue(finished.id)
        val next =
            deps.repository.library.queue
                .first()
                .firstOrNull() ?: return
        if (next.itemType == MediaKind.AUDIOBOOK) {
            deps.repository.library
                .audiobookById(next.itemId)
                ?.let(::playAudiobook)
        } else {
            deps.repository.episodeById(next.itemId)?.let(::playEpisode)
        }
    }

    private fun showMessage(resId: Int) {
        AppMessages.show(getApplication<Application>().getString(resId))
    }

    private data class NowPlayingCore(
        val item: PlayableItem?,
        val isPlaying: Boolean,
        val positionMs: Long,
        val durationMs: Long,
    )

    private data class NowPlayingExtras(
        val speed: Float,
        val sleepTimer: SleepTimerState,
        val activeChapter: ChapterMark?,
        val settings: PodcastsSettingsState,
    )

    private data class UiControls(
        val isRefreshing: Boolean,
        val catalogSyncFailed: Boolean,
        val searchQuery: String,
        val latestFilter: LatestFilter,
        val selectedCategory: String?,
    )

    /** Factory and keys for [PodcastsViewModel]. */
    companion object {
        private const val KEY_SEARCH = "podcasts_search_query"
        private const val STOP_TIMEOUT_MS = 5_000L

        /** Creates a [ViewModelProvider.Factory] wired to the app's singletons. */
        fun factory(application: Application): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    PodcastsViewModel(
                        application = application,
                        deps =
                            PodcastsDeps(
                                repository = PodcastsRepository.get(application),
                                prefs = PodcastsPrefs(application),
                                playback = PlaybackController.getInstance(application),
                                importer = AudiobookImporter(application),
                                offlineCatalogIndex =
                                    OfflineCatalogIndex(OfflineCatalogIndex.defaultFile(application)),
                            ),
                    )
                }
            }
    }
}
