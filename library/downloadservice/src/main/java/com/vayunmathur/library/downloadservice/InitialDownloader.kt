package com.vayunmathur.library.downloadservice

import android.app.DownloadManager
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.vayunmathur.library.downloadservice.R
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.round
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * Internal unit of work: one on-disk [fileName] fetched from a single [url] with
 * an optional [sha256] verified after the download completes. Both the plain
 * `Triple(url, fileName, description)` API and the [ModelDownloadItem] API funnel
 * into this so the download loop only deals with one shape.
 *
 * [fileName] may contain a subdirectory (`small100/encoder.ncnn.bin`), which the
 * download loop creates on demand.
 */
internal data class DownloadSpec(
    val fileName: String,
    val description: String,
    val url: String,
    val sha256: String? = null,
    val expectedBytes: Long? = null,
)

private fun Triple<String, String, String>.toSpec() = DownloadSpec(fileName = second, description = third, url = first)

private fun ModelDownloadItem.toSpec() =
    DownloadSpec(
        fileName = fileName,
        description = description,
        url = url,
        sha256 = sha256,
        expectedBytes = expectedBytes,
    )

@Composable
fun InitialDownloadChecker(
    ds: DataStoreUtils,
    filesToDownload: List<Triple<String, String, String>>,
    mainPage: @Composable () -> Unit,
) = InitialDownloadCheckerSpecs(ds, filesToDownload.map { it.toSpec() }, mainPage)

/**
 * Model variant of [InitialDownloadChecker]: each [ModelDownloadItem] is fetched
 * from the self-hosted mirror only (no third-party fallback), with optional
 * SHA-256 integrity verification. This is the supply-chain mitigation #1 entry
 * point (see [ModelUrls]).
 */
@Composable
fun InitialModelDownloadChecker(
    ds: DataStoreUtils,
    models: List<ModelDownloadItem>,
    mainPage: @Composable () -> Unit,
) = InitialDownloadCheckerSpecs(ds, models.map { it.toSpec() }, mainPage)

internal enum class GateState {
    Checking,
    Ready,
    NeedsDownload,
}

@Composable
private fun InitialDownloadCheckerSpecs(
    ds: DataStoreUtils,
    specs: List<DownloadSpec>,
    mainPage: @Composable () -> Unit,
) {
    val context = LocalContext.current
    // Gate on the actual presence of the requested files on disk rather than a
    // DataStore flag: if they are all already downloaded, go straight to the app;
    // otherwise show the download screen. This self-heals if a file is deleted or
    // the flag drifts out of sync with disk.
    //
    // On a cold start DataStoreUtils's synchronous mirror is empty until the file
    // loads from disk, so when every file is already on disk at its expected size
    // we await DataStore hydration (and, if a marker was cleared/upgraded, verify
    // SHA-256 offline) before showing the download screen or enqueuing WorkManager.
    var gateState by remember(specs) {
        mutableStateOf(initialGateState(context.getExternalFilesDir(null), ds, specs))
    }
    if (gateState == GateState.Checking) {
        LaunchedEffect(specs) {
            val satisfied = verifyFilesOffline(context.getExternalFilesDir(null), ds, specs)
            gateState = if (satisfied) GateState.Ready else GateState.NeedsDownload
        }
    }
    when (gateState) {
        GateState.Ready -> mainPage()
        GateState.Checking -> Surface(Modifier.fillMaxSize()) {}
        GateState.NeedsDownload ->
            InitialDownloadScreen(
                ds,
                specs,
                onAllDownloaded = { gateState = GateState.Ready },
            )
    }
}

internal fun initialGateState(
    dir: File?,
    ds: DataStoreUtils,
    specs: List<DownloadSpec>,
): GateState {
    val manifest = specsToManifest(specs)
    return when {
        manifestSatisfied(dir, ds, manifest) -> GateState.Ready
        allFilesExistWithExpectedSize(dir, manifest) -> GateState.Checking
        else -> GateState.NeedsDownload
    }
}

internal fun allFilesExistWithExpectedSize(
    dir: File?,
    manifest: VerifiedManifest,
): Boolean {
    if (dir == null) return false
    return manifest.entries.all { entry ->
        val file = safeChildFile(dir, entry.fileName) ?: return@all false
        file.isFile && (entry.expectedBytes == null || file.length() == entry.expectedBytes)
    }
}

/**
 * Offline-safe gate verification run when files are on disk at their expected sizes
 * but the synchronous DataStore mirror has not confirmed their `verified_*` markers:
 * 1. Awaits [DataStoreUtils.snapshot] so persisted markers load from disk (and hydrate
 *    the synchronous mirror).
 * 2. If any hash-pinned file still lacks a matching marker (e.g. DataStore was cleared
 *    or upgraded from an older build), hashes it on [Dispatchers.IO] and writes its
 *    `verified_*` marker on match.
 *
 * Returns true only when every spec is present on disk and verified, without touching
 * the network or enqueuing WorkManager.
 */
internal suspend fun verifyFilesOffline(
    dir: File?,
    ds: DataStoreUtils,
    specs: List<DownloadSpec>,
): Boolean =
    withContext(Dispatchers.IO) {
        if (dir == null) return@withContext false
        val manifest = specsToManifest(specs)
        val snapshot = ds.snapshot()
        if (manifestSatisfied(dir, snapshot::getString, manifest)) {
            return@withContext true
        }
        val files =
            specs.map { spec ->
                val file = safeChildFile(dir, spec.fileName) ?: return@withContext false
                if (!file.isFile || !sizeOk(file, spec.expectedBytes)) return@withContext false
                spec to file
            }
        val ctx = coroutineContext
        for ((spec, file) in files) {
            ctx.ensureActive()
            val want = spec.sha256 ?: continue
            if (snapshot.getString("verified_${spec.fileName}") == want) continue
            if (!checksumOk(file, want) { ctx.ensureActive() }) return@withContext false
            ds.setDouble("progress_${spec.fileName}", 1.0)
            ds.setDouble("speed_${spec.fileName}", 0.0)
            markVerified(ds, spec)
        }
        true
    }

private suspend fun allFilesPresentAwait(
    context: Context,
    ds: DataStoreUtils,
    specs: List<DownloadSpec>,
): Boolean =
    withContext(Dispatchers.IO) {
        val snapshot = ds.snapshot()
        manifestSatisfied(
            context.getExternalFilesDir(null),
            snapshot::getString,
            specsToManifest(specs),
        )
    }

/**
 * Resolves [relativeName] strictly inside [baseDir], rejecting absolute paths
 * and `..` traversal segments that would escape [baseDir].
 */
internal fun safeChildFile(
    baseDir: File,
    relativeName: String,
): File? {
    if (relativeName.isBlank()) return null
    val raw = File(relativeName)
    if (raw.isAbsolute) return null
    return try {
        val root = baseDir.canonicalFile
        val resolved = File(root, relativeName).canonicalFile
        val rootPath = root.path
        val resolvedPath = resolved.path
        val prefix = if (rootPath.endsWith(File.separator)) rootPath else rootPath + File.separator
        if (resolvedPath.startsWith(prefix)) resolved else null
    } catch (_: IOException) {
        null
    }
}

/**
 * The on-disk gate state for one download set: the expected SHA-256 and size
 * per file, read from the current [DownloadSpec]s.
 *
 * Compared against the real files plus the `verified_*` markers the download
 * loop writes, so the gate never treats an unverified file as complete. Pure
 * and host-testable: [dir] stands in for the app's external files dir.
 */
internal data class VerifiedManifest(
    val entries: List<VerifiedEntry>,
)

internal data class VerifiedEntry(
    val fileName: String,
    val sha256: String?,
    val expectedBytes: Long?,
)

internal fun specsToManifest(specs: List<DownloadSpec>): VerifiedManifest =
    VerifiedManifest(
        specs.map { VerifiedEntry(it.fileName, it.sha256, it.expectedBytes) },
    )

/**
 * Cheap per-launch gate: every file exists at its expected size (when pinned),
 * and every hash-pinned file carries a `verified_<fileName>` marker equal to the
 * currently-expected SHA-256.
 *
 * The marker is what makes a model update re-download: bump the pinned hash and
 * the stored marker no longer matches, so the set reads as incomplete. The size
 * check catches a truncated file without rehashing gigabytes on every start.
 * Files with no pinned hash and no pinned size pass on existence, exactly as
 * before, so unpinned consumers (maps basemap, beacon stores without a hash)
 * see no behaviour change.
 */
internal fun manifestSatisfied(
    dir: File?,
    verifiedMarker: (String) -> String?,
    manifest: VerifiedManifest,
): Boolean {
    if (dir == null) return false
    return manifest.entries.all { entry ->
        val file = safeChildFile(dir, entry.fileName) ?: return@all false
        if (!file.isFile) return@all false
        if (entry.expectedBytes != null && file.length() != entry.expectedBytes) return@all false
        val want = entry.sha256 ?: return@all true
        verifiedMarker("verified_${entry.fileName}") == want
    }
}

internal fun manifestSatisfied(
    dir: File?,
    ds: DataStoreUtils,
    manifest: VerifiedManifest,
): Boolean = manifestSatisfied(dir, ds::getString, manifest)

/** Records that [spec]'s file on disk matches its currently-pinned SHA-256. */
internal suspend fun markVerified(
    ds: DataStoreUtils,
    spec: DownloadSpec,
) {
    val sha = spec.sha256 ?: return
    ds.setString("verified_${spec.fileName}", sha)
}

@Composable
@Suppress("LongMethod")
internal fun InitialDownloadScreen(
    ds: DataStoreUtils,
    specs: List<DownloadSpec>,
    onAllDownloaded: () -> Unit = {},
) {
    val context = LocalContext.current

    // The download runs in a WorkManager job, not in this composition: it used to live in a
    // LaunchedEffect, so leaving the screen (or a configuration change) cancelled a multi-hundred-MB
    // transfer. The screen only enqueues and observes now; `.part` files let a stopped run resume.
    val workName = remember(specs) { ModelDownloadWorker.uniqueName(specs) }
    var completed by remember(specs) { mutableStateOf(false) }
    val completeOnce: () -> Unit = {
        if (!completed) {
            completed = true
            onAllDownloaded()
        }
    }
    LaunchedEffect(specs) { ModelDownloadWorker.enqueue(context, specs) }

    val workInfo by remember(workName) {
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(workName)
    }.collectAsState(emptyList())
    val state = workInfo.firstOrNull()?.state

    LaunchedEffect(state) {
        // SUCCEEDED means runDownloadsCore verified every file, so the gate below
        // passes; still re-check disk rather than trusting the worker result, so a
        // file deleted between the last byte and this frame re-shows the screen.
        if (state == WorkInfo.State.SUCCEEDED && allFilesPresentAwait(context, ds, specs)) {
            completeOnce()
        }
    }

    // Belt-and-suspenders: if every file is present and verified on disk while this
    // screen is open (e.g. DataStore markers finish hydrating or another path completes
    // the files while WorkManager stays ENQUEUED offline), cancel the unique job and
    // proceed immediately regardless of WorkInfo.State.
    LaunchedEffect(specs, workName) {
        val hashPinned = specs.filter { it.sha256 != null }
        if (hashPinned.isEmpty()) return@LaunchedEffect
        val markerFlows = hashPinned.map { spec -> ds.stringFlow("verified_${spec.fileName}") }
        combine(markerFlows) { markers ->
            hashPinned.indices.all { i -> markers[i] == hashPinned[i].sha256 }
        }.collect { allMarkersMatch ->
            if (allMarkersMatch && allFilesPresentAwait(context, ds, specs)) {
                WorkManager.getInstance(context).cancelUniqueWork(workName)
                completeOnce()
            }
        }
    }

    Scaffold { paddingValues ->
        Column(
            Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .padding(24.dp),
        ) {
            Text(
                text = stringResource(R.string.initializing_system),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.downloading_required_components_for_this),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )

            Spacer(Modifier.height(32.dp))

            // A silently-stuck screen was the old failure mode: every attempt threw, the loop gave
            // up, and nothing said so. Offer an explicit retry instead.
            if (state == WorkInfo.State.FAILED) {
                Text(
                    text = stringResource(R.string.download_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = { ModelDownloadWorker.retry(context, specs) }) {
                    Text(
                        text = stringResource(R.string.retry),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(24.dp))
            }

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                items(specs, key = { it.fileName }) { spec ->
                    // Each item observes its own progress and speed from DataStore.
                    // "Done" needs both progress (1.0) and this run's verified
                    // marker — a stale 1.0 left by an older app version must not
                    // read as complete. Unpinned files keep the old threshold.
                    val progress by ds.doubleFlow("progress_${spec.fileName}").collectAsState(0.0)
                    val speedMbps by ds.doubleFlow("speed_${spec.fileName}").collectAsState(0.0)
                    val marker by ds
                        .stringFlow("verified_${spec.fileName}")
                        .collectAsState(initial = null as String?)
                    val verified = spec.sha256?.let { marker == it } ?: true
                    val isDone = progress >= 0.999 && verified

                    FileProgressItem(
                        label = spec.description,
                        progress = progress,
                        speedMbps = speedMbps,
                        isDone = isDone,
                    )
                }
            }
        }
    }
}

private const val SPEED_WINDOW_MS = 4000L
private const val BYTES_PER_MEGABIT = 1_000_000.0
private const val MIN_SPEED_SPAN_SEC = 0.5

/** How often to publish progress/speed to DataStore while streaming. */
private const val PUBLISH_INTERVAL_MS = 500L

/** Bounded retry for transient network failures per file. */
private const val MAX_ATTEMPTS = 4
private const val RETRY_DELAY_MS = 2000L

private const val DOWNLOAD_BUFFER_SIZE = 1 shl 16
private const val MILLIS_PER_SECOND = 1000.0
private const val BITS_PER_BYTE = 8.0
private const val CONNECT_TIMEOUT_MS = 30_000
private const val READ_TIMEOUT_MS = 30_000

/** Range unsatisfiable: the requested offset is at or past the body's end. */
private const val HTTP_RANGE_NOT_SATISFIABLE = 416

private const val TAG = "ModelDownload"

/**
 * Mirror-only on-demand download: fetches each [ModelDownloadItem] from the
 * self-hosted mirror (no third-party fallback), with optional SHA-256
 * verification (supply-chain mitigation #1). Publishes the same `progress_*` /
 * `speed_*` DataStore keys as the initial screen and skips files already present
 * on disk. Returns whether every file ended up on disk and verified.
 *
 * This runs in the caller's scope, so it is for downloads the caller is already
 * waiting on; first-launch gating goes through [ModelDownloadWorker] instead.
 */
suspend fun downloadModels(
    context: Context,
    ds: DataStoreUtils,
    models: List<ModelDownloadItem>,
) = runDownloadsCore(context, ds, models.map { it.toSpec() })

/**
 * Self-managed streaming download loop. Each spec is streamed directly into the
 * app's [Context.getExternalFilesDir] with [java.net.HttpURLConnection], so the
 * files are ordinary app-owned files with no `DownloadManager` database row for
 * the system download provider to track or garbage-collect (the root cause of
 * the periodic model re-download).
 *
 * Files are processed sequentially; each publishes `progress_*` / `speed_*` for
 * the UI. On checksum mismatch the download is retried; on final failure any
 * `.part` file is left in place so the next run resumes it.
 *
 * Returns true only when every spec ended up on disk and verified, so the caller
 * ([ModelDownloadWorker]) can ask WorkManager to retry rather than reporting a
 * success that leaves the app gated forever.
 */
internal suspend fun runDownloadsCore(
    context: Context,
    ds: DataStoreUtils,
    specs: List<DownloadSpec>,
    targetDir: File? = null,
): Boolean =
    withContext(Dispatchers.IO) {
        val dir = targetDir ?: context.getExternalFilesDir(null)
        if (dir == null) {
            Log.error(TAG, "external files directory unavailable; cannot download models")
            return@withContext false
        }
        var allDownloaded = true
        for (spec in specs) {
            val file = safeChildFile(dir, spec.fileName)
            if (file == null) {
                Log.error(TAG, "refusing invalid download path: ${spec.fileName}")
                allDownloaded = false
                continue
            }
            // Sever any legacy DownloadManager claim on an already-present file before
            // we treat it as a plain app file (one-time, guarded — see fn docs).
            migrateLegacyDownload(context, ds, dir, spec)

            // A file already on disk still has to prove itself: size first (cheap),
            // then the pinned SHA when the verified marker does not match. A stale
            // bundle from an older app version (different pinned hash) or a
            // truncated one (wrong size) is deleted and re-downloaded below.
            if (file.exists()) {
                if (sizeOk(file, spec.expectedBytes) && checksumMatches(file, ds, spec)) {
                    ds.setDouble("progress_${spec.fileName}", 1.0)
                    continue
                } else {
                    file.delete()
                    ds.setDouble("progress_${spec.fileName}", 0.0)
                }
            }
            if (!downloadSpec(ds, dir, spec)) allDownloaded = false
        }
        allDownloaded
    }

/**
 * True when [file] may be skipped without re-downloading: size matches when
 * pinned, and the SHA matches when pinned. The SHA is only recomputed when the
 * file's stored `verified_*` marker differs from the currently-pinned hash —
 * which covers a first install (no marker yet) and a model update (pinned hash
 * bumped, marker stale). A match writes the marker so the launch gate and
 * later runs skip the rehash.
 */
internal suspend fun checksumMatches(
    file: File,
    ds: DataStoreUtils,
    spec: DownloadSpec,
): Boolean {
    val want = spec.sha256 ?: return true
    if (ds.getStringAwait("verified_${spec.fileName}") == want) return true
    val ctx = coroutineContext
    if (!checksumOk(file, want) { ctx.ensureActive() }) return false
    markVerified(ds, spec)
    return true
}

/** True when [file]'s size matches [expectedBytes], or when no size is pinned. */
internal fun sizeOk(
    file: File,
    expectedBytes: Long?,
): Boolean {
    if (expectedBytes == null) return true
    return file.isFile && file.length() == expectedBytes
}

private suspend fun downloadSpec(
    ds: DataStoreUtils,
    dir: File,
    spec: DownloadSpec,
): Boolean {
    val finalFile = safeChildFile(dir, spec.fileName) ?: return false
    val partFile = safeChildFile(dir, "${spec.fileName}.part") ?: return false

    repeat(MAX_ATTEMPTS) { attempt ->
        try {
            val inlineSha =
                if (ParallelRangeDownloader.tryParallelDownload(ds, spec, partFile)) {
                    null
                } else {
                    streamToPart(ds, spec, partFile)
                }
            val hashOk =
                if (inlineSha != null && spec.sha256 != null) {
                    inlineSha.equals(spec.sha256, ignoreCase = true)
                } else {
                    checksumOk(partFile, spec.sha256)
                }
            if (sizeOk(partFile, spec.expectedBytes) && hashOk) {
                finalizeDownload(ds, spec, partFile, finalFile)
                return true
            }
            // Corrupt/tampered/short copy — drop the partial and re-fetch from scratch.
            Log.status(TAG, "checksum mismatch for ${spec.fileName}; refetching")
            partFile.delete()
            ParallelRangeDownloader.bitmapFile(partFile).delete()
            ds.removeKeys(listOf(validatorKey(spec)))
        } catch (e: CancellationException) {
            // Cooperative cancellation (worker stopped): keep the `.part` so the
            // next run resumes via the Range header.
            throw e
        } catch (expected: IOException) {
            // Transient network error — keep the `.part` for resume and back off.
            Log.status(TAG, "attempt ${attempt + 1}/$MAX_ATTEMPTS failed for ${spec.fileName}", expected)
            if (attempt < MAX_ATTEMPTS - 1) delay(RETRY_DELAY_MS)
        }
    }
    Log.error(TAG, "giving up on ${spec.fileName} after $MAX_ATTEMPTS attempts")
    return false
}

private fun validatorKey(spec: DownloadSpec): String = "validator_${spec.fileName}"

/** Extracts a strong HTTP validator suitable for RFC 9110 `If-Range` (strong ETag or Last-Modified). */
private fun responseValidator(conn: HttpURLConnection): String? {
    val etag = conn.getHeaderField("ETag")?.trim()
    if (!etag.isNullOrEmpty() && !etag.startsWith("W/", ignoreCase = true)) return etag
    return conn.getHeaderField("Last-Modified")?.trim()?.takeIf { it.isNotEmpty() }
}

/** Parses the start byte offset from a `Content-Range: bytes <start>-<end>/<total>` header. */
internal fun parseContentRangeStart(header: String?): Long? {
    if (header == null) return null
    val body = header.trim().removePrefix("bytes ").trim()
    val dash = body.indexOf('-')
    if (dash <= 0) return null
    return body.substring(0, dash).trim().toLongOrNull()
}

/**
 * Streams [spec] from the network into [partFile]. Resumes an existing partial
 * with a `Range` request (guarded by `If-Range` when a validator was stored),
 * appending on HTTP 206 after confirming `Content-Range` starts at `startOffset`
 * and restarting (truncating) on 200. A 416 means the offset is at or past the
 * body's end: a partial that already holds the whole body (a run stopped after
 * the last byte but before finalizing) is left for the caller's verify-and-finalize,
 * while any other partial is discarded so the retry restarts from scratch instead
 * of asking for the same unsatisfiable range forever. Throws [IOException] on
 * premature EOF when Content-Length was declared. Publishes throttled
 * `progress_*` / `speed_*` while streaming.
 */
@Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth")
private suspend fun streamToPart(
    ds: DataStoreUtils,
    spec: DownloadSpec,
    partFile: File,
): String? {
    // fileName can name a subdirectory ("small100/encoder.ncnn.bin"). FileOutputStream does not
    // create missing parents, so without this every attempt died with ENOENT before a single byte
    // was written — which is exactly how the SMaLL-100 download hung at 0% with no error.
    partFile.parentFile?.mkdirs()
    var startOffset = if (partFile.exists()) partFile.length() else 0L
    val savedValidator = if (startOffset > 0) ds.getStringAwait(validatorKey(spec)) else null
    val rawConn =
        URL(spec.url).openConnection() as? HttpURLConnection
            ?: throw IOException("Unsupported URL scheme for ${spec.url}")
    val conn =
        rawConn.apply {
            DownloadTls.applyTo(this)
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            if (startOffset > 0) {
                setRequestProperty("Range", "bytes=$startOffset-")
                if (!savedValidator.isNullOrEmpty()) {
                    setRequestProperty("If-Range", savedValidator)
                }
            }
        }
    try {
        conn.connect()
        // Mirror MapTileCache.kt: treat 206 as a resume, 200 as a full restart
        // (the server ignored our Range or If-Range failed because the asset changed).
        val append =
            when (val code = conn.responseCode) {
                HttpURLConnection.HTTP_PARTIAL -> {
                    val rangeStart = parseContentRangeStart(conn.getHeaderField("Content-Range"))
                    if (rangeStart != null && rangeStart != startOffset) {
                        partFile.delete()
                        ds.removeKeys(listOf(validatorKey(spec)))
                        throw IOException(
                            "Content-Range start $rangeStart != requested offset $startOffset for ${spec.url}",
                        )
                    }
                    true
                }
                HttpURLConnection.HTTP_OK -> {
                    startOffset = 0L
                    false
                }
                HTTP_RANGE_NOT_SATISFIABLE -> {
                    // The resume offset is at/past the end of the body. If the
                    // partial already holds the whole body (and verifies), there
                    // is nothing to stream: return so the caller finalizes it.
                    // Otherwise it can never satisfy a Range request again, so
                    // drop it and fail this attempt; the retry restarts clean.
                    if (partAlreadyComplete(conn, spec, partFile)) return null
                    partFile.delete()
                    ds.removeKeys(listOf(validatorKey(spec)))
                    throw IOException("Range not satisfiable for ${spec.url}; partial discarded")
                }
                else -> throw IOException("Unexpected HTTP $code for ${spec.url}")
            }
        val validator = responseValidator(conn)
        validator?.let { ds.setString(validatorKey(spec), it) }
        // contentLengthLong is the *remaining* bytes; add the resume offset for the total.
        val remaining = conn.contentLengthLong
        val total = if (remaining >= 0) startOffset + remaining else -1L

        // Unknown-size fresh transfers that turn out large on a byte-range server upgrade straight
        // to parallel ranged connections, reusing the already-open stream for chunk 0.
        val acceptsRanges =
            conn
                .getHeaderField("Accept-Ranges")
                ?.contains("bytes", ignoreCase = true) == true
        val canUpgrade = !append && startOffset == 0L && acceptsRanges
        if (canUpgrade && total >= ParallelRangeDownloader.minParallelBytes) {
            if (
                ParallelRangeDownloader.upgradeInitialStreamToParallel(
                    ds = ds,
                    spec = spec,
                    partFile = partFile,
                    totalBytes = total,
                    validator = validator,
                    initialStream = conn.inputStream,
                )
            ) {
                return null
            }
        }

        publishInitialProgress(ds, spec, total, startOffset)

        val digest =
            if (!append && startOffset == 0L && spec.sha256 != null) {
                MessageDigest.getInstance("SHA-256")
            } else {
                null
            }
        val bytesWritten =
            FileOutputStream(partFile, append).use { output ->
                val written =
                    conn.inputStream.use { input ->
                        copyStreamed(input, output, ds, spec, total, startOffset, digest)
                    }
                output.fd.sync()
                written
            }
        if (remaining >= 0 && bytesWritten != remaining) {
            throw IOException(
                "Truncated download for ${spec.url}: received $bytesWritten of $remaining bytes",
            )
        }
        return digest?.digest()?.joinToString("") { "%02x".format(it) }
    } finally {
        conn.disconnect()
    }
}

/**
 * True when a 416'd [partFile] already holds the server's whole body: its
 * length matches the total in the 416's `Content-Range` header
 * (when the server sends one) and it passes the spec's pinned size/SHA-256
 * checks. With neither a server total nor any pin there is no evidence the
 * partial is exactly the body, so this returns false and the caller drops
 * the partial and refetches.
 */
private fun partAlreadyComplete(
    conn: HttpURLConnection,
    spec: DownloadSpec,
    partFile: File,
): Boolean {
    val rangeTotal =
        conn
            .getHeaderField("Content-Range")
            ?.substringAfterLast('/')
            ?.trim()
            ?.toLongOrNull()
    if (rangeTotal != null && partFile.length() != rangeTotal) return false
    if (rangeTotal == null && spec.expectedBytes == null && spec.sha256 == null) return false
    return sizeOk(partFile, spec.expectedBytes) && checksumOk(partFile, spec.sha256)
}

/** Publishes the resume offset as initial progress before streaming starts. */
private suspend fun publishInitialProgress(
    ds: DataStoreUtils,
    spec: DownloadSpec,
    total: Long,
    startOffset: Long,
) {
    if (total > 0) {
        ds.setDouble(
            "progress_${spec.fileName}",
            (startOffset.toDouble() / total).coerceIn(0.0, 1.0),
        )
    }
}

/** Copies [input] to [output], publishing throttled progress/speed to [ds]; returns bytes written. */
private suspend fun copyStreamed(
    input: java.io.InputStream,
    output: FileOutputStream,
    ds: DataStoreUtils,
    spec: DownloadSpec,
    total: Long,
    startOffset: Long,
    digest: MessageDigest? = null,
): Long {
    val tracker = ProgressTracker(ds, spec, total, startOffset)
    val buf = ByteArray(DOWNLOAD_BUFFER_SIZE)
    var written = 0L
    while (true) {
        coroutineContext.ensureActive()
        val n = input.read(buf)
        if (n < 0) break
        output.write(buf, 0, n)
        digest?.update(buf, 0, n)
        written += n
        tracker.advance(n)
    }
    return written
}

/** Throttled progress/speed publisher for one streaming download. */
private class ProgressTracker(
    private val ds: DataStoreUtils,
    private val spec: DownloadSpec,
    private val total: Long,
    startOffset: Long,
) {
    private val samples = ArrayDeque<Pair<Long, Long>>()
    private var soFar = startOffset
    private var lastPublish = 0L

    suspend fun advance(bytes: Int) {
        soFar += bytes
        val now = System.currentTimeMillis()
        if (now - lastPublish < PUBLISH_INTERVAL_MS) return
        lastPublish = now
        publishProgress()
        publishSpeed(now)
    }

    private suspend fun publishProgress() {
        if (total > 0) {
            ds.setDouble(
                "progress_${spec.fileName}",
                (soFar.toDouble() / total).coerceIn(0.0, 1.0),
            )
        }
    }

    // Moving-average speed over the last SPEED_WINDOW_MS so the
    // reading stays stable across bursty reads.
    private suspend fun publishSpeed(now: Long) {
        samples.addLast(now to soFar)
        while (samples.size > 1 && now - samples.first().first > SPEED_WINDOW_MS) {
            samples.removeFirst()
        }
        val (oldestTime, oldestBytes) = samples.first()
        val spanSec = (now - oldestTime) / MILLIS_PER_SECOND
        if (spanSec >= MIN_SPEED_SPAN_SEC) {
            val bits = (soFar - oldestBytes) * BITS_PER_BYTE
            val speedMbps = bits / BYTES_PER_MEGABIT / spanSec
            ds.setDouble("speed_${spec.fileName}", speedMbps.coerceAtLeast(0.0))
        }
    }
}

/** Atomically promotes a verified [partFile] to [finalFile] and marks it done. */
private suspend fun finalizeDownload(
    ds: DataStoreUtils,
    spec: DownloadSpec,
    partFile: File,
    finalFile: File,
) {
    // Prefer direct atomic rename over finalFile (POSIX replaces in place without a
    // window where neither file exists); fall back to copy only across filesystems.
    if (!partFile.renameTo(finalFile)) {
        partFile.copyTo(finalFile, overwrite = true)
        partFile.delete()
    }
    ds.removeKeys(listOf(validatorKey(spec)))
    ds.setDouble("progress_${spec.fileName}", 1.0)
    ds.setDouble("speed_${spec.fileName}", 0.0)
    // The file was hash- (and size-) verified before this rename, so record it:
    // the launch gate trusts this marker instead of rehashing gigabytes.
    markVerified(ds, spec)
}

/**
 * One-time, crash-guarded severing of a legacy `DownloadManager` claim on an
 * already-present file. The file currently on disk was created by
 * `DownloadManager` and still has a tracking row (`dlid_<fileName>`), so the
 * download provider could sweep it one last time. To drop that row without
 * re-downloading the (multi-GB) file, we move the real file aside first so
 * `DownloadManager.remove()` finds nothing to delete, then move it back.
 *
 * This is the only remaining reference to `DownloadManager`; once the id is
 * cleared it never runs again for that file.
 */
private suspend fun migrateLegacyDownload(
    context: Context,
    ds: DataStoreUtils,
    dir: File,
    spec: DownloadSpec,
) {
    val finalFile = safeChildFile(dir, spec.fileName) ?: return
    val migrating = safeChildFile(dir, "${spec.fileName}.migrating") ?: return

    // Crash recovery: a leftover `.migrating` (with no final file) means a prior
    // run renamed away but didn't finish — restore it before doing anything else.
    if (migrating.exists() && !finalFile.exists()) {
        migrating.renameTo(finalFile)
    }

    val dlid = ds.getLong("dlid_${spec.fileName}") ?: 0L
    if (dlid <= 0L) return
    if (!finalFile.exists()) {
        // Nothing to protect; just drop the stale id.
        ds.setLong("dlid_${spec.fileName}", 0L)
        return
    }

    try {
        if (finalFile.renameTo(migrating)) {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            // The tracked path is now empty, so this drops only the DB row.
            dm?.remove(dlid)
            migrating.renameTo(finalFile)
        }
    } catch (e: Exception) {
        // Best effort: ensure the file is restored if anything went wrong.
        Log.status(TAG, "legacy DownloadManager migration failed for ${spec.fileName}", e)
        if (!finalFile.exists() && migrating.exists()) migrating.renameTo(finalFile)
    } finally {
        ds.setLong("dlid_${spec.fileName}", 0L)
    }
}

/**
 * True when [file] matches [expected] SHA-256. A null [expected] passes
 * unconditionally (integrity is opt-in until the mirror publishes checksums).
 */
private fun checksumOk(
    file: File,
    expected: String?,
    checkActive: () -> Unit = {},
): Boolean {
    val exp = expected ?: return true
    if (!file.exists()) return false
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { ins ->
        val buf = ByteArray(1 shl 16)
        while (true) {
            checkActive()
            val n = ins.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
    }
    val actual = md.digest().joinToString("") { "%02x".format(it) }
    return actual.equals(exp, ignoreCase = true)
}

@Composable
fun FileProgressItem(
    label: String,
    progress: Double,
    speedMbps: Double,
    isDone: Boolean,
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress.toFloat(),
        label = "smooth_progress",
    )

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1.0f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (!isDone && progress > 0) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.extraSmall,
                ) {
                    Text(
                        text = stringResource(R.string.mbps, speedMbps.round(1).toString()),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isDone) stringResource(R.string.completed) else stringResource(R.string.downloading),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            Text(
                text = "${(progress * 100).round(1)}%",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(8.dp))

        LinearProgressIndicator(
            progress = { animatedProgress.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            strokeCap = StrokeCap.Round,
            color = if (isDone) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
        )
    }
}
