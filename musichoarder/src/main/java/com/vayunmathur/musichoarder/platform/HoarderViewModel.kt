package com.vayunmathur.musichoarder.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.musichoarder.R
import com.vayunmathur.musichoarder.data.HoarderRepository
import com.vayunmathur.musichoarder.data.TrackTagEdits
import com.vayunmathur.musichoarder.domain.CollectionKind
import com.vayunmathur.musichoarder.domain.DownloadState
import com.vayunmathur.musichoarder.domain.MusicCollection
import com.vayunmathur.musichoarder.domain.MusicTrack
import com.vayunmathur.musichoarder.domain.SearchResultItem
import com.vayunmathur.musichoarder.domain.SearchScope
import com.vayunmathur.musichoarder.domain.YtMusicUrlParser
import com.vayunmathur.musichoarder.domain.YtUrlTarget
import com.vayunmathur.musichoarder.network.Networking
import com.vayunmathur.musichoarder.service.HoardService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/** ViewModel coordinating YouTube Music discovery, bulk URL ingestion, queue control, and tagging. */
class HoarderViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val repository = HoarderRepository.get(application)
    private val downloader = BulkDownloader.get(application)
    private val writer = MusicLibraryWriter(application)

    private val transientState = MutableStateFlow(TransientUiState())
    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true after the initial Room queue + settings snapshot emits (resolves `Route.Loading`). */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private var searchJob: Job? = null
    private var browseJob: Job? = null

    /** Combined reactive UI state backing all screens and dialogs. */
    val uiState: StateFlow<HoarderUiState> =
        combine(
            repository.queueTracks,
            repository.completedTracks,
            repository.settings,
            downloader.progress,
            transientState,
        ) { queue, completed, settings, progress, ui ->
            if (!_hasLoaded.value) _hasLoaded.value = true
            HoarderUiState(
                hasLoaded = true,
                searchQuery = ui.searchQuery,
                searchScope = ui.searchScope,
                searchResults = ui.searchResults,
                isSearching = ui.isSearching,
                searchError = ui.searchError,
                activeCollection = ui.activeCollection,
                isLoadingCollection = ui.isLoadingCollection,
                collectionError = ui.collectionError,
                queueTracks = queue,
                completedTracks = completed,
                libraryQuery = ui.libraryQuery,
                settings = settings,
                progress = progress,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = HoarderUiState(),
        )

    /** Dispatches a user [action] from UI screens or dialogs. */
    fun dispatch(action: HoarderAction) {
        when (action) {
            is HoarderAction.UpdateSearchQuery ->
                transientState.update { it.copy(searchQuery = action.query, searchError = null) }
            is HoarderAction.SelectSearchScope -> selectScope(action.scope)
            HoarderAction.SubmitSearch -> runSearch()
            is HoarderAction.PasteUrls -> ingestUrls(action.rawInput)
            is HoarderAction.OpenCollection -> openCollection(action.browseId, action.title, action.kind)
            HoarderAction.LoadMoreCollectionTracks -> loadMoreCollectionTracks()
            is HoarderAction.DownloadTrack -> enqueueTracks(listOf(action.track))
            is HoarderAction.DownloadAll -> enqueueTracks(action.tracks)
            else -> dispatchQueueAndLibrary(action)
        }
    }

    private fun dispatchQueueAndLibrary(action: HoarderAction) {
        when (action) {
            HoarderAction.PauseAll -> HoardService.pause(getApplication())
            HoarderAction.ResumeAll -> resumeQueue()
            HoarderAction.RetryFailed -> retryFailedQueue()
            is HoarderAction.RemoveTrack -> downloader.cancelTrack(action.videoId)
            is HoarderAction.RetrySingleTrack -> retrySingleTrack(action.videoId)
            HoarderAction.ClearCompleted -> clearCompletedHistory()
            is HoarderAction.UpdateLibraryQuery -> transientState.update { it.copy(libraryQuery = action.query) }
            is HoarderAction.SaveTagEdits -> saveTagEdits(action.edits)
            is HoarderAction.UpdateSettings -> updateSettings(action)
            else -> Unit
        }
    }

    private fun selectScope(scope: SearchScope) {
        transientState.update { it.copy(searchScope = scope, searchError = null) }
        if (transientState.value.searchQuery.isNotBlank()) {
            runSearch()
        }
    }

    private fun runSearch() {
        val query = transientState.value.searchQuery.trim()
        if (query.isEmpty()) return
        if (YtMusicUrlParser.parseBulkInput(query).isNotEmpty()) {
            ingestUrls(query)
            return
        }
        val scope = transientState.value.searchScope
        searchJob?.cancel()
        searchJob =
            viewModelScope.launch {
                transientState.update { it.copy(isSearching = true, searchError = null) }
                try {
                    val page = Networking.search(query, scope)
                    transientState.update {
                        it.copy(searchResults = page.items, isSearching = false, searchError = null)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    transientState.update {
                        it.copy(
                            isSearching = false,
                            searchError = e.message ?: getString(R.string.error_network),
                        )
                    }
                }
            }
    }

    private fun ingestUrls(rawInput: String) {
        val targets = YtMusicUrlParser.parseBulkInput(rawInput)
        if (targets.isEmpty()) {
            AppMessages.show(getString(R.string.msg_no_valid_urls))
            return
        }
        viewModelScope.launch {
            transientState.update { it.copy(isSearching = true, searchError = null) }
            val resolvedTracks = mutableListOf<MusicTrack>()
            for (target in targets) {
                resolveUrlTarget(target, resolvedTracks)
            }
            transientState.update { it.copy(isSearching = false) }
            if (resolvedTracks.isEmpty()) {
                AppMessages.show(getString(R.string.msg_url_no_tracks))
            } else {
                enqueueTracks(resolvedTracks)
            }
        }
    }

    private suspend fun resolveUrlTarget(
        target: YtUrlTarget,
        out: MutableList<MusicTrack>,
    ) {
        when (target) {
            is YtUrlTarget.Track -> out.add(MusicTrack(videoId = target.videoId, title = target.videoId))
            is YtUrlTarget.Playlist -> fetchCollectionTracks(target.listId, out)
            is YtUrlTarget.Browse -> fetchCollectionTracks(target.browseId, out)
        }
    }

    private suspend fun fetchCollectionTracks(
        id: String,
        out: MutableList<MusicTrack>,
    ) {
        try {
            val collection = Networking.browseCollection(id, loadAllPages = true)
            out.addAll(collection.tracks)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            AppMessages.show(getString(R.string.error_collection_load))
        }
    }

    private fun openCollection(
        browseId: String,
        title: String,
        kind: CollectionKind,
    ) {
        browseJob?.cancel()
        browseJob =
            viewModelScope.launch {
                transientState.update {
                    it.copy(
                        activeCollection =
                            MusicCollection(
                                browseId = browseId,
                                title = title,
                                kind = kind,
                            ),
                        isLoadingCollection = true,
                        collectionError = null,
                    )
                }
                try {
                    val loaded = Networking.browseCollection(browseId, loadAllPages = true)
                    transientState.update {
                        it.copy(activeCollection = loaded, isLoadingCollection = false, collectionError = null)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    transientState.update {
                        it.copy(
                            isLoadingCollection = false,
                            collectionError = e.message ?: getString(R.string.error_collection_load),
                        )
                    }
                }
            }
    }

    private fun loadMoreCollectionTracks() {
        val current = transientState.value.activeCollection ?: return
        val token = current.continuationToken ?: return
        if (transientState.value.isLoadingCollection) return
        viewModelScope.launch {
            transientState.update { it.copy(isLoadingCollection = true) }
            try {
                val page = Networking.browseContinuation(token, current.artist, current.title)
                val merged = (current.tracks + page.tracks).distinctBy { it.videoId }
                transientState.update {
                    it.copy(
                        activeCollection =
                            current.copy(tracks = merged, continuationToken = page.nextContinuationToken),
                        isLoadingCollection = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                transientState.update { it.copy(isLoadingCollection = false) }
            }
        }
    }

    private fun enqueueTracks(tracks: List<MusicTrack>) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            val settings = repository.prefs.readSettings()
            val summary =
                repository.enqueueTracks(
                    tracks = tracks,
                    format = settings.preferredFormat,
                    skipDuplicates = settings.skipDuplicates,
                )
            if (summary.addedCount > 0) {
                HoardService.start(getApplication())
                val msg =
                    if (summary.skippedDuplicateCount > 0) {
                        getString(R.string.msg_queued_with_skipped, summary.addedCount, summary.skippedDuplicateCount)
                    } else {
                        getString(R.string.msg_queued_tracks, summary.addedCount)
                    }
                AppMessages.show(msg)
            } else {
                AppMessages.show(getString(R.string.msg_all_duplicates_skipped))
            }
        }
    }

    private fun resumeQueue() {
        viewModelScope.launch {
            repository.resumeAll()
            HoardService.start(getApplication())
        }
    }

    private fun retryFailedQueue() {
        viewModelScope.launch {
            repository.retryFailed()
            HoardService.start(getApplication())
        }
    }

    private fun retrySingleTrack(videoId: String) {
        viewModelScope.launch {
            repository.updateStatus(videoId, DownloadState.QUEUED, "")
            HoardService.start(getApplication())
        }
    }

    private fun clearCompletedHistory() {
        viewModelScope.launch {
            repository.clearCompleted()
            AppMessages.show(getString(R.string.msg_completed_cleared))
        }
    }

    private fun saveTagEdits(edits: TrackTagEdits) {
        viewModelScope.launch {
            val updated = repository.applyTagEdits(edits) ?: return@launch
            if (updated.downloadState == DownloadState.DONE && updated.mediaStoreUri.isNotBlank()) {
                val ok =
                    writer.retagExistingFile(
                        contentUriString = updated.mediaStoreUri,
                        format = updated.audioFormat,
                        tags = updated.toAudioTags(coverArt = null, includeLyrics = true),
                    )
                AppMessages.show(
                    getString(if (ok) R.string.msg_tags_updated_file else R.string.msg_tags_updated_db_only),
                )
            } else {
                AppMessages.show(getString(R.string.msg_tags_saved))
            }
        }
    }

    private fun updateSettings(action: HoarderAction.UpdateSettings) {
        viewModelScope.launch {
            action.preferredFormat?.let { repository.prefs.setPreferredFormat(it) }
            action.maxConcurrency?.let { repository.prefs.setMaxConcurrency(it) }
            action.folderLayout?.let { repository.prefs.setFolderLayout(it) }
            action.embedCoverArt?.let { repository.prefs.setEmbedCoverArt(it) }
            action.embedLyrics?.let { repository.prefs.setEmbedLyrics(it) }
            action.skipDuplicates?.let { repository.prefs.setSkipDuplicates(it) }
        }
    }

    private fun getString(
        resId: Int,
        vararg args: Any,
    ): String = getApplication<Application>().getString(resId, *args)

    private data class TransientUiState(
        val searchQuery: String = "",
        val searchScope: SearchScope = SearchScope.SONGS,
        val searchResults: List<SearchResultItem> = emptyList(),
        val isSearching: Boolean = false,
        val searchError: String? = null,
        val activeCollection: MusicCollection? = null,
        val isLoadingCollection: Boolean = false,
        val collectionError: String? = null,
        val libraryQuery: String = "",
    )

    /** Factory creating [HoarderViewModel] bound to [Application]. */
    companion object {
        fun factory(application: Application): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = HoarderViewModel(application) as T
            }
    }
}
