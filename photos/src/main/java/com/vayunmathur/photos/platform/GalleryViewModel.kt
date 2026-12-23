package com.vayunmathur.photos.platform

import com.vayunmathur.photos.domain.FaceClusterConfig
import com.vayunmathur.photos.domain.FaceGroupMember
import com.vayunmathur.photos.domain.faceGroupComparator
import com.vayunmathur.photos.domain.groupFaceMembers
import android.app.Application
import android.database.sqlite.SQLiteException
import android.net.Uri
import com.vayunmathur.library.log.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vayunmathur.photos.data.FaceRepository
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.data.PhotoScanRepository
import com.vayunmathur.photos.data.PhotosRepository
import com.vayunmathur.photos.data.PhotosPrefs
import com.vayunmathur.photos.platform.FavoriteToggler
import com.vayunmathur.photos.platform.MediaStoreFavoriteRequests
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import androidx.work.WorkInfo

/**
 * ViewModel for the photos gallery screen.
 *
 * Owns:
 *  - the observable list of [Photo]s (backed by the DAO Flow)
 *  - OCR search query and asynchronously fetched search results
 *  - multi-select state (set of photo ids)
 *  - OCR feature-enabled flag (DataStore) and OCR progress counters (Flow)
 *  - sync worker entry-point side effects
 */
@OptIn(FlowPreview::class)
class GalleryViewModel(
    application: Application,
    internal val repository: PhotoStore = PhotoStoreRepository(application),
    private val scanRepository: PhotoScanStore = PhotoScanStoreRepository(application),
    private val faceRepository: FaceStore = FaceStoreRepository(application),
) : AndroidViewModel(application), GalleryActions {

    private val dataStore = PhotosPrefs.get(application)

    /**
     * User-chosen album covers, `albumName -> photoId`. MediaStore has no per-folder
     * cover concept, so this is the one piece of app-side album *metadata* (not
     * membership, which stays in MediaStore folders). Seeded from DataStore in
     * [init] and folded into [albums]; a null/absent entry falls back to the
     * newest photo in the bucket.
     */
    private val _albumCovers = MutableStateFlow<Map<String, Long>>(emptyMap())

    /**
     * A pending album move awaiting the MediaStore write-consent result. Set by
     * [requestAlbumMove] before the binder launches [android.provider.MediaStore.createWriteRequest],
     * consumed by [consumePendingMove] on RESULT_OK. Held here rather than in
     * Compose state so the launcher callback never reads a stale closure.
     */
    private var pendingMove: Pair<List<Photo>, String?>? = null

    /** Single shared library flow; albums and people combine on it directly to avoid a second WhileSubscribed hop. */
    private val allPhotosFlow: Flow<List<Photo>> = repository.getAllFlow()

    /** True once the first library emission has been projected into [galleryPhotos] (even when empty). */
    private val _hasLoaded = MutableStateFlow(false)
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    /** True until the first library emission has been projected, false forever after. */
    val galleryLoading: StateFlow<Boolean> = _hasLoaded
        .map { !it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val photos: StateFlow<List<Photo>> = allPhotosFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _galleryPhotos = MutableStateFlow<List<Photo>>(emptyList())

    /** Untrashed gallery rows, filtered off-main and written before [hasLoaded] flips true. */
    val galleryPhotos: StateFlow<List<Photo>> = _galleryPhotos.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Photo>>(emptyList())
    val searchResults: StateFlow<List<Photo>> = _searchResults.asStateFlow()

    /**
     * Availability of on-device semantic search, updated on each search so the UI can explain
     * why AI results are missing when the bundled model fails to load. OCR/filename search is
     * unaffected.
     */
    private val _searchAiState = MutableStateFlow(SearchAiState.READY)
    val searchAiState: StateFlow<SearchAiState> = _searchAiState.asStateFlow()

    private val _selectedIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedIds: StateFlow<Set<Long>> = _selectedIds.asStateFlow()

    /**
     * Favourites through MediaStore's IS_FAVORITE (#912), shared by the viewer
     * and the grids. Held here so a request waiting on its system dialog
     * survives a configuration change; a granted request resyncs.
     */
    val favoriteToggler = FavoriteToggler(
        writeLocal = { ids, value -> repository.setFavorite(ids, value) },
        requests = MediaStoreFavoriteRequests(application.contentResolver),
        scope = viewModelScope,
        onApplied = { runSync() },
    )

    /** True while a media sync is enqueued or running (drives pull-to-refresh). */
    val isRefreshing: StateFlow<Boolean> = workInfosFlow(application, SyncWorker.WORK_NAME)
        .map { infos -> infos.any { it.state == WorkInfo.State.RUNNING } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /**
     * All indexing-progress counters behind one upstream flow (one DAO
     * query/observer instead of four — see PhotoDao.getIndexCountsFlow).
     * The individual counters below are projections of this single state.
     */
    private val indexCounts: StateFlow<com.vayunmathur.photos.data.IndexCounts> =
        repository.getIndexCountsFlow()
            .stateIn(
                viewModelScope, SharingStarted.WhileSubscribed(5_000),
                com.vayunmathur.photos.data.IndexCounts(),
            )

    val ocrCount: StateFlow<Int> = indexCounts.map { it.ocrCount }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /**
     * Photos that count toward on-device indexing: the denominator shared by the
     * OCR, CLIP and face progress bars, which all measure progress over the same
     * set of photos. One flow, so one observer and one query per write.
     */
    val indexTargetCount: StateFlow<Int> = indexCounts.map { it.targetCount }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /** Photos already embedded with TinyCLIP for semantic search (progress numerator). */
    val clipCount: StateFlow<Int> = indexCounts.map { it.clipCount }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /** True while the face-grouping worker is actively indexing. */
    val faceIndexing: StateFlow<Boolean> = workInfosFlow(application, FaceWorker.WORK_NAME)
        .map { infos -> infos.any { it.state == WorkInfo.State.RUNNING } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Photos already scanned for faces (progress numerator). */
    val faceScannedCount: StateFlow<Int> = indexCounts.map { it.faceScannedCount }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /**
     * Photos grouped by person-cluster, for the People view.
     *
     * A cluster's representative is derived here rather than stored: whichever of
     * its faces covers the most *source* pixels, which is the one that survives
     * being cropped into a thumbnail. Area is
     * `(right-left) * (bottom-top) * photo.width * photo.height`, and those two
     * fractions multiply against both dimensions, so the ranking is unaffected by
     * MediaStore's width/height being transposed for EXIF-rotated JPEGs.
     *
     * Deriving it also means the cover photo and the box always come from the
     * same face, so a trashed photo can no longer leave a box cropping an
     * unrelated image.
     */
    val people: StateFlow<List<PersonCluster>> =
        combine(
            allPhotosFlow,
            faceRepository.personsFlow(),
            faceRepository.faceGeometryFlow(),
        ) { allPhotos, persons, faces ->
            Triple(allPhotos, persons, faces)
        }
            // Every per-photo write during indexing re-emits upstream, far faster
            // than the UI can consume. Conflating ahead of the projection means
            // superseded snapshots are dropped instead of projected and thrown away.
            .conflate()
            .map { (allPhotos, persons, faces) ->
                val byId = allPhotos.filter { !it.isTrashed }.associateBy { it.id }
                val facesByCluster = faces.groupBy { it.clusterId }
                val grouped = groupFaceMembers(
                    persons.map { FaceGroupMember(it.id, it.name, it.groupId, it.groupName, it.sortOrder) }
                )
                grouped.mapNotNull { group ->
                    val groupFaces = group.memberIds.flatMap { memberId ->
                        facesByCluster[memberId].orEmpty()
                            .mapNotNull { face -> byId[face.photoId]?.let { face to it } }
                    }
                    if (groupFaces.isEmpty()) return@mapNotNull null
                    // Tiny groups are mostly strangers in the background; a named or
                    // user-merged one is the user's choice and always shows.
                    if (groupFaces.size < FaceClusterConfig.MIN_CLUSTER_FACES &&
                        group.name == null &&
                        !group.isMergedGroup
                    ) {
                        return@mapNotNull null
                    }
                    val (bestFace, bestPhoto) = groupFaces.maxBy { (face, photo) ->
                        (face.right - face.left).toDouble() * (face.bottom - face.top) *
                            photo.width * photo.height
                    }
                    val cluster = PersonCluster(
                        id = group.id,
                        name = group.name,
                        coverPhoto = bestPhoto,
                        faceLeft = bestFace.left,
                        faceTop = bestFace.top,
                        faceRight = bestFace.right,
                        faceBottom = bestFace.bottom,
                        photos = groupFaces.map { it.second }
                            .distinctBy { it.id }
                            .sortedByDescending { it.date },
                        isMergedGroup = group.isMergedGroup,
                        memberIds = group.memberIds,
                    )
                    cluster to group.sortOrder
                }
                    .sortedWith(
                        faceGroupComparator(
                            sortOrderOf = { it.second },
                            photoCountOf = { it.first.photos.size },
                            idOf = { it.first.id },
                        ),
                    )
                    .map { it.first }
            }
            // Per-photo writes during indexing re-emit the source flows constantly;
            // drop emissions where the projected cluster list is unchanged (value
            // equality of the PersonCluster data class) so the grid doesn't churn.
            // The representative can legitimately change mid-scan, so real changes
            // still get through.
            .distinctUntilChanged()
            // Below flowOn, so the O(library) projection *and* the deep list
            // comparison above both run off the main thread. Without this,
            // stateIn(viewModelScope) runs every one of them on Main.immediate,
            // which is what delayed a freshly-entered name from reaching the grid.
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Number of detected faces (i.e. people) per photo, for the photo detail overlay. */
    val faceCountByPhoto: StateFlow<Map<Long, Int>> =
        faceRepository.faceGeometryFlow()
            .conflate()
            .map { faces -> faces.groupBy { it.photoId }.mapValues { (_, list) -> list.size } }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /**
     * Photos grouped by MediaStore bucket (album), for the Albums view.
     *
     * Derived from the photos flow rather than a DAO distinct query, mirroring
     * the [people] style: the cover photo (newest in the album) travels with
     * the group so the tile needs no second lookup. Trashed photos are
     * excluded, like the gallery grid. Null/blank buckets (rows written before
     * the album column existed, or MediaStore rows with no bucket) fall back to
     * [Album.UNKNOWN_NAME]; the screen resolves that to
     * R.string.albums_unknown.
     */
    val albums: StateFlow<List<Album>> =
        combine(allPhotosFlow, _albumCovers) { allPhotos, covers -> allPhotos to covers }
            .conflate()
            .map { (allPhotos, covers) ->
                allPhotos.filter { !it.isTrashed }
                    .groupBy { it.album?.takeIf { name -> name.isNotBlank() } ?: Album.UNKNOWN_NAME }
                    .map { (name, albumPhotos) ->
                        // getAllFlow is ORDER BY date DESC, so the first row is
                        // the album's newest photo — the default cover. A
                        // user-chosen cover overrides it when that photo is still
                        // in the bucket.
                        val cover = covers[name]?.let { id -> albumPhotos.firstOrNull { it.id == id } }
                            ?: albumPhotos.first()
                        Album(
                            name = name,
                            coverPhoto = cover,
                            photos = albumPhotos,
                        )
                    }
                    .sortedBy { it.name.lowercase() }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * The Favourites album (#912): items favourited in MediaStore, newest first
     * (getAllFlow is ORDER BY date DESC). Trashed items are left out, like every
     * other album; MediaStore keeps their flag, so a restored favourite returns.
     */
    val favorites: StateFlow<List<Photo>> = repository.getFavoritesFlow()
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Face geometry per photo, for the viewer's face overlay. Combined with the
     * clusters because the label text lives on [com.vayunmathur.photos.data.Person],
     * not on the face row — which is also why [faceCountByPhoto] can't be reused.
     */
    val faceBoxesByPhoto: StateFlow<Map<Long, PhotoFaceBoxes>> =
        combine(faceRepository.faceGeometryFlow(), faceRepository.personsFlow()) { faces, persons ->
            faces to persons
        }
            .conflate()
            .map { (faces, persons) ->
                val grouped = groupFaceMembers(
                    persons.map { FaceGroupMember(it.id, it.name, it.groupId, it.groupName, it.sortOrder) }
                )
                val groupByMember = HashMap<Long, com.vayunmathur.photos.domain.ResolvedFaceGroup>()
                for (group in grouped) {
                    for (memberId in group.memberIds) groupByMember[memberId] = group
                }
                faces.groupBy { it.photoId }.mapValues { (_, rows) ->
                    PhotoFaceBoxes(
                        // Duplicated across a photo's rows, so any one of them serves.
                        srcWidth = rows.first().srcWidth,
                        srcHeight = rows.first().srcHeight,
                        faces = rows.map { row ->
                            val resolved = row.clusterId?.let { groupByMember[it] }
                            FaceBox(
                                clusterId = resolved?.id ?: row.clusterId,
                                name = resolved?.name,
                                left = row.left,
                                top = row.top,
                                right = row.right,
                                bottom = row.bottom,
                            )
                        },
                    )
                }
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    init {
        viewModelScope.launch {
            allPhotosFlow
                .map { all -> all.filter { !it.isTrashed } }
                .flowOn(Dispatchers.Default)
                .distinctUntilChanged()
                .collect { visible ->
                    _galleryPhotos.value = visible
                    _hasLoaded.value = true
                }
        }

        // Restore user-chosen album covers.
        viewModelScope.launch {
            val json = dataStore.getStringAwait(ALBUM_COVERS_KEY)
            if (!json.isNullOrBlank()) {
                runCatching { Json.decodeFromString<Map<String, Long>>(json) }
                    .getOrNull()?.let { _albumCovers.value = it }
            }
        }

        // Debounced search: re-query whenever the query string changes.
        viewModelScope.launch {
            _searchQuery
                .debounce(SEARCH_DEBOUNCE_MS)
                .collectLatest { query ->
                    if (query.isBlank()) {
                        _searchResults.value = emptyList()
                        return@collectLatest
                    }
                    val results = withContext(Dispatchers.IO) {
                        combinedSearch(query)
                    }
                    Log.dev(TAG, "Search '$query' returned ${results.size} photos")
                    _searchResults.value = results
                }
        }
    }

    /**
     * Combine the two on-device search signals, then order the result set
     * chronologically for the search menu — the query acts as a *filter*, not a
     * ranking:
     *  - OCR/name search: the existing case-insensitive LIKE over recognised text
     *    and file name.
     *  - Semantic search: embed the query on-device with TinyCLIP and
     *    cosine-compare it against stored image embeddings (see [ClipEmbedder]);
     *    keep matches at/above [SEMANTIC_THRESHOLD], capped to the top
     *    [MAX_SEMANTIC_RESULTS].
     *
     * The semantic cosine similarity, the [SEMANTIC_THRESHOLD]/[MAX_SEMANTIC_RESULTS]
     * cap and the [OCR_MATCH_BOOST] still decide **membership** (which photos are
     * relevant enough to include). Once that set is chosen, matches are
     * de-duplicated by photo id and displayed **most-recent-first**, like the
     * main grid — so the search bar reads as a chronological filter rather than a
     * relevance-ranked list.
     */
    private suspend fun combinedSearch(query: String): List<Photo> {
        // (a) OCR + filename LIKE search (existing behaviour).
        val ocrHits = try {
            repository.searchPhotos(query)
        } catch (e: SQLiteException) {
            Log.error(TAG, "searchPhotos failed", e)
            emptyList()
        }
        val ocrIds = ocrHits.map { it.id }.toSet()

        // (b) Semantic search: embed the query on-device with TinyCLIP, then cosine vs stored
        // image embeddings. Inert (empty) if the model can't load; the AI-state flow is updated
        // so the UI can explain why.
        val semanticById: Map<Long, Float> = try {
            val textEmb = ClipEmbedder.textEmbedding(getApplication(), query)
            _searchAiState.value = SearchAiState.READY
            scanRepository.getClipEmbeddings()
                .asSequence()
                .map { it.id to ClipEmbedder.cosine(textEmb, ClipEmbedder.bytesToFloats(it.clipEmbedding)) }
                .filter { it.second >= SEMANTIC_THRESHOLD }
                .sortedByDescending { it.second }
                .take(MAX_SEMANTIC_RESULTS)
                .toMap()
        } catch (e: IllegalStateException) {
            Log.error(TAG, "semantic search failed", e)
            _searchAiState.value = SearchAiState.UNAVAILABLE
            emptyMap()
        } catch (e: IOException) {
            Log.error(TAG, "semantic search failed", e)
            _searchAiState.value = SearchAiState.UNAVAILABLE
            emptyMap()
        }

        // (c) Merge + dedupe by id, ranked by combined score. Include ocrHits in
        // the lookup so literal matches are never lost if the photos cache is cold.
        val photoById = (photos.value + ocrHits).associateBy { it.id }
        val ids = LinkedHashSet<Long>().apply {
            addAll(ocrIds)
            addAll(semanticById.keys)
        }
        return ids.mapNotNull { id ->
            val photo = photoById[id] ?: return@mapNotNull null
            if (photo.isTrashed) return@mapNotNull null
            photo
        }.sortedByDescending { it.date }
    }

    override fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    override fun toggleSelection(id: Long) {
        _selectedIds.update { if (id in it) it - id else it + id }
    }

    override fun clearSelection() {
        _selectedIds.value = emptySet()
    }

    fun deletePhoto(photo: Photo) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.delete(photo)
        }
    }

    /**
     * Move a photo to trash in the DB immediately (so the viewer/grid drop it
     * without waiting for the MediaStore resync). The file itself is trashed via
     * the MediaStore request in the UI; [runSync] later reconciles the rest.
     */
    fun trashPhotoLocally(photo: Photo) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.setTrashed(photo.id)
        }
    }

    /**
     * Watches MediaStore while the gallery is foregrounded (see
     * [ForegroundMediaObserver]). Started/stopped by the gallery binder on
     * ON_START/ON_STOP and stopped again in [onCleared], so the
     * registration never outlives the foreground. Tests may replace this
     * with an observer over a fake registrar.
     */
    internal var foregroundObserver: ForegroundMediaObserver = ForegroundMediaObserver(
        registrar = AndroidMediaStoreRegistrar(application.contentResolver),
        scope = viewModelScope,
        onTriggered = { uris -> importTriggeredPhotos(uris) },
    )

    /** Start the foreground MediaStore observer (idempotent) and catch up any background changes. */
    fun startForegroundObserving() {
        foregroundObserver.start()
        catchUpOnForeground()
    }

    /** Stop the foreground MediaStore observer (idempotent, no leak). */
    fun stopForegroundObserving() = foregroundObserver.stop()

    /**
     * Fast incremental catch-up when returning to the foreground: if MediaStore's
     * generation advanced while Photos was backgrounded (e.g. a shot taken in
     * Camera), import only rows modified since the stored watermark right away
     * instead of waiting on WorkManager's background scheduler.
     */
    private fun catchUpOnForeground() {
        if (foregroundImportHook != null || runSyncHook != null) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val app = getApplication<Application>()
                val prefs = PhotosPrefs.get(app)
                val lastGen = prefs.getLong("last_photos_generation") ?: return@launch
                if (lastGen <= 0L) return@launch
                val currentGen = android.provider.MediaStore.getGeneration(
                    app,
                    android.provider.MediaStore.VOLUME_EXTERNAL,
                )
                if (currentGen <= lastGen) return@launch
                val ok = syncPhotos(app, resolveRepository(), null, lastGen)
                if (ok) {
                    enqueueTrailingEnrichment()
                }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.status("GalleryViewModel", "Foreground MediaStore catch-up failed", e)
            }
        }
    }

    /**
     * Test seam: unit tests have no WorkManager initializer, so they set
     * this to record instead of doing the real metadata import. Production
     * leaves it null.
     */
    internal var foregroundImportHook: (suspend (List<Uri>) -> Unit)? = null

    /**
     * Test seam mirroring [foregroundImportHook] for the trailing
     * enrichment enqueues that follow a foreground import.
     */
    internal var trailingEnrichmentHook: (() -> Unit)? = null

    /**
     * Import just-changed [uris] on the foreground fast path: metadata
     * only ([syncTriggeredPhotos] — item-URI selection, Room upsert, no
     * full scan, no inline EXIF, no watermark write), so the new rows emit
     * from [galleryPhotos] within moments of the change. Enrichment
     * (EXIF/OCR/face/CLIP) trails in its own workers over the
     * already-visible rows.
     */
    internal suspend fun importTriggeredPhotos(uris: List<Uri>) {
        foregroundImportHook?.let { hook ->
            hook(uris)
            return
        }
        val imported = withContext(Dispatchers.IO) {
            syncTriggeredPhotos(getApplication(), resolveRepository(), uris)
        }
        if (imported) enqueueTrailingEnrichment()
    }

    private fun enqueueTrailingEnrichment() {
        trailingEnrichmentHook?.invoke() ?: run {
            val app = getApplication<Application>()
            ExifWorker.enqueue(app)
            OCRWorker.enqueue(app)
            FaceWorker.enqueue(app)
            ClipWorker.enqueue(app)
        }
    }

    override fun onCleared() {
        foregroundObserver.stop()
        super.onCleared()
    }

    /**
     * Test seam mirroring [workInfosOverride] below: unit tests have no
     * WorkManager initializer, so they set this to a no-op (or a recorder).
     * Production leaves it null to enqueue the real sync. Behavior-preserving:
     * the default path is unchanged.
     */
    internal var runSyncHook: (() -> Unit)? = null

    override fun runSync() {
        runSyncHook?.invoke() ?: SyncWorker.runOnce(getApplication())
    }

    /**
     * Index the single media [uri] into the gallery DB (so a freshly-captured
     * item handed to us via ACTION_VIEW exists before we open it), then return
     * its row id on the main thread. Also kicks a full background sync so the
     * rest of the library is fresh for swiping. Returns null if the item
     * couldn't be resolved.
     */
    fun resolveAndIndex(uri: Uri, onResolved: (Long?) -> Unit) {
        viewModelScope.launch {
            val id = withContext(Dispatchers.IO) {
                try {
                    syncPhotos(getApplication(), resolveRepository(), listOf(uri))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.error(TAG, "resolveAndIndex sync failed for $uri", e)
                }
                repository.getByUri(uri.toString()).firstOrNull()?.id
            }
            runSync()
            onResolved(id)
        }
    }

    fun enqueueSync() {
        SyncWorker.enqueue(getApplication())
    }

    /**
     * The library photos a person-cluster appears in, newest first.
     *
     * Resolved on demand so the viewer doesn't have to collect the whole [people]
     * list (and recompute every cluster's cover photo) just to answer this for the
     * one face that was tapped.
     */
    suspend fun photosForCluster(clusterId: Long): List<Photo> {
        val ids = faceRepository.photoIdsForCluster(clusterId).toSet()
        if (ids.isEmpty()) return emptyList()
        return photos.value.filter { it.id in ids && !it.isTrashed }
    }

    /** Name a person cluster or merged face group, or clear its name with null. */
    fun setPersonName(id: Long, name: String?) {
        // No Dispatchers.IO: Room runs suspend DAO functions on its own
        // dispatcher already, so naming an IO dispatcher here only queued the
        // write behind whatever image work was occupying it.
        viewModelScope.launch {
            faceRepository.setPersonName(id, name)
        }
    }

    /** Losslessly merge face cluster/group [sourceId] onto [targetId]. */
    fun mergePersons(sourceId: Long, targetId: Long) {
        viewModelScope.launch {
            faceRepository.mergePersons(sourceId, targetId)
        }
    }

    /** Losslessly ungroup a merged face group back into its constituent clusters. */
    fun ungroupPerson(groupId: Long) {
        viewModelScope.launch {
            faceRepository.ungroupPerson(groupId)
        }
    }

    /** Persist the user's custom People-grid order for [orderedIds]. */
    fun reorderPeople(orderedIds: List<Long>) {
        viewModelScope.launch {
            faceRepository.reorderPeople(orderedIds)
        }
    }

    // ------------------------------------------------------------------
    // Albums (MediaStore folder moves)
    // ------------------------------------------------------------------

    /**
     * Record a pending move of [photos] into [album] (null = remove from album)
     * for the binder to run [android.provider.MediaStore.createWriteRequest]
     * against; [consumePendingMove] performs the actual move once write access is
     * granted.
     */
    fun requestAlbumMove(photos: List<Photo>, album: String?) {
        pendingMove = photos to album
    }

    /**
     * Run the move recorded by [requestAlbumMove], if any. Returns true when a
     * move was pending (and started), so the caller knows not to fall back to the
     * trash/delete refresh path that shares the same result launcher.
     */
    fun consumePendingMove(): Boolean {
        val move = pendingMove ?: return false
        pendingMove = null
        moveToAlbum(move.first, move.second)
        return true
    }

    /**
     * Drop the move recorded by [requestAlbumMove] without performing it.
     *
     * The launchers that run the write-consent request must call this when
     * that request ends without RESULT_OK (user denied/cancelled): the move
     * was never granted, so nothing may perform it later. Leaving it in
     * place lets the next RESULT_OK delivered to a shared launcher (a trash,
     * delete or secure-folder grant) consume the stale move and relocate
     * photos the user explicitly refused to move, while also swallowing
     * that action's own clear-selection/resync.
     */
    fun abandonPendingMove() {
        pendingMove = null
    }

    /**
     * Persist the RELATIVE_PATH move for [photos] into [album] (null = move back
     * to the media root), then reflect the new bucket locally and resync. Write
     * access must already be granted (see [requestAlbumMove]).
     */
    fun moveToAlbum(photos: List<Photo>, album: String?) {
        if (photos.isEmpty()) return
        val target = album?.takeIf { it.isNotBlank() }
        viewModelScope.launch(Dispatchers.IO) {
            val movedIds = AlbumMediaStore.applyMove(getApplication(), photos, target)
            if (movedIds.isNotEmpty()) {
                // Column-targeted so the optimistic update never nulls a clipEmbedding.
                repository.setAlbum(movedIds, target)
            }
            clearSelection()
            runSync()
        }
    }

    /** Choose which photo represents [albumName] in the Albums grid. */
    fun setAlbumCover(albumName: String, photoId: Long) {
        val updated = _albumCovers.value + (albumName to photoId)
        _albumCovers.value = updated
        viewModelScope.launch { dataStore.setString(ALBUM_COVERS_KEY, Json.encodeToString(updated)) }
    }

    /** Shared constants and helpers for GalleryViewModel. */
    companion object {
        private const val TAG = "GalleryViewModel"

        /** DataStore key holding the `albumName -> photoId` cover map as JSON. */
        private const val ALBUM_COVERS_KEY = "album_covers"

        /**
         * Minimum cosine similarity for a photo to count as a semantic match.
         * Single most-important tunable knob. SigLIP2 is sigmoid-trained and
         * 768-d, so its cosine distribution differs from the previous 512-d
         * embedding space — **retune this against real photos** after the move to
         * TinyCLIP. Higher = stricter/fewer, lower = looser/more; results
         * are ranked and capped so the best matches still surface first.
         */
        private const val SEMANTIC_THRESHOLD = 0.15f

        /** Cap on semantic matches merged into results (keeps the grid relevant). */
        private const val MAX_SEMANTIC_RESULTS = 100

        /** Search re-query debounce window. */
        private const val SEARCH_DEBOUNCE_MS = 150L
    }
}

@Suppress("FunctionName")
fun GalleryViewModelFactory(
    application: Application,
    repository: PhotosRepository,
): ViewModelProvider.Factory = viewModelFactory {
    initializer { GalleryViewModel(application, PhotoStoreRepository(application, repository)) }
}


/**
 * Back-door for [resolveAndIndex]: the production [PhotoStore] holds the real
 * [PhotosRepository] that [syncPhotos] needs. Tests never call resolveAndIndex.
 */
private fun GalleryViewModel.resolveRepository(): PhotosRepository =
    (repository as? PhotoStoreRepository)?.delegate
        ?: PhotosRepository.get(getApplication())
