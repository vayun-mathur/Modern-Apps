package com.vayunmathur.youpipe.platform

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import com.vayunmathur.library.log.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.vayunmathur.library.util.LiveUpdateSupport
import com.vayunmathur.library.util.ensureNotificationChannel
import com.vayunmathur.youpipe.MainActivity
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.data.DownloadedVideo
import com.vayunmathur.youpipe.data.SubscriptionRepository
import com.vayunmathur.youpipe.ui.VideoInfo
import com.vayunmathur.youpipe.network.sabr.SabrNgDownloadHelper
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.NetworkDataStream
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.services.youtube.sabrng.YoutubeSabrInfo
import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.Channels
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Download Worker: a context implementation for download worker. */
class DownloadWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    private val client = NetworkClient

    private var lastNotifiedPercent = -1

    override suspend fun doWork(): Result = coroutineScope {
        val input = readDownloadInput() ?: return@coroutineScope Result.failure()
        // Foreground Live Update for the download; failure to promote must
        // not fail the download itself (the in-app progress UI still works).
        try {
            setForeground(createForegroundInfo(input, 0))
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            Log.status(TAG, "could not promote download to foreground; continuing in background", expected)
        }
        val dir = File(applicationContext.getExternalFilesDir(null), "downloads")
        if (!dir.exists()) dir.mkdirs()

        // SABR streams are encoded by the UI as "sabr://<videoId>?v=<itag>" (video) and
        // "sabr://<videoId>?a=<itag>" (audio). They cannot be fetched over plain HTTP; drive a
        // SABR session instead, muxing audio+video into a single mp4.
        if (input.videoUrl.toUri().scheme == "sabr") {
            return@coroutineScope runSabrDownload(input, dir)
        }
        runProgressiveDownload(input, dir)
    }

    private data class DownloadInput(
        val videoID: Long,
        val videoUrl: String,
        val audioUrl: String?,
        val videoInfo: VideoInfo,
        val repository: SubscriptionRepository,
    )

    private suspend fun readDownloadInput(): DownloadInput? {
        val videoID = inputData.getLong("videoID", -1L)
        val videoUrl = inputData.getString("videoUrl") ?: return null
        val audioUrl = inputData.getString("audioUrl")
        val videoInfo = VideoInfo(
            name = inputData.getString("name") ?: "",
            videoID = videoID,
            duration = inputData.getLong("duration", 0L),
            views = inputData.getLong("views", 0L),
            uploadDate = Instant.fromEpochSeconds(inputData.getLong("uploadDate", 0L)),
            thumbnailURL = inputData.getString("thumbnailURL") ?: "",
            author = inputData.getString("author") ?: ""
        )
        return DownloadInput(
            videoID, videoUrl, audioUrl, videoInfo,
            SubscriptionRepository.get(applicationContext),
        )
    }

    private suspend fun runProgressiveDownload(input: DownloadInput, dir: File): Result =
        coroutineScope {
            val videoFile = File(dir, "${input.videoID}.mp4")
            val audioFile = if (input.audioUrl != null) File(dir, "${input.videoID}.m4a") else null
            // Download into `.part` files (mirroring InitialDownloader in
            // library/downloadservice) and rename to the final names only on
            // success: a failed/killed transfer must never leave a file at
            // the final path that looks like a complete download.
            val videoPart = File(dir, "${input.videoID}.mp4.part")
            val audioPart = if (input.audioUrl != null) File(dir, "${input.videoID}.m4a.part") else null

            // Both the `.part` files and the final paths: any failure after
            // a rename must not orphan a (possibly preallocated) final file.
            val createdFiles = mutableListOf<File>(videoPart, videoFile)
            if (audioPart != null && audioFile != null) {
                createdFiles.add(audioPart)
                createdFiles.add(audioFile)
            }

            try {
                downloadProgressiveTracks(input, videoPart, audioPart)
                // A stop that landed mid-transfer leaves a partial file behind: the
                // finally below deletes it, so don't record a DB row for it.
                if (isStopped) return@coroutineScope Result.failure()
                renamePartToFinal(videoPart, videoFile)
                if (audioPart != null && audioFile != null) renamePartToFinal(audioPart, audioFile)
                val download = DownloadedVideo(
                    id = input.videoID,
                    videoItem = input.videoInfo,
                    filePath = videoFile.absolutePath,
                    audioPath = audioFile?.absolutePath,
                    timestamp = Clock.System.now()
                )
                input.repository.historyStore.upsertDownloadedVideo(download)
                Result.success()
            } catch (e: CancellationException) {
                // Cooperative cancellation: clean up, then rethrow as
                // InitialDownloader's download loop does — never swallow it
                // into a Result.failure().
                createdFiles.forEach { if (it.exists()) it.delete() }
                throw e
            } catch (e: Throwable) {
                // Not just IOException: a RuntimeException (extractor /
                // network / DB) used to orphan the preallocated final file.
                Log.error("DownloadWorker", "Progressive download failed for ${input.videoID}", e)
                createdFiles.forEach { if (it.exists()) it.delete() }
                Result.failure()
            } finally {
                if (isStopped) {
                    createdFiles.forEach { if (it.exists()) it.delete() }
                }
                DownloadManager.finishDownload(input.videoID)
                cancelDownloadNotification(input.videoID)
            }
        }

    private fun notificationId(videoID: Long): Int = DOWNLOAD_NOTIFICATION_BASE + (videoID.hashCode() and 0x0FFFFFFF)

    private fun createForegroundInfo(input: DownloadInput, percent: Int): ForegroundInfo =
        ForegroundInfo(
            notificationId(input.videoID),
            buildDownloadNotification(input, percent),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )

    /**
     * The download's ongoing notification. On Android 16+ (API 36) it is a
     * Live Update with a `NN%` chip, promoted where the platform supports
     * it; below 36 it degrades to the same determinate progress bar.
     */
    private fun buildDownloadNotification(input: DownloadInput, percent: Int): android.app.Notification {
        applicationContext.ensureNotificationChannel(
            id = CHANNEL_DOWNLOADS,
            name = applicationContext.getString(R.string.title_downloads),
            importance = NotificationManager.IMPORTANCE_LOW,
        )
        val clamped = percent.coerceIn(0, FULL_PROGRESS)
        val contentIntent = PendingIntent.getActivity(
            applicationContext,
            notificationId(input.videoID),
            Intent(applicationContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = input.videoInfo.name.ifBlank { applicationContext.getString(R.string.title_downloads) }
        val builder = NotificationCompat.Builder(applicationContext, CHANNEL_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(applicationContext.getString(R.string.downloading))
            .setContentIntent(contentIntent)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            // Promotion requires a colorized notification with a content title.
            .setColorized(true)
        if (LiveUpdateSupport.isStyleSupported()) {
            builder.setStyle(
                NotificationCompat.ProgressStyle()
                    .setProgressSegments(listOf(NotificationCompat.ProgressStyle.Segment(FULL_PROGRESS)))
                    .setProgress(clamped)
            )
            builder.setShortCriticalText("$clamped%")
            if (LiveUpdateSupport.canPostPromoted(applicationContext)) {
                builder.setRequestPromotedOngoing(true)
            }
        } else {
            builder.setProgress(FULL_PROGRESS, clamped, false)
        }
        return builder.build()
    }

    /** Reposts the Live Update only when the integer percent changes. */
    private fun notifyDownloadProgress(input: DownloadInput, fraction: Double) {
        val percent = (fraction.coerceIn(0.0, 1.0) * FULL_PROGRESS).toInt()
        if (percent == lastNotifiedPercent) return
        lastNotifiedPercent = percent
        runCatching {
            NotificationManagerCompat.from(applicationContext)
                .notify(notificationId(input.videoID), buildDownloadNotification(input, percent))
        }
    }

    private fun cancelDownloadNotification(videoID: Long) {
        runCatching { NotificationManagerCompat.from(applicationContext).cancel(notificationId(videoID)) }
    }

    /** Atomically promotes a completed `.part` file to its final name. */
    private fun renamePartToFinal(partFile: File, finalFile: File) {
        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            // Rename can fail across some filesystems; fall back to a copy.
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }
    }

    private suspend fun downloadProgressiveTracks(
        input: DownloadInput,
        videoFile: File,
        audioFile: File?,
    ) = coroutineScope {
        val videoWeight = if (input.audioUrl != null) PROGRESS_VIDEO_WEIGHT else 1.0

        // Simplified progress reporting for parallel (synchronized to avoid 32-bit Double tearing):
        val progressLock = Any()
        var videoP = 0.0
        var audioP = 0.0

        val vJob = async(Dispatchers.IO) {
            downloadFileChunked(input.videoUrl, videoFile) { p ->
                val combined = synchronized(progressLock) {
                    videoP = p
                    (videoP * videoWeight) + (audioP * (1.0 - videoWeight))
                }
                DownloadManager.updateProgress(input.videoID, combined)
                notifyDownloadProgress(input, combined)
            }
        }

        val aJob = if (input.audioUrl != null && audioFile != null) {
            async(Dispatchers.IO) {
                downloadFileChunked(input.audioUrl, audioFile) { p ->
                    val combined = synchronized(progressLock) {
                        audioP = p
                        (videoP * videoWeight) + (audioP * (1.0 - videoWeight))
                    }
                    DownloadManager.updateProgress(input.videoID, combined)
                notifyDownloadProgress(input, combined)
                }
            }
        } else {
            null
        }

        vJob.await()
        aJob?.await()
    }

    /**
     * Fetches a SABR audio+video pair through a [SabrDownloadHelper] session and stores the muxed
     * result as a single mp4. The [YoutubeSabrInfo] is not carried in WorkManager input data, so it
     * is re-obtained by re-extracting the stream page (mirroring [YouPipeViewModel] loadVideo).
     */
    private suspend fun runSabrDownload(input: DownloadInput, dir: File): Result {
        val videoUri = input.videoUrl.toUri()
        val youtubeId = videoUri.host
        val videoItag = videoUri.getQueryParameter("v")?.toIntOrNull()
        val audioItag = input.audioUrl?.let { it.toUri().getQueryParameter("a")?.toIntOrNull() }
        if (youtubeId.isNullOrEmpty() || videoItag == null || audioItag == null) {
            Log.error("DownloadWorker", "Malformed SABR request video=${input.videoUrl} audio=${input.audioUrl}")
            DownloadManager.finishDownload(input.videoID)
                cancelDownloadNotification(input.videoID)
            return Result.failure()
        }

        val outputFile = File(dir, "${input.videoID}.mp4")
        val workDir = File(dir, "sabr-tmp-${input.videoID}")

        return try {
            withContext(Dispatchers.IO) {
                // Re-extract the stream page to recover the SABR metadata for this video.
                val ex = ServiceList.YouTube.getStreamExtractor(
                    "https://www.youtube.com/watch?v=$youtubeId"
                )
                ex.fetchPage()
                val sabrStreams: List<Stream> = ex.getVideoOnlyStreams() + ex.getAudioStreams()
                val info = sabrStreams.firstOrNull {
                    it.getDeliveryMethod() == DeliveryMethod.SABR &&
                        it.getDeliveryMethodInfo() is YoutubeSabrInfo
                }?.getDeliveryMethodInfo() as? YoutubeSabrInfo
                    ?: throw IllegalStateException("No SABR info available for $youtubeId")

                SabrNgDownloadHelper.download(
                    context = applicationContext,
                    videoId = youtubeId,
                    videoItag = videoItag,
                    audioItag = audioItag,
                    audioTrackId = null,
                    info = info,
                    workDir = workDir,
                    outputFile = outputFile,
                ) { p -> DownloadManager.updateProgress(input.videoID, p); notifyDownloadProgress(input, p) }
            }

            if (isStopped) {
                if (outputFile.exists()) outputFile.delete()
                return Result.failure()
            }
            val download =
                DownloadedVideo(
                    id = input.videoID,
                    videoItem = input.videoInfo,
                    filePath = outputFile.absolutePath,
                    audioPath = null,
                    timestamp = Clock.System.now()
                )
            input.repository.historyStore.upsertDownloadedVideo(download)
            Result.success()
        } catch (e: CancellationException) {
            if (outputFile.exists()) outputFile.delete()
            throw e
        } catch (e: Throwable) {
            Log.error("DownloadWorker", "SABR download failed for ${input.videoID}", e)
            if (outputFile.exists()) outputFile.delete()
            Result.failure()
        } finally {
            workDir.deleteRecursively()
            if (isStopped && outputFile.exists()) outputFile.delete()
            DownloadManager.finishDownload(input.videoID)
                cancelDownloadNotification(input.videoID)
        }
    }

    private suspend fun downloadFileChunked(url: String, file: File, onProgress: (Double) -> Unit) =
        coroutineScope {
            val totalBytes = resolveContentLength(url)
            if (totalBytes < CHUNK_COUNT) {
                // Fallback to simple download if size unknown or smaller than CHUNK_COUNT
                downloadFileSimple(url, file, onProgress)
                return@coroutineScope
            }
            preallocateFile(file, totalBytes)
            val downloadedBytes = AtomicLong(0)
            val progressJob = launchProgressReporter(downloadedBytes, totalBytes, onProgress)
            try {
                fetchChunksParallel(url, file, totalBytes, downloadedBytes)
            } finally {
                progressJob.cancel()
                // Final flush of progress so the UI doesn't appear stuck at
                // <100% if the polling loop was mid-sleep when the last
                // chunk finished.
                onProgress(downloadedBytes.get().toDouble() / totalBytes)
            }
        }

    private suspend fun resolveContentLength(url: String): Long {
        var totalBytes = client.getContentLength(url) ?: 0L
        if (totalBytes <= 0) {
            totalBytes =
                client.getContentLength(url, headers = mapOf("Range" to "bytes=0-0")) ?: 0L
        }
        return totalBytes
    }

    private suspend fun preallocateFile(file: File, totalBytes: Long) {
        withContext(Dispatchers.IO) {
            RandomAccessFile(file, "rw").use { raf -> raf.setLength(totalBytes) }
        }
    }

    private fun CoroutineScope.launchProgressReporter(
        downloadedBytes: AtomicLong,
        totalBytes: Long,
        onProgress: (Double) -> Unit,
    ) = launch(Dispatchers.Default) {
        // Throttled progress reporter: ONE coroutine polls the shared
        // counter at PROGRESS_INTERVAL_MS instead of every download
        // thread emitting on every 64KB write. Without this, a fast
        // connection produces thousands of StateFlow emissions per
        // second (each does an immutable Map copy of activeDownloads),
        // pinning the dispatcher and starving the actual network reads.
        while (isActive) {
            val done = downloadedBytes.get()
            onProgress(done.toDouble() / totalBytes)
            if (done >= totalBytes) break
            delay(PROGRESS_INTERVAL_MS)
        }
    }

    private suspend fun fetchChunksParallel(
        url: String,
        file: File,
        totalBytes: Long,
        downloadedBytes: AtomicLong,
    ) = coroutineScope {
        val chunkSize = totalBytes / CHUNK_COUNT
        val jobs = (0 until CHUNK_COUNT).map { i ->
            val start = i * chunkSize
            val end = if (i == CHUNK_COUNT - 1) totalBytes - 1 else (i + 1) * chunkSize - 1
            // No catch here: a failed chunk must fail the download (the caller's
            // catch deletes the partial file). Swallowing it used to leave a
            // zero-filled hole in the preallocated file marked as success.
            async(Dispatchers.IO) {
                fetchChunk(url, file, start, end, downloadedBytes)
            }
        }
        jobs.forEach { it.await() }
        // NetworkClient.stream reports a mid-transfer drop as a clean -1 EOF, so a
        // short chunk also completes "successfully" — reject short files here.
        val done = downloadedBytes.get()
        if (done != totalBytes) {
            throw java.io.IOException("Incomplete download: $done of $totalBytes bytes")
        }
    }

    private suspend fun fetchChunk(
        url: String,
        file: File,
        start: Long,
        end: Long,
        downloadedBytes: AtomicLong,
    ) {
        client.stream(
            url,
            headers = mapOf("Range" to "bytes=$start-$end")
        ) { stream, response ->
            // Null stream = non-streamable status (error body, 416 on the range, ...).
            // HTTP 200 means the server ignored Range and sent the entire file; refuse
            // writing it at a non-zero offset so chunks cannot overlap and corrupt the file.
            if (stream == null || response.status != HTTP_PARTIAL_CONTENT) {
                throw java.io.IOException(
                    "Range request failed for bytes=$start-$end (status=${response.status})"
                )
            }
            val expectedLength = end - start + 1
            // RandomAccessFile.write is unbuffered —
            // wrap it via FileChannel so the 64KB
            // socket reads are coalesced into 256KB
            // disk syscalls. ~4× fewer write
            // syscalls per chunk at high bandwidth.
            RandomAccessFile(file, "rw").use { raf ->
                raf.seek(start)
                BufferedOutputStream(
                    Channels.newOutputStream(raf.channel),
                    WRITE_BUFFER_SIZE,
                ).use { out ->
                    copyChunkStream(stream, out, expectedLength, downloadedBytes)
                }
            }
        }
    }

    private suspend fun copyChunkStream(
        stream: NetworkDataStream,
        out: BufferedOutputStream,
        expectedLength: Long,
        downloadedBytes: AtomicLong,
    ) {
        val buffer = ByteArray(READ_BUFFER_SIZE)
        var written = 0L
        while (!stream.isClosedForRead && written < expectedLength) {
            if (isStopped) return
            val bytesRead = stream.read(buffer)
            if (bytesRead == -1) break
            val toWrite = minOf(bytesRead.toLong(), expectedLength - written).toInt()
            out.write(buffer, 0, toWrite)
            written += toWrite
            downloadedBytes.addAndGet(toWrite.toLong())
        }
        out.flush()
    }

    private suspend fun downloadFileSimple(url: String, file: File, onProgress: (Double) -> Unit) {
        // No catch here: like the chunked path, a transfer error must reach the
        // caller's catch (partial-file cleanup + failure), not a success row.
        client.stream(url) { stream, response ->
            if (stream == null) throw java.io.IOException("Simple download request failed for $url")
            val totalBytes = response.contentLength
            var downloadedBytes = 0L
            var lastReportedMs = 0L
            BufferedOutputStream(file.outputStream(), WRITE_BUFFER_SIZE).use { output ->
                val buffer = ByteArray(READ_BUFFER_SIZE)
                while (!stream.isClosedForRead) {
                    if (isStopped) {
                        file.delete()
                        return@stream
                    }
                    val read = stream.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    downloadedBytes += read
                    if (totalBytes != null && totalBytes > 0) {
                        val now = System.currentTimeMillis()
                        if (now - lastReportedMs >= PROGRESS_INTERVAL_MS) {
                            onProgress(downloadedBytes.toDouble() / totalBytes.toDouble())
                            lastReportedMs = now
                        }
                    }
                }
                output.flush()
                if (totalBytes != null && totalBytes > 0) {
                    onProgress(downloadedBytes.toDouble() / totalBytes.toDouble())
                    // Same -1-on-drop truncation as the chunked path: a short read
                    // breaks the loop cleanly, so verify the length when known.
                    if (downloadedBytes != totalBytes) {
                        throw java.io.IOException(
                            "Incomplete download: $downloadedBytes of $totalBytes bytes"
                        )
                    }
                }
            }
        }
    }

    /** Shared constants and helpers for DownloadWorker. */
    companion object {
        private const val TAG = "DownloadWorker"
        private const val CHANNEL_DOWNLOADS = "downloads"
        private const val DOWNLOAD_NOTIFICATION_BASE = 7300
        private const val FULL_PROGRESS = 100
        private const val CHUNK_COUNT = 4
        private const val HTTP_PARTIAL_CONTENT = 206
        private const val PROGRESS_VIDEO_WEIGHT = 0.5
        /**
         * Socket-read buffer. 64KB matches NewPipe's downloader and is large
         * enough that read/write syscall overhead is negligible compared to
         * network throughput; 8KB (the previous value) pegged the dispatcher
         * on syscalls long before the network was saturated.
         */
        private const val READ_BUFFER_SIZE = 64 * 1024

        /**
         * File-write buffer wrapped around [RandomAccessFile.channel]. Larger
         * than [READ_BUFFER_SIZE] so multiple socket reads collapse into one
         * disk write.
         */
        private const val WRITE_BUFFER_SIZE = 256 * 1024

        /** Maximum UI update rate for download progress, in milliseconds. */
        private const val PROGRESS_INTERVAL_MS = 250L

        fun enqueue(context: Context, videoInfo: VideoInfo, videoUrl: String, audioUrl: String?) {
            val data =
                Data.Builder()
                    .putLong("videoID", videoInfo.videoID)
                    .putString("name", videoInfo.name)
                    .putLong("duration", videoInfo.duration)
                    .putLong("views", videoInfo.views)
                    .putLong("uploadDate", videoInfo.uploadDate.epochSeconds)
                    .putString("thumbnailURL", videoInfo.thumbnailURL)
                    .putString("author", videoInfo.author)
                    .putString("videoUrl", videoUrl)
                    .putString("audioUrl", audioUrl)
                    .build()

            val request = OneTimeWorkRequestBuilder<DownloadWorker>().setInputData(data).build()

            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    "download_${videoInfo.videoID}",
                    ExistingWorkPolicy.KEEP,
                    request
                )
        }
    }
}
