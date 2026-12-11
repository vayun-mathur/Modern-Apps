package com.vayunmathur.photos.platform

import android.content.Context
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.ListenableWorker.Result as WorkResult
import com.vayunmathur.library.log.Log
import com.vayunmathur.photos.data.ExifResult
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.data.PhotoScanRepository
import com.vayunmathur.photos.domain.PanoXmpParser
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Trailing EXIF pass for triggered / foreground imports.
 *
 * A triggered sync upserts its rows first (visible in the gallery flow) and
 * enqueues this worker instead of running [setExifData] inline, so geo /
 * panorama enrichment lands on the already-visible rows shortly after —
 * without a large unscanned backlog delaying the new photo's worker.
 * Generation-complete syncs do NOT use this worker for their own pass:
 * they run EXIF inline ahead of the watermark write (see [exifRunsInline]).
 */
class ExifWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): WorkResult = withContext(Dispatchers.IO) {
        trySetForeground(createForegroundInfo(), "ExifWorker")
        val scanRepository = PhotoScanRepository.get(applicationContext)
        setExifData(scanRepository, applicationContext)
        WorkResult.success()
    }

    private fun createForegroundInfo(): ForegroundInfo = applicationContext.syncForegroundInfo(
        notificationId = 105,
        channelId = "exif_worker",
        channelName = "Photo Sync",
        title = "Reading photo details",
        text = "Reading locations and EXIF data…",
    )

    /** Shared constants and helpers for ExifWorker. */
    companion object {
        const val WORK_NAME = "ExifWorker"

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<ExifWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }
    }
}

/**
 * Parse EXIF/XMP for every photo that hasn't been through it yet and write the
 * geo/panorama columns back.
 *
 * Driven off a projection of the un-parsed rows rather than the whole library:
 * this used to be handed `getAll()` (a `SELECT *` over every photo, embeddings
 * included) and wrote those same blobs straight back via `upsertAll`. The write
 * is column-targeted for the same reason — reconstructing a [Photo] from the
 * projection and upserting it would write NULL over every clipEmbedding.
 */
suspend fun setExifData(scanRepository: PhotoScanRepository, context: Context) = coroutineScope {
    // Re-check for rows inserted while an earlier chunk was running (since
    // ExifWorker uses KEEP unique work) while tracking attempted IDs so a
    // row can never loop forever.
    val seenIds = mutableSetOf<Long>()
    while (true) {
        val targets = scanRepository.getUnscannedForExif().filter { seenIds.add(it.id) }
        if (targets.isEmpty()) break
        targets.chunked(EXIF_CHUNK).forEach { chunk ->
            val results = chunk.map { target ->
                async(Dispatchers.IO) {
                    readExifResult(context, target.id, target.uri)
                }
            }.awaitAll()
            scanRepository.setExifResults(results)
        }
    }
}

/**
 * Parse EXIF GPS and GPano XMP for one photo URI. Errors are caught and
 * collapsed to null fields so callers can mark the photo scanned instead of
 * retrying an unreadable item forever.
 */
internal fun readExifResult(context: Context, photoId: Long, uri: String): ExifResult = try {
    val targetUri = uri.toUri()
    val stream = try {
        context.contentResolver.openInputStream(MediaStore.setRequireOriginal(targetUri))
    } catch (_: SecurityException) {
        context.contentResolver.openInputStream(targetUri)
    } catch (_: UnsupportedOperationException) {
        context.contentResolver.openInputStream(targetUri)
    }
    val (latLong, panoData) = stream?.use { inputStream ->
        val exif = ExifInterface(inputStream)
        val ll = exif.latLong
        val pano = PanoXmpParser.parse(exif.getAttribute(ExifInterface.TAG_XMP))
        Pair(ll, pano)
    } ?: Pair(null, null)
    ExifResult(
        id = photoId,
        lat = latLong?.getOrNull(0),
        long = latLong?.getOrNull(1),
        pano = panoData,
    )
} catch (e: CancellationException) {
    throw e
} catch (e: IOException) {
    // Mark as set even on error to avoid retry every time.
    Log.status("ExifWorker", "Failed to read EXIF for photo $photoId", e)
    ExifResult(id = photoId, lat = null, long = null, pano = null)
} catch (e: SecurityException) {
    Log.status("ExifWorker", "Denied EXIF read for photo $photoId", e)
    ExifResult(id = photoId, lat = null, long = null, pano = null)
} catch (e: IllegalArgumentException) {
    Log.status("ExifWorker", "Invalid EXIF URI for photo $photoId", e)
    ExifResult(id = photoId, lat = null, long = null, pano = null)
} catch (e: IllegalStateException) {
    Log.status("ExifWorker", "EXIF parse error for photo $photoId", e)
    ExifResult(id = photoId, lat = null, long = null, pano = null)
}

/**
 * Immediately read EXIF/XMP for a single unscanned [photo] and persist the
 * result into [PhotoScanRepository] so the detail viewer shows GPS/panorama
 * metadata without waiting for [ExifWorker].
 */
internal suspend fun readAndPersistPhotoExif(
    context: Context,
    photo: Photo,
    scanRepository: PhotoScanRepository? = null,
): ExifResult {
    val result = readExifResult(context, photo.id, photo.uri)
    runCatching {
        val repo = scanRepository ?: PhotoScanRepository.get(context.applicationContext)
        repo.setExifResults(listOf(result))
    }.onFailure { e ->
        if (e is CancellationException) throw e
        Log.status("ExifWorker", "Failed to persist immediate EXIF for photo ${photo.id}", e)
    }
    return result
}

private const val EXIF_CHUNK = 50
