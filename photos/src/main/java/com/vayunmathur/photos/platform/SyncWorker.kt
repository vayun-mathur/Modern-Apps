package com.vayunmathur.photos.platform

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import com.vayunmathur.library.log.Log
import androidx.core.database.getLongOrNull
import androidx.core.net.toUri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.ListenableWorker.Result as WorkResult
import com.vayunmathur.library.ocr.OcrEngine
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.photos.data.ClipResult
import com.vayunmathur.photos.data.FaceRepository
import com.vayunmathur.photos.data.OcrResult
import com.vayunmathur.photos.data.Person
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.data.PhotoFace
import com.vayunmathur.photos.data.PhotoScanRepository
import com.vayunmathur.photos.data.PhotoScanTarget
import com.vayunmathur.photos.data.PhotosRepository
import com.vayunmathur.photos.data.VideoData
import com.vayunmathur.photos.data.toJson
import com.vayunmathur.photos.domain.MIN_OCR_DIM
import com.vayunmathur.photos.domain.decodeForOcr
import com.vayunmathur.photos.domain.toLayout
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import android.database.CursorIndexOutOfBoundsException
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Sync Worker: a context implementation for sync worker. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): WorkResult = withContext(Dispatchers.IO) {
        trySetForeground(createForegroundInfo(), "SyncWorker")
        val repository = PhotosRepository.get(applicationContext)
        val scanRepository = PhotoScanRepository.get(applicationContext)
        val dataStore = DataStoreUtils.getInstance(applicationContext)
        
        val triggeredUris = triggeredContentUris
        val lastGeneration = dataStore.getLong("last_photos_generation") ?: 0L
        val currentGeneration = MediaStore.getGeneration(applicationContext, MediaStore.VOLUME_EXTERNAL)

        val syncOk = if (triggeredUris.isNotEmpty()) {
            syncPhotos(applicationContext, repository, triggeredUris.toList())
        } else {
            // Rows predating the mimeType column are invisible to an incremental
            // scan (their GENERATION_MODIFIED hasn't moved), so scan everything
            // until they're all backfilled.
            val needsMimeBackfill = scanRepository.countMissingMimeType() > 0
            syncLibrary(
                applicationContext, repository, lastGeneration, needsMimeBackfill,
                DataStoreOneTimeFlag(dataStore, FAVORITES_RESCAN_DONE_KEY),
                DataStoreOneTimeFlag(dataStore, GENERATION_RECOVERY_DONE_KEY),
            )
        }

        // EXIF placement (see exifRunsInline): a triggered sync's rows are
        // already upserted — visible in the gallery flow — so its EXIF pass
        // must not sit inline behind a possibly-large unscanned backlog,
        // delaying this worker's turnaround (and, under the unique-work
        // KEEP policy, the next trigger). It trails in ExifWorker instead.
        // A generation-complete sync keeps EXIF inline, ahead of the
        // watermark write below: that ordering is the watermark invariant.
        if (exifRunsInline(triggeredUris.isNotEmpty())) {
            setExifData(scanRepository, applicationContext)
        } else {
            ExifWorker.enqueue(applicationContext)
        }

        // OCR and face grouping are both always on (no opt-in). Each worker is
        // inert if its data/model assets are missing.
        OCRWorker.enqueue(applicationContext)
        FaceWorker.enqueue(applicationContext)
        ClipWorker.enqueue(applicationContext)

        // Generation watermark, written LAST and only after a successful
        // generation-complete sync (see generationWatermarkAfter): a triggered
        // sync imports only its own URIs, and a failed MediaStore query proves
        // nothing about changes at or below currentGeneration. Leaving the old
        // watermark intact on failure makes the next sync re-walk safely.
        if (syncOk) {
            generationWatermarkAfter(triggeredUris.isNotEmpty(), currentGeneration)?.let {
                dataStore.setLong("last_photos_generation", it)
            }
        }

        // Enqueue next observation
        enqueue(applicationContext)
        
        WorkResult.success()
    }

    private fun createForegroundInfo(): ForegroundInfo = applicationContext.syncForegroundInfo(
        notificationId = 101,
        channelId = "sync_worker",
        channelName = "Photo Sync",
        title = "Syncing Photos",
        text = "Indexing photos and extracting text...",
    )

    /** Shared constants and helpers for SyncWorker. */
    companion object {
        const val WORK_NAME = "SyncWorker"

        fun enqueue(context: Context) {
            val constraints = Constraints.Builder()
                .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
                .addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
                .setTriggerContentUpdateDelay(500, TimeUnit.MILLISECONDS)
                .setTriggerContentMaxDelay(2, TimeUnit.SECONDS)
                .build()

            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun runOnce(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}

/** OCR Worker: a context implementation for ocr worker. */
class OCRWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): WorkResult = withContext(Dispatchers.IO) {
        ocrMutex.withLock {
            trySetForeground(createForegroundInfo(), "OCRWorker")
            val scanRepository = PhotoScanRepository.get(applicationContext)
            runOCR(scanRepository, applicationContext)
            WorkResult.success()
        }
    }

    private fun createForegroundInfo(): ForegroundInfo = applicationContext.syncForegroundInfo(
        notificationId = 102,
        channelId = "ocr_worker",
        channelName = "Photo Indexing",
        title = "Analyzing Photos",
        text = "Reading text in your photos...",
    )

    /** Shared constants and helpers for OCRWorker. */
    companion object {
        private const val WORK_NAME = "OCRWorker"
        private val ocrMutex = Mutex() // Shared across all instances of OCRWorker


        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<OCRWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}

/**
 * A persisted "has this one-off job run yet" bit. An interface so the
 * once-only behaviour of [syncLibrary] is testable without DataStore.
 */
internal interface OneTimeFlag {
    suspend fun isSet(): Boolean
    suspend fun set()
}

private class DataStoreOneTimeFlag(
    private val dataStore: DataStoreUtils,
    private val key: String,
) : OneTimeFlag {
    override suspend fun isSet(): Boolean = dataStore.getBooleanAwait(key)
    override suspend fun set() = dataStore.setBoolean(key, true)
}

/**
 * Set once the post-upgrade full rescan for IS_FAVORITE (#912) has run.
 * MIGRATION_19_20 adds the column as 0 everywhere, and an incremental scan
 * only sees rows whose GENERATION_MODIFIED moved since the last sync, so
 * photos favourited in another app before the upgrade would never show up
 * without one full pass.
 */
internal const val FAVORITES_RESCAN_DONE_KEY = "favorites_rescan_done"

/**
 * Set once the one-time full rescan that repairs a possibly-poisoned
 * generation watermark has run. Between afeaa45a6 and the watermark fix, a
 * triggered sync (or a worker stopped during the EXIF pass after afeaa45a6
 * moved the watermark ahead of it) could persist a watermark past changes
 * no sync ever imported, and every later incremental sync then skipped
 * them forever (`GENERATION_MODIFIED > watermark` never matches an
 * unchanged file again). One full pass — whose selection is not
 * generation-bounded — re-imports anything the provider still has, after
 * which incremental sync is trustworthy again.
 */
internal const val GENERATION_RECOVERY_DONE_KEY = "generation_recovery_done"

/** A flag that reads as already set; the default for callers that owe no recovery scan. */
private object AlreadySetFlag : OneTimeFlag {
    override suspend fun isSet(): Boolean = true
    override suspend fun set() {}
}

/**
 * The generation watermark a completed [SyncWorker] run may persist, or
 * null to leave the stored watermark untouched.
 *
 * Only an untriggered (generation-complete: full or incremental over the
 * whole provider) sync may advance it. A triggered sync imports only its
 * triggered URIs, so it proves nothing about any other change at or below
 * [currentGeneration]; advancing from one permanently skips those changes
 * (see the call site in [SyncWorker.doWork]).
 */
internal fun generationWatermarkAfter(triggered: Boolean, currentGeneration: Long): Long? =
    if (triggered) null else currentGeneration

/**
 * Whether a sync runs its EXIF pass inline, before returning.
 *
 * Only a generation-complete (untriggered) sync does: the watermark write
 * that follows it may only advance after the EXIF pass (0e2d54511), so the
 * pass cannot trail that sync. A triggered sync's rows are upserted before
 * any EXIF work either way; running the (possibly backlog-long) pass inline
 * would only delay the worker's turnaround, so triggered syncs defer it to
 * [ExifWorker] — the rows stay visible, enrichment catches up.
 */
internal fun exifRunsInline(triggered: Boolean): Boolean = !triggered

/**
 * The item URIs in [uris] — those carrying a MediaStore id. Collection
 * URIs (and anything unparseable) are dropped: [syncPhotos] widens an
 * id-less triggered list to a null selection, i.e. a full provider scan,
 * which the foreground path must never do.
 */
internal fun triggeredItemUris(uris: List<Uri>): List<Uri> =
    uris.filter { runCatching { ContentUris.parseId(it) }.isSuccess }

/**
 * Foreground fast import of just-changed [uris]: metadata only.
 *
 * Keeps only item URIs (see [triggeredItemUris]), then runs the ordinary
 * triggered [syncPhotos] — an `_id IN (...)` selection over the provider,
 * an upsert into Room, and nothing else. No full scan, no EXIF/OCR/face
 * work inline, and no watermark write: enrichment trails via the workers
 * the caller enqueues, and the generation watermark stays owned by the
 * generation-complete background sync. Returns false (importing nothing)
 * when no URI names an item, so a collection-level callback can never
 * widen into a scan.
 */
suspend fun syncTriggeredPhotos(
    context: Context,
    repository: PhotosRepository,
    uris: List<Uri>,
): Boolean {
    val items = triggeredItemUris(uris)
    if (items.isEmpty()) return false
    syncPhotos(context, repository, items)
    return true
}

/**
 * The untriggered library sync: incremental from [lastGeneration], unless a
 * full scan is owed — rows still missing their mimeType, the one-time
 * favourites rescan behind [favoritesRescan] has not run yet, or the
 * one-time generation-watermark recovery behind [generationRecovery] has
 * not run yet. Each flag is set only after a full scan completed, so each
 * runs exactly once.
 */
internal suspend fun syncLibrary(
    context: Context,
    repository: PhotosRepository,
    lastGeneration: Long,
    needsMimeBackfill: Boolean,
    favoritesRescan: OneTimeFlag,
    generationRecovery: OneTimeFlag = AlreadySetFlag,
): Boolean {
    val needsFavoritesRescan = !favoritesRescan.isSet()
    val needsGenerationRecovery = !generationRecovery.isSet()
    val fullScan = needsMimeBackfill || needsFavoritesRescan || needsGenerationRecovery
    val ok = syncPhotos(context, repository, null, if (fullScan) 0L else lastGeneration)
    if (ok) {
        if (needsFavoritesRescan) favoritesRescan.set()
        if (needsGenerationRecovery) generationRecovery.set()
    }
    return ok
}

suspend fun syncPhotos(
    context: Context,
    repository: PhotosRepository,
    uris: List<Uri>? = null,
    lastGeneration: Long = 0L,
): Boolean {
    // Single read of the local DB reused for both deletion detection and update diffing.
    val existing = repository.getAllForSync()
    // Deletion detection is scoped to what this sync already knows about.
    // A triggered sync only checks the items it was triggered for. An
    // incremental sync does not check deletions at all, because proving a
    // row is gone used to mean walking every identifier in the media
    // provider on every app open, behind the first paint. A full scan is
    // the one place where deletions are reconciled against the whole
    // provider, and full scans still happen on a fresh install, while
    // legacy rows are being backfilled, and for the one-time favourites
    // rescan described by the library sync above.
    //
    // If MediaStore rejects or returns null for either collection query (e.g.
    // revoked permissions or provider restart), abort deletion reconciliation
    // rather than treating missing IDs as deleted — otherwise a transient query
    // failure wipes every Photo, PhotoFace, and named Person cluster in Room.
    val triggeredIds = uris?.mapNotNull {
        runCatching { ContentUris.parseId(it) }.getOrNull()
    }?.toSet()
    var mediaStoreOk = true
    val toDelete = when {
        triggeredIds != null -> {
            if (triggeredIds.isEmpty()) {
                emptySet()
            } else {
                val live = collectMediaStoreIds(context, triggeredIds)
                if (live == null) {
                    mediaStoreOk = false
                    emptySet()
                } else {
                    triggeredIds - live
                }
            }
        }
        lastGeneration > 0L -> emptySet()
        else -> {
            val live = collectMediaStoreIds(context)
            if (live == null) {
                mediaStoreOk = false
                emptySet()
            } else {
                existing.map { it.id }.toSet() - live
            }
        }
    }

    // Handle deletions

    if (toDelete.isNotEmpty()) {
        // deleteByIds also removes these photos' face/embedding rows (and any
        // person left faceless), so a deleted photo leaves nothing behind for
        // the clustering pass to keep reading.
        toDelete.chunked(DELETE_ID_CHUNK_SIZE).forEach { chunk ->
            repository.deleteByIds(chunk)
        }
    }

    // 3. Process additions/updates
    val selection = buildSyncSelection(uris, lastGeneration)

    val existingPhotos = existing.associateBy { it.id }
    val newOrUpdatedPhotos = mutableListOf<Photo>()
    val cursorScope = CursorScope(existingPhotos, newOrUpdatedPhotos)

    val imagesOk = queryMediaStore(
        context,
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        IMAGE_PROJECTION,
        selection,
        false,
        cursorScope,
    )
    val videosOk = queryMediaStore(
        context,
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        VIDEO_PROJECTION,
        selection,
        true,
        cursorScope,
    )
    mediaStoreOk = mediaStoreOk && imagesOk && videosOk

    if (newOrUpdatedPhotos.isNotEmpty()) {
        // New rows are inserted whole. Already-known rows are written by
        // column only: the rebuilt Photo carries no clipEmbedding/ocrText/
        // ocrBoxes (the sync projection excludes those blobs), so upserting
        // it wiped a changed photo's indexing — OCR text permanently, since
        // ocrScanned stayed set and the OCR worker never rescanned it.
        val (updates, inserts) = newOrUpdatedPhotos.partition { it.id in existingPhotos }
        if (inserts.isNotEmpty()) repository.upsertAll(inserts)
        if (updates.isNotEmpty()) repository.updateSyncFields(updates)
    }
    // Favourite-only diffs (a toggle here or in another gallery app) are written
    // by column: an upsert of the row rebuilt above would drop its CLIP
    // embedding and OCR geometry and send it back through indexing.
    for ((value, ids) in cursorScope.favoriteChanges.entries.groupBy({ it.value }, { it.key })) {
        ids.chunked(DELETE_ID_CHUNK_SIZE).forEach { chunk -> repository.setFavorite(chunk, value) }
    }
    return mediaStoreOk
}

private const val MILLIS_PER_SECOND = 1000L

/** SQLite bind-variable ceiling; deletions and favourite writes are chunked under it. */
private const val DELETE_ID_CHUNK_SIZE = 900

private fun isPhotoChanged(
    existing: Photo?,
    name: String,
    date: Long,
    contentUri: String,
    videoData: VideoData?,
    width: Int,
    height: Int,
    dateModified: Long,
    isTrashed: Boolean,
    mimeType: String?,
    album: String?,
): Boolean {
    if (existing == null) return true
    return existing.name != name ||
        existing.date != date ||
        existing.uri != contentUri ||
        existing.videoData != videoData ||
        existing.width != width ||
        existing.height != height ||
        existing.dateModified != dateModified ||
        existing.isTrashed != isTrashed ||
        existing.mimeType != mimeType ||
        existing.album != album
}

/** Column indices for one MediaStore cursor, resolved once per query. */
private class CursorColumns(cursor: android.database.Cursor, isVideo: Boolean) {
    val id: Int = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
    val name: Int = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
    val dateTaken: Int = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
    val dateAdded: Int = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
    val dateModified: Int = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
    val width: Int = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
    val height: Int = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
    val isTrashed: Int = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_TRASHED)
    val mimeType: Int = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
    val album: Int = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
    val isFavorite: Int = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_FAVORITE)
    val duration: Int = if (isVideo) cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION) else -1
}

/** Mutable accumulation state shared across the image/video cursor passes. */
private class CursorScope(
    val existingPhotos: Map<Long, Photo>,
    val newOrUpdatedPhotos: MutableList<Photo>,
    /** Rows whose only difference is IS_FAVORITE: id -> new value. */
    val favoriteChanges: MutableMap<Long, Boolean> = mutableMapOf(),
)

private fun processCursor(
    cursor: android.database.Cursor,
    isVideo: Boolean,
    scope: CursorScope,
    resolver: ContentResolver? = null,
) {
    val cols = CursorColumns(cursor, isVideo)
    val baseUri = if (isVideo) {
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    } else {
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }
    while (cursor.moveToNext()) {
        try {
            readCursorRow(cursor, cols, isVideo, baseUri, scope, resolver)
        } catch (e: CursorIndexOutOfBoundsException) {
            Log.error("SyncWorker", "Error processing photo/video from cursor", e)
        } catch (e: IllegalStateException) {
            Log.error("SyncWorker", "Error processing photo/video from cursor", e)
        }
    }
}

private fun readCursorRow(
    cursor: android.database.Cursor,
    cols: CursorColumns,
    isVideo: Boolean,
    baseUri: Uri,
    scope: CursorScope,
    resolver: ContentResolver? = null,
) {
    val id = cursor.getLong(cols.id)
    val name = cursor.getString(cols.name).orEmpty()
    val dateTaken = cursor.getLongOrNull(cols.dateTaken)
    val date = if (dateTaken != null && dateTaken > 0) {
        dateTaken
    } else {
        cursor.getLong(cols.dateAdded) * MILLIS_PER_SECOND
    }
    val dateModified = cursor.getLong(cols.dateModified)
    var width = cursor.getInt(cols.width)
    var height = cursor.getInt(cols.height)
    // MediaStore can carry 0x0 for a still whose file metadata is fine (row
    // scanned before dimensions landed, or an unsizable container): derive
    // the size from the file header rather than persisting/displaying 0x0.
    if (!isVideo && (width <= 0 || height <= 0) && resolver != null) {
        val derived = runCatching {
            resolver.openInputStream(ContentUris.withAppendedId(baseUri, id))?.use { input ->
                com.vayunmathur.photos.domain.ImageDimensionParser.forBytes(
                    com.vayunmathur.photos.domain.ImageDimensionParser.readHeader(input)
                )
            }
        }.getOrNull()
        if (derived?.isValid == true) {
            width = derived.width
            height = derived.height
        }
    }
    val isTrashed = cursor.getInt(cols.isTrashed) == 1
    val mimeType = cursor.getString(cols.mimeType)
    val album = cursor.getString(cols.album)
    val isFavorite = cursor.getInt(cols.isFavorite) == 1
    val contentUri = ContentUris.withAppendedId(baseUri, id).toString()
    val videoData = if (isVideo) VideoData(cursor.getLong(cols.duration)) else null

    val existing = scope.existingPhotos[id]
    val changed = isPhotoChanged(
        existing, name, date, contentUri, videoData, width, height,
        dateModified, isTrashed, mimeType, album,
    )
    if (changed) {
        scope.newOrUpdatedPhotos += Photo(
            id, name, contentUri, date, width, height, dateModified,
            existing?.exifSet ?: false, existing?.lat, existing?.long, videoData,
            existing?.panoData, isTrashed,
            faceScanned = existing?.faceScanned ?: false,
            ocrText = existing?.ocrText, ocrScanned = existing?.ocrScanned ?: false,
            mimeType = mimeType, album = album, isFavorite = isFavorite,
        )
    } else if (existing != null && existing.isFavorite != isFavorite) {
        scope.favoriteChanges[id] = isFavorite
    }
}

private fun queryMediaStore(
    context: Context,
    uri: Uri,
    projection: Array<String>,
    selection: String?,
    isVideo: Boolean,
    scope: CursorScope,
): Boolean {
    val kind = if (isVideo) "videos" else "images"
    return try {
        val bundle = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        }
        val cursor = context.contentResolver.query(uri, projection, bundle, null) ?: return false
        cursor.use { processCursor(it, isVideo, scope, context.contentResolver) }
        true
    } catch (e: SecurityException) {
        Log.error("SyncWorker", "Error querying MediaStore for $kind", e)
        false
    } catch (e: IllegalArgumentException) {
        Log.error("SyncWorker", "Error querying MediaStore for $kind", e)
        false
    }
}

private fun collectMediaStoreIds(
    context: Context,
    onlyIds: Set<Long>? = null,
): Set<Long>? {
    val ids = mutableSetOf<Long>()
    val imagesOk = collectIdsInto(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ids, onlyIds)
    val videosOk = collectIdsInto(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ids, onlyIds)
    return if (imagesOk && videosOk) ids else null
}

private fun collectIdsInto(
    context: Context,
    baseUri: Uri,
    ids: MutableSet<Long>,
    onlyIds: Set<Long>? = null,
): Boolean {
    return try {
        val bundle = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            if (!onlyIds.isNullOrEmpty()) {
                putString(
                    ContentResolver.QUERY_ARG_SQL_SELECTION,
                    "${MediaStore.MediaColumns._ID} IN (${onlyIds.joinToString(",")})",
                )
            }
        }
        val cursor = context.contentResolver.query(baseUri, arrayOf(MediaStore.MediaColumns._ID), bundle, null)
            ?: return false
        cursor.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            while (c.moveToNext()) {
                try {
                    ids.add(c.getLong(idCol))
                } catch (e: CursorIndexOutOfBoundsException) {
                    Log.error("SyncWorker", "Error reading ID from MediaStore cursor", e)
                } catch (e: IllegalStateException) {
                    Log.error("SyncWorker", "Error reading ID from MediaStore cursor", e)
                }
            }
        }
        true
    } catch (e: SecurityException) {
        Log.error("SyncWorker", "Error querying MediaStore for IDs: $baseUri", e)
        false
    } catch (e: IllegalArgumentException) {
        Log.error("SyncWorker", "Error querying MediaStore for IDs: $baseUri", e)
        false
    }
}

private fun buildSyncSelection(uris: List<Uri>?, lastGeneration: Long): String? = when {
    uris != null -> {
        val ids = uris.mapNotNull { runCatching { ContentUris.parseId(it) }.getOrNull() }
        if (ids.isEmpty()) null else "_id IN (${ids.joinToString(",")})"
    }
    lastGeneration > 0 -> {
        "${MediaStore.MediaColumns.GENERATION_MODIFIED} > $lastGeneration"
    }
    else -> null
}

private val IMAGE_PROJECTION = arrayOf(
    MediaStore.Images.Media._ID,
    MediaStore.Images.Media.DISPLAY_NAME,
    MediaStore.Images.Media.DATE_TAKEN,
    MediaStore.Images.Media.DATE_ADDED,
    MediaStore.Images.Media.WIDTH,
    MediaStore.Images.Media.HEIGHT,
    MediaStore.Images.Media.DATE_MODIFIED,
    MediaStore.Images.Media.IS_TRASHED,
    MediaStore.Images.Media.MIME_TYPE,
    MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
    MediaStore.Images.Media.IS_FAVORITE,
)

private val VIDEO_PROJECTION = arrayOf(
    MediaStore.Video.Media._ID,
    MediaStore.Video.Media.DISPLAY_NAME,
    MediaStore.Video.Media.DATE_TAKEN,
    MediaStore.Video.Media.DATE_ADDED,
    MediaStore.Video.Media.WIDTH,
    MediaStore.Video.Media.HEIGHT,
    MediaStore.Video.Media.DURATION,
    MediaStore.Video.Media.DATE_MODIFIED,
    MediaStore.Video.Media.IS_TRASHED,
    MediaStore.Video.Media.MIME_TYPE,
    MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
    MediaStore.Video.Media.IS_FAVORITE,
)

suspend fun runOCR(scanRepository: PhotoScanRepository, context: Context) = coroutineScope {
    val photos = scanRepository.getUnscannedForOCR()
    if (photos.isEmpty()) return@coroutineScope

    val ocrEngine = OcrEngine(context)
    // Inert (but no crash) if the OCR model assets can't be loaded.
    if (!ocrEngine.isAvailable()) {
        Log.status("OCRWorker", "OCR models unavailable; skipping OCR")
        return@coroutineScope
    }

    // Accumulated so a scan invalidates the Photo table once per flush rather
    // than once per photo. Flushed in a `finally` so cancellation and errors
    // still persist the work already done.
    val pendingResults = mutableListOf<OcrResult>()
    val pendingSkipped = mutableListOf<Long>()
    suspend fun flush() {
        if (pendingResults.isNotEmpty()) {
            scanRepository.setOcrResults(pendingResults.toList())
            pendingResults.clear()
        }
        if (pendingSkipped.isNotEmpty()) {
            scanRepository.setOcrScanned(pendingSkipped.toList())
            pendingSkipped.clear()
        }
    }

    var processed = 0
    try {
        for (photo in photos) {
            ensureActive()

            // Skip tiny images (icons/thumbnails); mark scanned so we don't retry.
            val largestDim = maxOf(photo.width, photo.height)
            if (largestDim in 1 until MIN_OCR_DIM) {
                pendingSkipped += photo.id
                if (pendingSkipped.size >= INDEX_FLUSH_EVERY) flush()
                continue
            }

            val result = try {
                val bitmap = decodeForOcr(context, photo.uri.toUri())
                if (bitmap != null) {
                    // Boxes are stored relative to this bitmap, so read its size
                    // before recycling it.
                    val width = bitmap.width
                    val height = bitmap.height
                    try {
                        ocrEngine.recognizeDetailed(bitmap).toLayout(width, height)
                    } finally {
                        bitmap.recycle()
                    }
                } else {
                    null
                }
            } catch (e: IOException) {
                Log.error("OCRWorker", "Error running OCR for photo ${photo.id}", e)
                null
            } catch (e: SecurityException) {
                Log.error("OCRWorker", "Error running OCR for photo ${photo.id}", e)
                null
            } catch (e: IllegalStateException) {
                Log.error("OCRWorker", "Error running OCR for photo ${photo.id}", e)
                null
            }

            // Store result and mark scanned regardless of outcome (mirrors faces).
            val text = result?.text
            pendingResults += OcrResult(
                id = photo.id,
                text = text,
                boxes = result?.takeIf { it.boxes.isNotEmpty() }?.toJson(),
            )
            if (pendingResults.size >= INDEX_FLUSH_EVERY) flush()
            Log.status("OCRWorker", "OCR for ${photo.id}: ${if (text.isNullOrEmpty()) "no text" else "text found"}")

            // Short pause between images keeps sustained CPU/battery use low.
            delay(OCR_INTER_ITEM_DELAY_MS)
            // Longer cooling break every batch so the device can shed heat.
            processed++
            coolDownBetweenBatches(processed, "OCRWorker")
        }
    } finally {
        ocrEngine.close()
        // runCatching so a failed flush cannot replace the exception that unwound us
        // (a CancellationException in particular). Unflushed photos simply stay
        // unscanned and are picked up by the next run.
        withContext(NonCancellable) { runCatching { flush() } }
    }
}

/**
 * How many indexed photos accumulate before their rows are written. Each flush
 * is one transaction and therefore one Photo-table invalidation, which every
 * gallery flow reacts to — at one write per photo the UI spent a scan
 * recomputing rather than drawing.
 */
internal const val INDEX_FLUSH_EVERY = 25

private const val OCR_INTER_ITEM_DELAY_MS = 250L
