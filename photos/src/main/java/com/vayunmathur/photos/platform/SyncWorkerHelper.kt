package com.vayunmathur.photos.platform

import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import com.vayunmathur.library.log.Log
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.ListenableWorker.Result as WorkResult
import com.vayunmathur.library.ocr.OcrEngine
import com.vayunmathur.photos.data.PhotosPrefs
import com.vayunmathur.photos.data.ClipResult
import com.vayunmathur.photos.data.OcrResult
import com.vayunmathur.photos.data.PhotoScanRepository
import com.vayunmathur.photos.data.PhotoScanTarget
import com.vayunmathur.photos.data.toJson
import com.vayunmathur.photos.domain.MIN_OCR_DIM
import com.vayunmathur.photos.domain.decodeForOcr
import com.vayunmathur.photos.domain.toLayout
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Clip Worker: a context implementation for clip worker. */
class ClipWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): WorkResult = withContext(Dispatchers.IO) {
        clipMutex.withLock {
            trySetForeground(createForegroundInfo(), "ClipWorker")
            val scanRepository = PhotoScanRepository.get(applicationContext)
            runClipIndexing(scanRepository, applicationContext)
            WorkResult.success()
        }
    }

    private fun createForegroundInfo(): ForegroundInfo = applicationContext.syncForegroundInfo(
        notificationId = 104,
        channelId = "clip_worker",
        channelName = "Photo Search Indexing",
        title = "Indexing photos",
        text = "Preparing visual search…",
    )

    /** Shared constants and helpers for ClipWorker. */
    companion object {
        const val WORK_NAME = "ClipWorker"
        private val clipMutex = Mutex()

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<ClipWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }
    }
}

/**
 * Embed any not-yet-embedded library photos into a TinyCLIP vector — served by
 * the downloaded ET pair (see [ClipEmbedder]) — and store the L2-normalised
 * vector on the [Photo] row so semantic search can cosine-compare them against
 * the query's text embedding.
 *
 * Mirrors [runOCR]: incremental (only un-embedded, non-video photos), one image
 * at a time, throttled between items to keep battery/CPU low, and marks each
 * photo scanned regardless of per-image outcome so we never retry it forever.
 *
 * Gated on the ET pair being available ([ClipEmbedder.embeddingSupport]): if it cannot be opened
 * (pair not downloaded), skip indexing and leave `clipScanned=0` so OCR/filename search still works.
 */
suspend fun runClipIndexing(scanRepository: PhotoScanRepository, context: Context) = coroutineScope {
    val dataStore = PhotosPrefs.get(context)

    // The ET pair is a runtime download, so this fails until the download completes.
    if (ClipEmbedder.embeddingSupport(context) != ClipEmbedder.Support.READY) {
        Log.status("ClipWorker", "TinyCLIP embedder unavailable; skipping semantic indexing")
        return@coroutineScope
    }

    // If the embedder version OR the model id changed, old embeddings are incompatible (e.g.
    // OpenAssistant's 768-d SigLIP2 space -> TinyCLIP's 512-d): clear them and re-embed every
    // photo. Photo rows themselves (OCR text, faces) are untouched.
    val modelId = ClipEmbedder.embeddingInfo(context).modelId
    val storedVersion = dataStore.getLong("clip_embedder_version") ?: 0L
    val storedModelId = dataStore.getString("clip_model_id")
    if (storedVersion != ClipEmbedder.EMBEDDER_VERSION.toLong() || storedModelId != modelId) {
        scanRepository.resetClipScanned()
        dataStore.setLong("clip_embedder_version", ClipEmbedder.EMBEDDER_VERSION.toLong())
        dataStore.setString("clip_model_id", modelId)
    }

    val photos = scanRepository.getUnscannedForClip()
    if (photos.isEmpty()) return@coroutineScope

    // See INDEX_FLUSH_EVERY: batched so a scan doesn't invalidate the Photo
    // table once per embedded photo.
    val pending = mutableListOf<ClipResult>()
    suspend fun flush() {
        if (pending.isEmpty()) return
        scanRepository.setClipResults(pending.toList())
        pending.clear()
    }

    var processed = 0
    try {
        for (photo in photos) {
            ensureActive()

            val t0 = System.currentTimeMillis()
            val embedding = pending.embedOnePhoto(context, photo) { flush() }
                ?: continue
            val elapsedMs = System.currentTimeMillis() - t0
            Log.dev("ClipWorker", "Embedded photo ${photo.id} (${embedding.size}d) in ${elapsedMs}ms")
            pending += ClipResult(id = photo.id, embedding = ClipEmbedder.floatsToBytes(embedding))
            if (pending.size >= INDEX_FLUSH_EVERY) flush()

            // Short pause between images keeps sustained CPU/battery use low.
            delay(CLIP_INTER_ITEM_DELAY_MS)
            // Longer cooling break every batch so the device can shed heat.
            processed++
            coolDownBetweenBatches(processed, "ClipWorker")
        }
    } catch (_: StopIndexing) {
        // Systemic failure (model failed to load): photos stay unscanned and
        // retry on the next pass; the run still completes normally.
        Unit
    } finally {
        // Covers the systemic-failure return above as well as cancellation, so
        // photos already embedded in this run are never re-embedded.
        withContext(NonCancellable) { runCatching { flush() } }
    }
}

/**
 * Embed one photo for the indexing run. Returns the vector, or null when the
 * photo was skipped (undecodable image: marked scanned with no vector, plus
 * the inter-item delay, so the caller just continues). Systemic failures
 * throw [StopIndexing] so the run aborts WITHOUT marking scanned.
 */
private suspend fun MutableList<ClipResult>.embedOnePhoto(
    context: Context,
    photo: PhotoScanTarget,
    flush: suspend () -> Unit,
): FloatArray? = try {
    ClipEmbedder.imageEmbedding(context, photo.uri.toUri())
} catch (e: ClipEmbedder.ImageFailedException) {
    skipUnembeddablePhoto(photo, flush, e.message)
    null
} catch (e: CancellationException) {
    throw e
} catch (e: IllegalStateException) {
    pauseIndexing(e)
} catch (e: IOException) {
    pauseIndexing(e)
}

/** Queue a null vector for an undecodable image so it is marked scanned and skipped. */
private suspend fun MutableList<ClipResult>.skipUnembeddablePhoto(
    photo: PhotoScanTarget,
    flush: suspend () -> Unit,
    message: String?,
) {
    // The embedder is healthy but this one image couldn't be decoded: mark it scanned
    // with no vector so we skip it rather than blocking the queue on it forever.
    Log.status("ClipWorker", "Skipping un-embeddable photo ${photo.id}: $message")
    this += ClipResult(id = photo.id, embedding = null)
    if (size >= INDEX_FLUSH_EVERY) flush()
    delay(CLIP_INTER_ITEM_DELAY_MS)
}

/** Stop the run WITHOUT marking scanned so these photos retry on the next pass. */
private fun pauseIndexing(e: Exception): Nothing {
    Log.status("ClipWorker", "Embedding unavailable; pausing indexing", e)
    throw StopIndexing()
}

/** Signals a systemic embedding failure: abort the run, retry next pass. */
private class StopIndexing : CancellationException("CLIP indexing paused")

private const val CLIP_INTER_ITEM_DELAY_MS = 250L

/**
 * Promote a worker to a foreground service when the OS allows it; fall back to
 * standard background WorkManager execution when started from the background on
 * Android 12+ (content URI triggers, chained indexing workers) where starting a
 * `dataSync` FGS throws [ForegroundServiceStartNotAllowedException].
 */
internal suspend fun CoroutineWorker.trySetForeground(info: ForegroundInfo, tag: String): Boolean =
    try {
        setForeground(info)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: ForegroundServiceStartNotAllowedException) {
        Log.status(tag, "Foreground service start disallowed in background; continuing in background", e)
        false
    } catch (e: SecurityException) {
        Log.status(tag, "Foreground service start denied; continuing in background", e)
        false
    }

internal fun Context.syncForegroundInfo(
    notificationId: Int,
    channelId: String,
    channelName: String,
    title: String,
    text: String,
): ForegroundInfo {
    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    manager.createNotificationChannel(
        NotificationChannel(channelId, channelName, NotificationManager.IMPORTANCE_LOW)
    )
    // Tap opens the app: the ongoing foreground notification was a dead tap before.
    val contentIntent = android.app.PendingIntent.getActivity(
        this,
        notificationId,
        android.content.Intent(this, com.vayunmathur.photos.MainActivity::class.java).apply {
            flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
    )
    val notification = NotificationCompat.Builder(this, channelId)
        .setContentTitle(title)
        .setContentText(text)
        .setContentIntent(contentIntent)
        .setSmallIcon(android.R.drawable.stat_notify_sync)
        .setOngoing(true)
        .build()
    return ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
}

/**
 * Sustained on-device AI indexing (OCR, CLIP, face models) heats the phone.
 * On top of the short per-item pauses, each indexing loop takes a longer
 * "cooling break" every [BATCH_COOLDOWN_EVERY] items it actually ran inference
 * on, idling for [BATCH_COOLDOWN_MS] so the device can shed heat before the next
 * batch. [processed] is the running count of AI-processed items in this run.
 */
internal suspend fun coolDownBetweenBatches(processed: Int, tag: String) {
    if (processed > 0 && processed % BATCH_COOLDOWN_EVERY == 0) {
        Log.status(tag, "Cooling break after $processed items: pausing ${BATCH_COOLDOWN_MS}ms to let the device cool")
        delay(BATCH_COOLDOWN_MS)
    }
}

private const val BATCH_COOLDOWN_EVERY = 20
private const val BATCH_COOLDOWN_MS = 5_000L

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
        title = "Indexing text",
        text = "Reading text in photos…",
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
                request,
            )
        }
    }
}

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
