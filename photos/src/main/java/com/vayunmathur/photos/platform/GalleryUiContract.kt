package com.vayunmathur.photos.platform

import com.vayunmathur.photos.data.Photo

/**
 * The UI contract between [GalleryViewModel] and the two screens the store listing is
 * captured from.
 *
 * Those screens take a state value plus an actions interface rather than the ViewModel
 * itself, so they can be rendered by a `@Preview` — see `src/screenshotTest`. It lives in
 * `util` rather than `ui` so the dependency runs one way: `ui` depends on `util`, and the
 * ViewModel implements the interface.
 *
 * Only the gallery and people grids are split this way. The rest of the app (the editor,
 * the map, the viewer) still takes the ViewModel directly — none of them can render
 * without a real image anyway.
 */

/** Everything the gallery grid draws. */
data class GalleryUiState(
    val photos: List<Photo> = emptyList(),
    /**
     * True while the first library emission is still in flight. An empty
     * [photos] list is only a genuine empty library when this is false;
     * while true the screen shows the scaffold refresh indicator over
     * an empty box, never the empty state. Defaults false so previews/tests that hand rows (or a
     * deliberate empty) directly render them as loaded.
     */
    val isLoading: Boolean = false,
    val selectedIds: Set<Long> = emptySet(),
    val isRefreshing: Boolean = false,
    val searchQuery: String = "",
    val searchResults: List<Photo> = emptyList(),
    val searchAiState: SearchAiState = SearchAiState.READY,
    val ocrCount: Int = 0,
    val ocrTargetCount: Int = 0,
    val clipCount: Int = 0,
    val clipTargetCount: Int = 0,
    /** Existing albums, for the "Add to album" picker's list of destinations. */
    val albums: List<Album> = emptyList(),
)

/** Everything the people grid draws. */
data class PeopleUiState(
    val people: List<PersonCluster> = emptyList(),
    /** False when the MobileFaceNet model is absent; the screen then explains why it is empty. */
    val modelsAvailable: Boolean = true,
    val indexing: Boolean = false,
    val faceScannedCount: Int = 0,
    val faceTargetCount: Int = 0,
)

/** Everything the albums grid draws. */
data class AlbumsUiState(
    val albums: List<Album> = emptyList(),
    /** Built-in collections rendered as icon tiles above the regular albums. */
    val defaultAlbums: List<DefaultAlbum> = emptyList(),
)

/**
 * A built-in collection shown as an album tile with an icon instead of a
 * cover photo. Trash and the Secure Folder live in their own stores (trashed
 * MediaStore rows; the encrypted vault), so they cannot be an [Album] — the
 * screen maps [kind] to its icon, title and destination route.
 */
data class DefaultAlbum(
    val kind: DefaultAlbumKind,
    /**
     * Photo count shown under the tile, or null to hide the count line (e.g.
     * the vault is locked, so its size stays private).
     */
    val count: Int? = null,
    /** Cover photo drawn instead of the icon (Favorites: its newest item), if any. */
    val cover: Photo? = null,
)

/** Which built-in collection a [DefaultAlbum] tile opens. */
enum class DefaultAlbumKind {
    FAVORITES,
    TRASH,
    SECURE_FOLDER,
}

/**
 * Gallery callbacks. Every method has a no-op default so a preview can render the screen
 * without supplying behaviour — [Noop] is the whole implementation a preview needs.
 *
 * [GalleryViewModel] implements the first four directly. The last two cannot live on a
 * ViewModel: both need an activity-result launcher (and, for the vault, a biometric
 * prompt), so the binder supplies them.
 */
interface GalleryActions {
    fun setSearchQuery(query: String) {}
    fun toggleSelection(id: Long) {}
    fun clearSelection() {}
    fun runSync() {}

    /** Biometric-unlock the vault, then move the current selection into it. */
    fun moveSelectionToSecureFolder() {}

    /** Ask MediaStore to trash the current selection. */
    fun trashSelection() {}

    /**
     * Favorite the current selection, or unfavorite it when every selected item
     * already is one (a mixed selection is favorited). Goes through a MediaStore
     * request launcher, so the binder supplies it.
     */
    fun toggleFavoriteSelection() {}

    /**
     * Move the current selection into album [name] (created on first use),
     * through the MediaStore folder mechanism. Needs a write-consent launcher, so
     * the binder supplies it.
     */
    fun addSelectionToAlbum(name: String) {}

    /** Shared constants and helpers for GalleryActions. */
    companion object {
        val Noop: GalleryActions = object : GalleryActions {}
    }
}

/** A person cluster (or user-merged face group) and the library photos they appear in. */
data class PersonCluster(
    val id: Long,
    /** The name the user picked from their contacts, or null while unnamed. */
    val name: String?,
    val coverPhoto: Photo,
    val faceLeft: Float,
    val faceTop: Float,
    val faceRight: Float,
    val faceBottom: Float,
    val photos: List<Photo>,
    /** True when this tile merges 2+ constituent face clusters and can be ungrouped. */
    val isMergedGroup: Boolean = false,
    /** Constituent Room [com.vayunmathur.photos.data.Person.id] rows represented by this tile. */
    val memberIds: List<Long> = listOf(id),
)

/**
 * A MediaStore bucket (album) and the library photos in it, newest first.
 *
 * [name] is the BUCKET_DISPLAY_NAME, or [UNKNOWN_NAME] when the row has no
 * bucket (see [GalleryViewModel.albums]); the screen resolves that sentinel
 * to R.string.albums_unknown.
 */
data class Album(
    val name: String,
    val coverPhoto: Photo,
    val photos: List<Photo>,
) {
    /** Photo count shown under the album tile. */
    val count: Int get() = photos.size

    /** Shared constants and helpers for Album. */
    companion object {
        const val UNKNOWN_NAME = "__unknown__"
    }
}

/**
 * The faces detected in one photo, plus the dimensions their boxes are
 * normalised against — the display-orientation dimensions of the detection
 * bitmap, which is what the overlay needs to rebuild the letterbox rect.
 */
data class PhotoFaceBoxes(
    val srcWidth: Int,
    val srcHeight: Int,
    val faces: List<FaceBox>,
)

/** One face box (normalised 0..1) and the person it was grouped into, if any. */
data class FaceBox(
    val clusterId: Long?,
    val name: String?,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** Availability of on-device semantic search, for the search UI. */
enum class SearchAiState {
    /** The bundled TinyCLIP model loaded and is serving embeddings. */
    READY,

    /** The bundled model could not be loaded, so only OCR/filename search works. */
    UNAVAILABLE,
}
