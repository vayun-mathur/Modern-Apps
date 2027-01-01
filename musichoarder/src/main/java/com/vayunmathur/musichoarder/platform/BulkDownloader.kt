package com.vayunmathur.musichoarder.platform

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.musichoarder.data.HoarderRepository
import com.vayunmathur.musichoarder.data.QueueTrackEntity
import com.vayunmathur.musichoarder.domain.AudioFormat
import com.vayunmathur.musichoarder.domain.ChunkRangePlanner
import com.vayunmathur.musichoarder.domain.DownloadState
import com.vayunmathur.musichoarder.domain.HoarderSettings
import com.vayunmathur.musichoarder.domain.LibraryPathPlanner
import com.vayunmathur.musichoarder.domain.Mp4AtomTagger
import com.vayunmathur.musichoarder.domain.OggOpusTagger
import com.vayunmathur.musichoarder.domain.ResolvedAudioStream
import com.vayunmathur.musichoarder.domain.WebmOpusDemuxer
import com.vayunmathur.musichoarder.network.Networking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Live progress summary published by [BulkDownloader] for `HoardService` notifications. */
data class HoardProgressSnapshot(
    val isRunning: Boolean = false,
    val activeCount: Int = 0,
    val completedCount: Int = 0,
    val totalCount: Int = 0,
    val currentTitle: String = "",
)

/**
 * High-performance concurrent bulk download & lossless tagging engine:
 * - Runs `1..6` (default `4`) simultaneous track downloads via Kotlin coroutines + [Semaphore].
 * - Pipelines lookahead stream/artwork/lyrics resolution for upcoming tracks while current tracks
 *   download via DASH `&range=start-end` chunks and tag losslessly.
 * - Supports pause/resume/cancel, exponential-backoff retries, and MediaStore duplicate skipping.
 */
class BulkDownloader private constructor(
    context: Context,
    private val repository: HoarderRepository,
    private val writer: MusicLibraryWriter,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val stagingDir = File(appContext.cacheDir, "hoard_staging")
    private val pumpMutex = Mutex()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val prefetchCache = ConcurrentHashMap<String, Deferred<PrefetchedTrack>>()
    private val completedSessionCount = AtomicInteger(0)
    private val totalSessionCount = AtomicInteger(0)

    @Volatile
    private var paused = false

    @Volatile
    private var pumpJob: Job? = null

    private val _progress = MutableStateFlow(HoardProgressSnapshot())

    /** Live progress snapshot observed by `HoardService` and UI status surfaces. */
    val progress: StateFlow<HoardProgressSnapshot> = _progress.asStateFlow()

    /** Starts or wakes the concurrent queue worker loop. */
    fun startOrResume() {
        paused = false
        scope.launch {
            pumpMutex.withLock {
                if (pumpJob?.isActive == true) return@withLock
                pumpJob = scope.launch { runQueueLoop() }
            }
        }
    }

    /** Pauses all active and queued downloads cleanly. */
    fun pauseAll() {
        paused = true
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        prefetchCache.values.forEach { it.cancel() }
        prefetchCache.clear()
        scope.launch {
            repository.pauseAll()
            publishSnapshot(isRunning = false, currentTitle = "")
        }
    }

    /** Cancels and removes a single track by [videoId]. */
    fun cancelTrack(videoId: String) {
        activeJobs.remove(videoId)?.cancel()
        prefetchCache.remove(videoId)?.cancel()
        scope.launch { repository.removeTrack(videoId) }
    }

    private suspend fun runQueueLoop() {
        stagingDir.mkdirs()
        repository.recoverInterruptedDownloads()
        completedSessionCount.set(0)
        val initial = repository.getQueuedTracks()
        totalSessionCount.set(initial.size)
        if (initial.isEmpty()) {
            publishSnapshot(isRunning = false, currentTitle = "")
            return
        }
        val settings = repository.prefs.readSettings()
        val semaphore = Semaphore(settings.maxConcurrency)
        publishSnapshot(isRunning = true, currentTitle = initial.first().title)

        var keepRunning = true
        while (!paused && keepRunning) {
            val queued = repository.getQueuedTracks().filterNot { activeJobs.containsKey(it.videoId) }
            if (queued.isEmpty()) {
                if (activeJobs.isEmpty()) {
                    keepRunning = false
                } else {
                    delay(POLL_IDLE_MS)
                }
            } else {
                val combined = queued.size + completedSessionCount.get() + activeJobs.size
                if (combined > totalSessionCount.get()) totalSessionCount.set(combined)
                scheduleLookaheadPrefetch(queued, settings)
                queued
                    .filterNot { activeJobs.containsKey(it.videoId) }
                    .forEach { track -> if (!paused) launchTrackWorker(track, settings, semaphore) }
                delay(POLL_IDLE_MS)
            }
        }
        prefetchCache.values.forEach { it.cancel() }
        prefetchCache.clear()
        publishSnapshot(isRunning = false, currentTitle = "")
    }

    private fun scheduleLookaheadPrefetch(
        queued: List<QueueTrackEntity>,
        settings: HoarderSettings,
    ) {
        val window = settings.maxConcurrency + LOOKAHEAD_EXTRA
        for (track in queued.take(window)) {
            prefetchCache.computeIfAbsent(track.videoId) {
                scope.async {
                    val format = track.audioFormat
                    val resolved = Networking.resolveAudioStream(track.videoId, format)
                    val artDeferred =
                        if (settings.embedCoverArt) {
                            async {
                                val artUrl = track.thumbnailUrl.ifBlank { resolved.fallbackThumbnailUrl }
                                Networking.fetchCoverArtCached(artUrl, writer::processArtwork)
                            }
                        } else {
                            null
                        }
                    val lyricsDeferred =
                        if (settings.embedLyrics && track.lyrics.isBlank()) {
                            async { Networking.fetchLyrics(track.videoId) }
                        } else {
                            null
                        }
                    PrefetchedTrack(
                        resolved = resolved,
                        coverArt = artDeferred?.await(),
                        lyrics = lyricsDeferred?.await(),
                    )
                }
            }
        }
    }

    private fun launchTrackWorker(
        track: QueueTrackEntity,
        settings: HoarderSettings,
        semaphore: Semaphore,
    ) {
        val job =
            scope.launch {
                semaphore.withPermit {
                    if (paused) return@withPermit
                    processTrackWithRetries(track, settings)
                }
            }
        activeJobs[track.videoId] = job
        job.invokeOnCompletion {
            activeJobs.remove(track.videoId)
            publishSnapshot(isRunning = activeJobs.isNotEmpty(), currentTitle = track.title)
        }
    }

    private suspend fun processTrackWithRetries(
        track: QueueTrackEntity,
        settings: HoarderSettings,
    ) {
        var lastError = ""
        for (attempt in 0..MAX_TRACK_RETRIES) {
            if (paused) return
            try {
                processSingleTrack(track, settings)
                completedSessionCount.incrementAndGet()
                return
            } catch (e: CancellationException) {
                if (paused) {
                    repository.updateStatus(track.videoId, DownloadState.PAUSED)
                }
                throw e
            } catch (e: IOException) {
                lastError = e.message ?: "Network error"
                prefetchCache.remove(track.videoId)
                Log.debug(TAG, "Track ${track.videoId} attempt ${attempt + 1} failed: $lastError")
                if (attempt < MAX_TRACK_RETRIES) {
                    delay(ChunkRangePlanner.backoffDelayMs(attempt))
                }
            } catch (e: IllegalArgumentException) {
                lastError = e.message ?: "Audio tagging error"
                break
            }
        }
        repository.updateStatus(track.videoId, DownloadState.FAILED, lastError)
    }

    private suspend fun processSingleTrack(
        initialTrack: QueueTrackEntity,
        settings: HoarderSettings,
    ) {
        val current = repository.getTrack(initialTrack.videoId) ?: initialTrack
        if (skipIfAlreadyInMediaStore(current, settings)) return

        publishSnapshot(isRunning = true, currentTitle = current.title)
        repository.updateProgress(current.videoId, DownloadState.DOWNLOADING, 0, 0L, 0L)

        val prefetched = consumePrefetch(current, settings)
        val enriched = mergeFallbackMetadata(current, prefetched)
        val actualFormat = if (prefetched.resolved.stream.isOpus) AudioFormat.OPUS else AudioFormat.M4A
        downloadTagAndSave(enriched, prefetched, actualFormat, settings)
    }

    private suspend fun skipIfAlreadyInMediaStore(
        current: QueueTrackEntity,
        settings: HoarderSettings,
    ): Boolean {
        if (!settings.skipDuplicates) return false
        val desiredFormat = current.audioFormat
        val planned = LibraryPathPlanner.plan(current.toMusicTrack(), desiredFormat, settings.folderLayout)
        val existingUri = writer.findExistingUri(planned) ?: return false
        repository.markCompleted(
            videoId = current.videoId,
            finalBytes = current.totalBytes,
            mediaStoreUri = existingUri,
            relativePath = planned.relativePath,
            fileName = planned.fileName,
            format = desiredFormat,
        )
        return true
    }

    private suspend fun downloadTagAndSave(
        enriched: QueueTrackEntity,
        prefetched: PrefetchedTrack,
        actualFormat: AudioFormat,
        settings: HoarderSettings,
    ) {
        val stageFile = File(stagingDir, "${enriched.videoId}.raw")
        try {
            var lastReportMs = 0L
            var lastPct = -1
            Networking.downloadAudioChunked(
                streamUrl = prefetched.resolved.stream.url,
                contentLength = prefetched.resolved.stream.contentLength,
                destFile = stageFile,
                onProgress = { done, total ->
                    val pct =
                        if (total > 0L) {
                            ((done * PERCENT_SCALE) / total).toInt().coerceIn(0, TAGGING_PROGRESS_PERCENT)
                        } else {
                            0
                        }
                    val now = System.currentTimeMillis()
                    val elapsedEnough = now - lastReportMs >= PROGRESS_THROTTLE_MS
                    val shouldReport = pct != lastPct && (elapsedEnough || pct >= TAGGING_PROGRESS_PERCENT)
                    if (shouldReport) {
                        lastReportMs = now
                        lastPct = pct
                        repository.updateProgress(enriched.videoId, DownloadState.DOWNLOADING, pct, done, total)
                    }
                },
                ioDispatcher = ioDispatcher,
            )

            repository.updateProgress(
                enriched.videoId,
                DownloadState.TAGGING,
                TAGGING_PROGRESS_PERCENT,
                stageFile.length(),
                stageFile.length(),
            )
            val tags = enriched.toAudioTags(coverArt = prefetched.coverArt, includeLyrics = settings.embedLyrics)
            val taggedBytes = tagAudioBytes(stageFile, actualFormat, tags)
            val planned = LibraryPathPlanner.plan(enriched.toMusicTrack(), actualFormat, settings.folderLayout)
            val saved = writer.saveAudioFile(taggedBytes, planned, actualFormat, tags)
            repository.markCompleted(
                videoId = enriched.videoId,
                finalBytes = saved.sizeBytes,
                mediaStoreUri = saved.contentUri,
                relativePath = saved.relativePath,
                fileName = saved.fileName,
                format = actualFormat,
            )
        } finally {
            stageFile.delete()
        }
    }

    private suspend fun consumePrefetch(
        track: QueueTrackEntity,
        settings: HoarderSettings,
    ): PrefetchedTrack {
        val deferred = prefetchCache.remove(track.videoId)
        if (deferred != null) {
            return deferred.await()
        }
        val resolved = Networking.resolveAudioStream(track.videoId, track.audioFormat)
        val artUrl = track.thumbnailUrl.ifBlank { resolved.fallbackThumbnailUrl }
        val art = if (settings.embedCoverArt) Networking.fetchCoverArtCached(artUrl, writer::processArtwork) else null
        val lyrics = if (settings.embedLyrics && track.lyrics.isBlank()) Networking.fetchLyrics(track.videoId) else null
        return PrefetchedTrack(resolved = resolved, coverArt = art, lyrics = lyrics)
    }

    private suspend fun mergeFallbackMetadata(
        track: QueueTrackEntity,
        prefetched: PrefetchedTrack,
    ): QueueTrackEntity {
        val resolved = prefetched.resolved
        val updated =
            track.copy(
                title =
                    if (track.title.isBlank() || track.title == track.videoId) {
                        resolved.fallbackTitle.ifBlank { track.title }
                    } else {
                        track.title
                    },
                artist = track.artist.ifBlank { resolved.fallbackArtist },
                albumArtist = track.albumArtist.ifBlank { track.artist.ifBlank { resolved.fallbackArtist } },
                durationSeconds =
                    if (track.durationSeconds > 0) track.durationSeconds else resolved.fallbackDurationSeconds,
                thumbnailUrl = track.thumbnailUrl.ifBlank { resolved.fallbackThumbnailUrl },
                lyrics = track.lyrics.ifBlank { prefetched.lyrics.orEmpty() },
            )
        if (updated != track) {
            repository.updateTrackMetadata(updated)
        }
        return updated
    }

    private suspend fun tagAudioBytes(
        stageFile: File,
        format: AudioFormat,
        tags: com.vayunmathur.musichoarder.domain.AudioTags,
    ): ByteArray =
        withContext(ioDispatcher) {
            val raw = stageFile.readBytes()
            when (format) {
                AudioFormat.M4A -> Mp4AtomTagger.tagMp4(raw, tags)
                AudioFormat.OPUS ->
                    when {
                        WebmOpusDemuxer.isWebm(raw) -> OggOpusTagger.remuxWebmToOggOpus(raw, tags)
                        OggOpusTagger.isOgg(raw) -> OggOpusTagger.retagOggOpus(raw, tags)
                        else -> throw IllegalArgumentException("Unsupported Opus input container")
                    }
            }
        }

    private fun publishSnapshot(
        isRunning: Boolean,
        currentTitle: String,
    ) {
        _progress.value =
            HoardProgressSnapshot(
                isRunning = isRunning,
                activeCount = activeJobs.size,
                completedCount = completedSessionCount.get(),
                totalCount = totalSessionCount.get().coerceAtLeast(completedSessionCount.get() + activeJobs.size),
                currentTitle = currentTitle,
            )
    }

    private data class PrefetchedTrack(
        val resolved: ResolvedAudioStream,
        val coverArt: ByteArray?,
        val lyrics: String?,
    )

    /** Singleton accessor for the shared [BulkDownloader] instance. */
    companion object {
        private const val TAG = "BulkDownloader"
        private const val MAX_TRACK_RETRIES = 2
        private const val LOOKAHEAD_EXTRA = 2
        private const val POLL_IDLE_MS = 250L
        private const val PROGRESS_THROTTLE_MS = 180L
        private const val PERCENT_SCALE = 100L
        private const val TAGGING_PROGRESS_PERCENT = 99

        @Volatile
        private var instance: BulkDownloader? = null

        fun get(context: Context): BulkDownloader =
            instance ?: synchronized(this) {
                val app = context.applicationContext
                instance ?: BulkDownloader(
                    context = app,
                    repository = HoarderRepository.get(app),
                    writer = MusicLibraryWriter(app),
                ).also { instance = it }
            }
    }
}
