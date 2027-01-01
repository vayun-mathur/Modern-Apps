package com.vayunmathur.musichoarder.platform

import com.vayunmathur.musichoarder.data.QueueTrackEntity
import com.vayunmathur.musichoarder.data.TrackTagEdits
import com.vayunmathur.musichoarder.domain.AudioFormat
import com.vayunmathur.musichoarder.domain.CollectionKind
import com.vayunmathur.musichoarder.domain.FolderLayout
import com.vayunmathur.musichoarder.domain.HoarderSettings
import com.vayunmathur.musichoarder.domain.MusicCollection
import com.vayunmathur.musichoarder.domain.MusicTrack
import com.vayunmathur.musichoarder.domain.SearchResultItem
import com.vayunmathur.musichoarder.domain.SearchScope

/** Immutable UI state rendered across all tabs, detail screens, and dialogs. */
data class HoarderUiState(
    val hasLoaded: Boolean = false,
    val searchQuery: String = "",
    val searchScope: SearchScope = SearchScope.SONGS,
    val searchResults: List<SearchResultItem> = emptyList(),
    val isSearching: Boolean = false,
    val searchError: String? = null,
    val activeCollection: MusicCollection? = null,
    val isLoadingCollection: Boolean = false,
    val collectionError: String? = null,
    val queueTracks: List<QueueTrackEntity> = emptyList(),
    val completedTracks: List<QueueTrackEntity> = emptyList(),
    val libraryQuery: String = "",
    val settings: HoarderSettings = HoarderSettings(),
    val progress: HoardProgressSnapshot = HoardProgressSnapshot(),
) {
    /** Look up any track across queue or completed library by [videoId]. */
    fun findTrack(videoId: String): QueueTrackEntity? =
        queueTracks.firstOrNull { it.videoId == videoId }
            ?: completedTracks.firstOrNull { it.videoId == videoId }
}

/** Unidirectional user actions dispatched from Compose screens to [HoarderViewModel]. */
sealed interface HoarderAction {
    /** Updates the search query input text. */
    data class UpdateSearchQuery(
        val query: String,
    ) : HoarderAction

    /** Switches search category (`Songs` / `Albums` / `Playlists` / `Artists`) and re-runs query. */
    data class SelectSearchScope(
        val scope: SearchScope,
    ) : HoarderAction

    /** Submits the current YouTube Music search query. */
    data object SubmitSearch : HoarderAction

    /** Expands one or more pasted YouTube / YouTube Music URLs into downloadable tracks. */
    data class PasteUrls(
        val rawInput: String,
    ) : HoarderAction

    /** Loads a YouTube Music Album, Playlist, or Artist collection detail screen. */
    data class OpenCollection(
        val browseId: String,
        val title: String,
        val kind: CollectionKind,
    ) : HoarderAction

    /** Loads the next page of tracks for [HoarderUiState.activeCollection]. */
    data object LoadMoreCollectionTracks : HoarderAction

    /** Enqueues a single track for concurrent download. */
    data class DownloadTrack(
        val track: MusicTrack,
    ) : HoarderAction

    /** Enqueues every track in [tracks] (one-tap "Download All"). */
    data class DownloadAll(
        val tracks: List<MusicTrack>,
        val collectionTitle: String = "",
    ) : HoarderAction

    /** Pauses all active and queued downloads. */
    data object PauseAll : HoarderAction

    /** Resumes all paused downloads. */
    data object ResumeAll : HoarderAction

    /** Retries all failed downloads. */
    data object RetryFailed : HoarderAction

    /** Cancels and removes one track from the queue or history. */
    data class RemoveTrack(
        val videoId: String,
    ) : HoarderAction

    /** Retries one failed or paused track immediately. */
    data class RetrySingleTrack(
        val videoId: String,
    ) : HoarderAction

    /** Clears all completed entries from the Library history list. */
    data object ClearCompleted : HoarderAction

    /** Updates the local Library tab search query. */
    data class UpdateLibraryQuery(
        val query: String,
    ) : HoarderAction

    /** Saves inline tag edits into Room and re-tags completed files in MediaStore in place. */
    data class SaveTagEdits(
        val edits: TrackTagEdits,
    ) : HoarderAction

    /** Updates any subset of [HoarderSettings]. */
    data class UpdateSettings(
        val preferredFormat: AudioFormat? = null,
        val maxConcurrency: Int? = null,
        val folderLayout: FolderLayout? = null,
        val embedCoverArt: Boolean? = null,
        val embedLyrics: Boolean? = null,
        val skipDuplicates: Boolean? = null,
    ) : HoarderAction
}
