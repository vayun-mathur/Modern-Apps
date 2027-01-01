package com.vayunmathur.library.downloadservice

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

/** A single remote byte range `[offset, offset + length)` to fetch via HTTP `Range`. */
data class ByteRange(
    val offset: Long,
    val length: Long,
) {
    init {
        require(offset >= 0L) { "offset must be >= 0: $offset" }
        require(length > 0L) { "length must be > 0: $length" }
    }

    val endInclusive: Long get() = offset + length - 1L
}

/**
 * Multi-connection parallel HTTP `Range` downloader.
 *
 * Uses [DEFAULT_PARALLEL_CONNECTIONS] (6) concurrent streams over fixed work-stealing
 * chunks so high-bandwidth WAN links (300 Mbps - 1 Gbps) saturate the pipe instead of
 * stalling behind a single TCP window. Progress is tracked per chunk in a tiny sidecar
 * bitmap (`<file>.part.chunks`) so interrupted transfers resume cleanly across process
 * restarts without re-downloading completed chunks.
 */
object ParallelRangeDownloader {
    private const val TAG = "ParallelRangeDownloader"

    /** Concurrent HTTP Range connections per large transfer (in the 4-8 sweet spot). */
    const val DEFAULT_PARALLEL_CONNECTIONS = 6

    /** Minimum file size before splitting across parallel connections (16 MiB). */
    internal var minParallelBytes: Long = 16L * 1024L * 1024L

    /** Work-stealing chunk size (4 MiB). */
    internal var chunkSizeBytes: Long = 4L * 1024L * 1024L

    /** Active concurrency (overridable in tests). */
    internal var parallelConnections: Int = DEFAULT_PARALLEL_CONNECTIONS

    private const val BITMAP_MAGIC = 0x4D41434B // "MACK"
    private const val HTTP_OK_MIN = 200
    private const val HTTP_OK_MAX = 299
    private const val BYTE_SHIFT = 3
    private const val BIT_MASK = 7
    private const val MAX_VALIDATOR_BYTES = 4096
    private const val MAX_CHUNK_COUNT = 1_000_000
    private const val MAX_IN_MEMORY_RANGE_BYTES = 256L * 1024L * 1024L
    private const val CONNECT_TIMEOUT_MS = 30_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val IO_BUF_BYTES = 1 shl 16
    private const val MAX_RANGE_RETRIES = 4
    private const val RANGE_RETRY_DELAY_MS = 1_500L
    private const val PROGRESS_INTERVAL_MS = 500L
    private const val SPEED_WINDOW_MS = 4_000L
    private const val MIN_SPEED_SPAN_SEC = 0.5
    private const val BITS_PER_BYTE = 8.0
    private const val BITS_PER_MEGABIT = 1_000_000.0

    /** Thrown when the remote asset's strong validator changed mid-resume. */
    internal class ValidatorChangedException(
        message: String,
    ) : IOException(message)

    /** Sidecar bitmap file tracking completed chunks for [partFile]. */
    internal fun bitmapFile(partFile: File): File = File(partFile.parentFile, "${partFile.name}.chunks")

    /**
     * Fetches arbitrary [ranges] from [url] using up to [concurrency] parallel HTTP `Range`
     * connections. [onRange] receives `(index, range, bytes)` on a background thread as each
     * range finishes (order is unspecified); [onProgress] reports `(bytesDone, totalBytes, speedMbps)`.
     *
     * Returns the strong validator (`ETag` or `Last-Modified`) observed from the server, if any.
     */
    @Suppress("LongMethod", "CyclomaticComplexMethod")
    suspend fun fetchRanges(
        url: String,
        ranges: List<ByteRange>,
        validator: String? = null,
        concurrency: Int = parallelConnections,
        onProgress: (suspend (bytesDone: Long, totalBytes: Long, speedMbps: Double) -> Unit)? = null,
        onRange: suspend (index: Int, range: ByteRange, data: ByteArray) -> Unit,
    ): String? =
        withContext(Dispatchers.IO) {
            if (ranges.isEmpty()) return@withContext validator
            val totalBytes = ranges.sumOf { it.length }
            val completedBytes = AtomicLong(0L)
            val queue = ConcurrentLinkedQueue<Pair<Int, ByteRange>>()
            ranges.forEachIndexed { idx, r -> queue.add(idx to r) }
            val observedValidator = AtomicReference(validator)
            val speedMeter = AtomicSpeedMeter(totalBytes, onProgress)

            val workerCount = concurrency.coerceIn(1, ranges.size)
            coroutineScope {
                (0 until workerCount)
                    .map {
                        async(Dispatchers.IO) {
                            while (true) {
                                coroutineContext.ensureActive()
                                val work = queue.poll() ?: break
                                val (idx, range) = work
                                val data =
                                    fetchSingleRangeWithRetry(
                                        url = url,
                                        range = range,
                                        expectedValidator = observedValidator.get(),
                                        onValidator = { v -> observedValidator.compareAndSet(null, v) },
                                        onBytes = { n ->
                                            val done = completedBytes.addAndGet(n.toLong())
                                            speedMeter.report(done)
                                        },
                                    )
                                onRange(idx, range, data)
                            }
                        }
                    }.awaitAll()
            }
            onProgress?.invoke(totalBytes, totalBytes, 0.0)
            observedValidator.get()
        }

    /**
     * Downloads a single large file at [spec.url] into [partFile] using parallel HTTP `Range`
     * requests when the file is large enough and the server supports byte ranges.
     *
     * Returns `true` if parallel download handled the transfer to completion, or `false` if the
     * caller should fall back to single-stream download (small file, unknown length, or server
     * does not advertise byte ranges).
     */
    @Suppress("LongMethod", "CyclomaticComplexMethod")
    internal suspend fun tryParallelDownload(
        ds: DataStoreUtils,
        spec: DownloadSpec,
        partFile: File,
    ): Boolean {
        val bmpFile = bitmapFile(partFile)
        val existingBmp = readBitmap(bmpFile)

        // Only issue a proactive HEAD probe when we already have a parallel chunk bitmap from an
        // earlier run OR the spec declares a size large enough for parallel chunking. Unknown-size
        // fresh files upgrade inside streamToPart once the GET response headers arrive, avoiding
        // any extra HTTP round trip on small files or servers that reject HEAD.
        val knownBytes = spec.expectedBytes
        if (existingBmp == null && (knownBytes == null || knownBytes < minParallelBytes)) {
            return false
        }
        // If there's an existing single-stream `.part` with no chunk bitmap, let single-stream
        // resume it rather than discarding already-downloaded bytes.
        if (existingBmp == null && partFile.exists() && partFile.length() > 0L) {
            return false
        }

        val probe = probeRemote(spec.url) ?: return false
        if (!probe.acceptsRanges || probe.totalBytes < minParallelBytes) {
            return false
        }
        return runParallelChunks(
            ds = ds,
            spec = spec,
            partFile = partFile,
            totalBytes = probe.totalBytes,
            validator = probe.validator,
            existingBmp = existingBmp,
            initialChunk0Stream = null,
        )
    }

    /**
     * Upgrades an already-open `200 OK` GET stream into a parallel ranged download when the
     * server advertised `Accept-Ranges: bytes` and `totalBytes >= minParallelBytes`.
     *
     * The already-open [initialStream] writes chunk 0 (`[0, chunkSize)`) so zero bytes or round
     * trips are wasted, while `parallelConnections - 1` workers immediately fetch chunks `1..N-1`
     * in parallel; once chunk 0 completes, that worker joins the work-stealing queue too.
     */
    internal suspend fun upgradeInitialStreamToParallel(
        ds: DataStoreUtils,
        spec: DownloadSpec,
        partFile: File,
        totalBytes: Long,
        validator: String?,
        initialStream: InputStream,
    ): Boolean {
        if (totalBytes < minParallelBytes) return false
        val chunkSize = chunkSizeBytes.coerceAtLeast(1L)
        if ((totalBytes + chunkSize - 1L) / chunkSize <= 1L) return false
        return runParallelChunks(
            ds = ds,
            spec = spec,
            partFile = partFile,
            totalBytes = totalBytes,
            validator = validator,
            existingBmp = null,
            initialChunk0Stream = initialStream,
        )
    }

    @Suppress("LongMethod", "CyclomaticComplexMethod", "LongParameterList")
    private suspend fun runParallelChunks(
        ds: DataStoreUtils,
        spec: DownloadSpec,
        partFile: File,
        totalBytes: Long,
        validator: String?,
        existingBmp: ChunkBitmap?,
        initialChunk0Stream: InputStream?,
    ): Boolean {
        val bmpFile = bitmapFile(partFile)
        val chunkSize = chunkSizeBytes.coerceAtLeast(1L)
        val chunkCountLong = (totalBytes + chunkSize - 1L) / chunkSize
        if (chunkCountLong <= 1L || chunkCountLong > MAX_CHUNK_COUNT) return false
        val chunkCount = chunkCountLong.toInt()

        val bitmap =
            existingBmp?.takeIf {
                canReuseBitmap(it, totalBytes, chunkSize, chunkCount, validator, partFile)
            } ?: run {
                partFile.parentFile?.mkdirs()
                RandomAccessFile(partFile, "rw").use { raf -> raf.setLength(totalBytes) }
                val bitBytes = ((chunkCount - 1) ushr BYTE_SHIFT) + 1
                ChunkBitmap(totalBytes, chunkSize, chunkCount, validator, ByteArray(bitBytes)).also {
                    writeBitmap(bmpFile, it)
                }
            }

        val pending = ConcurrentLinkedQueue<Int>()
        var alreadyDone = 0L
        val firstQueued = if (initialChunk0Stream != null) 1 else 0
        for (i in firstQueued until chunkCount) {
            val len = chunkLength(i, totalBytes, chunkSize)
            if (bitmap.isDone(i)) {
                alreadyDone += len
            } else {
                pending.add(i)
            }
        }
        if (pending.isEmpty() && initialChunk0Stream == null) {
            bmpFile.delete()
            return true
        }

        val doneBytes = AtomicLong(alreadyDone)
        val bitmapLock = Any()
        val speedMeter =
            AtomicSpeedMeter(totalBytes) { bytes, total, mbps ->
                ds.setDouble("progress_${spec.fileName}", (bytes.toDouble() / total).coerceIn(0.0, 1.0))
                ds.setDouble("speed_${spec.fileName}", mbps.coerceAtLeast(0.0))
            }
        ds.setDouble("progress_${spec.fileName}", (alreadyDone.toDouble() / totalBytes).coerceIn(0.0, 1.0))

        val totalWorkItems = pending.size + if (initialChunk0Stream != null) 1 else 0
        val workerCount = parallelConnections.coerceIn(1, totalWorkItems)
        try {
            RandomAccessFile(partFile, "rw").use { raf ->
                val channel = raf.channel
                coroutineScope {
                    (0 until workerCount)
                        .map { workerIdx ->
                            async(Dispatchers.IO) {
                                if (workerIdx == 0 && initialChunk0Stream != null) {
                                    val len0 = chunkLength(0, totalBytes, chunkSize)
                                    val ok =
                                        copyInitialChunk0(
                                            input = initialChunk0Stream,
                                            length = len0,
                                            channel = channel,
                                            onBytes = { n ->
                                                val nowDone = doneBytes.addAndGet(n.toLong())
                                                speedMeter.report(nowDone)
                                            },
                                        )
                                    if (ok) {
                                        synchronized(bitmapLock) {
                                            bitmap.markDone(0)
                                            writeBitmap(bmpFile, bitmap)
                                        }
                                    } else {
                                        pending.add(0)
                                    }
                                }
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val chunkIdx = pending.poll() ?: break
                                    val offset = chunkIdx.toLong() * chunkSize
                                    val len = chunkLength(chunkIdx, totalBytes, chunkSize)
                                    val range = ByteRange(offset, len)
                                    streamRangeToChannel(
                                        url = spec.url,
                                        range = range,
                                        expectedValidator = bitmap.validator,
                                        channel = channel,
                                        onBytes = { n ->
                                            val nowDone = doneBytes.addAndGet(n.toLong())
                                            speedMeter.report(nowDone)
                                        },
                                    )
                                    synchronized(bitmapLock) {
                                        bitmap.markDone(chunkIdx)
                                        writeBitmap(bmpFile, bitmap)
                                    }
                                }
                            }
                        }.awaitAll()
                }
                raf.fd.sync()
            }
        } catch (e: ValidatorChangedException) {
            Log.status(TAG, "remote asset changed during parallel download of ${spec.fileName}; restarting")
            partFile.delete()
            bmpFile.delete()
            throw e
        }

        bmpFile.delete()
        return true
    }

    private suspend fun copyInitialChunk0(
        input: InputStream,
        length: Long,
        channel: FileChannel,
        onBytes: suspend (Int) -> Unit,
    ): Boolean {
        var reported = 0
        return try {
            val buf = ByteArray(IO_BUF_BYTES)
            var pos = 0L
            while (pos < length) {
                coroutineContext.ensureActive()
                val want = minOf(buf.size.toLong(), length - pos).toInt()
                val n = input.read(buf, 0, want)
                if (n < 0) break
                writeFully(channel, buf, n, pos)
                pos += n
                reported += n
                onBytes(n)
            }
            pos == length
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.status(TAG, "initial chunk 0 stream interrupted; re-queueing", e)
            if (reported > 0) onBytes(-reported)
            false
        } finally {
            runCatching { input.close() }
        }
    }

    /**
     * Stream a single remote byte range directly into [channel] at `[range.offset, range.offset + range.length)`,
     * retrying transient I/O errors up to [MAX_RANGE_RETRIES] times.
     */
    @Suppress("CyclomaticComplexMethod", "ThrowsCount")
    private suspend fun streamRangeToChannel(
        url: String,
        range: ByteRange,
        expectedValidator: String?,
        channel: FileChannel,
        onBytes: suspend (Int) -> Unit,
    ) {
        var lastError: IOException? = null
        repeat(MAX_RANGE_RETRIES) { attempt ->
            var reportedThisAttempt = 0
            try {
                val conn = openRangeConnection(url, range, expectedValidator)
                try {
                    conn.connect()
                    verifyRangeResponse(conn, url, range, expectedValidator)
                    val buf = ByteArray(IO_BUF_BYTES)
                    var pos = range.offset
                    var written = 0L
                    conn.inputStream.use { input ->
                        while (written < range.length) {
                            coroutineContext.ensureActive()
                            val want = minOf(buf.size.toLong(), range.length - written).toInt()
                            val n = input.read(buf, 0, want)
                            if (n < 0) break
                            writeFully(channel, buf, n, pos)
                            pos += n
                            written += n
                            reportedThisAttempt += n
                            onBytes(n)
                        }
                    }
                    if (written != range.length) {
                        throw IOException("Short range read: $written of ${range.length} bytes at ${range.offset}")
                    }
                    return
                } finally {
                    conn.disconnect()
                }
            } catch (e: ValidatorChangedException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (reportedThisAttempt > 0) onBytes(-reportedThisAttempt)
                lastError = e
                if (attempt < MAX_RANGE_RETRIES - 1) delay(RANGE_RETRY_DELAY_MS * (attempt + 1))
            }
        }
        throw lastError ?: IOException("Range fetch failed for $url at ${range.offset}")
    }

    /** Fetch one remote range into memory with retries. */
    @Suppress("CyclomaticComplexMethod", "ThrowsCount")
    private suspend fun fetchSingleRangeWithRetry(
        url: String,
        range: ByteRange,
        expectedValidator: String?,
        onValidator: (String) -> Unit,
        onBytes: suspend (Int) -> Unit,
    ): ByteArray {
        if (range.length > MAX_IN_MEMORY_RANGE_BYTES) {
            throw IOException("Range too large for in-memory fetch: ${range.length} bytes")
        }
        var lastError: IOException? = null
        repeat(MAX_RANGE_RETRIES) { attempt ->
            var reported = 0
            try {
                val conn = openRangeConnection(url, range, expectedValidator)
                try {
                    conn.connect()
                    verifyRangeResponse(conn, url, range, expectedValidator)
                    extractStrongValidator(conn)?.let(onValidator)
                    val out = ByteArray(range.length.toInt())
                    var got = 0
                    conn.inputStream.use { input ->
                        while (got < out.size) {
                            coroutineContext.ensureActive()
                            val n = input.read(out, got, minOf(IO_BUF_BYTES, out.size - got))
                            if (n < 0) break
                            got += n
                            reported += n
                            onBytes(n)
                        }
                    }
                    if (got != out.size) {
                        throw IOException("Short range read: $got of ${out.size} bytes at ${range.offset}")
                    }
                    return out
                } finally {
                    conn.disconnect()
                }
            } catch (e: ValidatorChangedException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (reported > 0) onBytes(-reported)
                lastError = e
                if (attempt < MAX_RANGE_RETRIES - 1) delay(RANGE_RETRY_DELAY_MS * (attempt + 1))
            }
        }
        throw lastError ?: IOException("Range fetch failed for $url at ${range.offset}")
    }

    @Suppress("ThrowsCount")
    private fun verifyRangeResponse(
        conn: HttpURLConnection,
        url: String,
        range: ByteRange,
        expectedValidator: String?,
    ) {
        val code = conn.responseCode
        if (code == HttpURLConnection.HTTP_OK && !expectedValidator.isNullOrEmpty()) {
            throw ValidatorChangedException("If-Range rejected with HTTP 200 for $url")
        }
        if (code != HttpURLConnection.HTTP_PARTIAL) {
            throw IOException(
                "Expected HTTP 206 for range ${range.offset}-${range.endInclusive}, got $code",
            )
        }
        val actualStart = parseContentRangeStart(conn.getHeaderField("Content-Range"))
        if (actualStart != null && actualStart != range.offset) {
            throw IOException("Content-Range start $actualStart != ${range.offset}")
        }
    }

    @Suppress("LongParameterList")
    private fun canReuseBitmap(
        existingBmp: ChunkBitmap?,
        totalBytes: Long,
        chunkSize: Long,
        chunkCount: Int,
        validator: String?,
        partFile: File,
    ): Boolean {
        if (existingBmp == null) return false
        val shapeMatches =
            existingBmp.totalBytes == totalBytes &&
                existingBmp.chunkSize == chunkSize &&
                existingBmp.chunkCount == chunkCount
        val validatorMatches =
            existingBmp.validator == null ||
                validator == null ||
                existingBmp.validator == validator
        return shapeMatches && validatorMatches && partFile.exists() && partFile.length() == totalBytes
    }

    private fun openRangeConnection(
        url: String,
        range: ByteRange,
        expectedValidator: String?,
    ): HttpURLConnection {
        val conn =
            URL(url).openConnection() as? HttpURLConnection
                ?: throw IOException("Unsupported URL scheme: $url")
        return conn.apply {
            DownloadTls.applyTo(this)
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Range", "bytes=${range.offset}-${range.endInclusive}")
            if (!expectedValidator.isNullOrEmpty()) {
                setRequestProperty("If-Range", expectedValidator)
            }
        }
    }

    private data class RemoteProbe(
        val totalBytes: Long,
        val acceptsRanges: Boolean,
        val validator: String?,
    )

    /**
     * Lightweight `HEAD` probe to discover `Content-Length`, `Accept-Ranges: bytes`, and strong
     * validator. Returns null if the server refuses `HEAD` or does not report a valid length.
     */
    private fun probeRemote(url: String): RemoteProbe? {
        val rawConn =
            try {
                URL(url).openConnection() as? HttpURLConnection ?: return null
            } catch (e: IOException) {
                Log.status(TAG, "HEAD probe URL invalid", e)
                return null
            }
        val conn =
            rawConn.apply {
                DownloadTls.applyTo(this)
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "HEAD"
            }
        return try {
            conn.connect()
            if (conn.responseCode !in HTTP_OK_MIN..HTTP_OK_MAX) return null
            val len = conn.contentLengthLong
            if (len <= 0L) return null
            val acceptRanges = conn.getHeaderField("Accept-Ranges")
            val supportsRanges = acceptRanges != null && acceptRanges.contains("bytes", ignoreCase = true)
            RemoteProbe(len, supportsRanges, extractStrongValidator(conn))
        } catch (e: IOException) {
            Log.status(TAG, "HEAD probe failed; falling back to single-stream", e)
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun extractStrongValidator(conn: HttpURLConnection): String? {
        val etag = conn.getHeaderField("ETag")?.trim()
        if (!etag.isNullOrEmpty() && !etag.startsWith("W/", ignoreCase = true)) return etag
        return conn.getHeaderField("Last-Modified")?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun writeFully(
        channel: FileChannel,
        buf: ByteArray,
        len: Int,
        filePos: Long,
    ) {
        val bb = ByteBuffer.wrap(buf, 0, len)
        var pos = filePos
        while (bb.hasRemaining()) {
            val n = channel.write(bb, pos)
            if (n <= 0) throw IOException("FileChannel.write returned $n at $pos")
            pos += n
        }
    }

    private fun chunkLength(
        index: Int,
        totalBytes: Long,
        chunkSize: Long,
    ): Long {
        val start = index.toLong() * chunkSize
        return minOf(chunkSize, totalBytes - start)
    }

    internal class ChunkBitmap(
        val totalBytes: Long,
        val chunkSize: Long,
        val chunkCount: Int,
        val validator: String?,
        private val bits: ByteArray,
    ) {
        fun isDone(index: Int): Boolean = (bits[index ushr BYTE_SHIFT].toInt() and (1 shl (index and BIT_MASK))) != 0

        fun markDone(index: Int) {
            bits[index ushr BYTE_SHIFT] =
                (bits[index ushr BYTE_SHIFT].toInt() or (1 shl (index and BIT_MASK))).toByte()
        }

        fun rawBits(): ByteArray = bits
    }

    private fun writeBitmap(
        file: File,
        bmp: ChunkBitmap,
    ) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        val valBytes = bmp.validator?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        DataOutputStream(tmp.outputStream().buffered()).use { out ->
            out.writeInt(BITMAP_MAGIC)
            out.writeLong(bmp.totalBytes)
            out.writeLong(bmp.chunkSize)
            out.writeInt(bmp.chunkCount)
            out.writeInt(valBytes.size)
            out.write(valBytes)
            out.write(bmp.rawBits())
            out.flush()
        }
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    private fun readBitmap(file: File): ChunkBitmap? {
        if (!file.isFile) return null
        return runCatching {
            DataInputStream(file.inputStream().buffered()).use { inp ->
                if (inp.readInt() != BITMAP_MAGIC) return null
                val total = inp.readLong()
                val chunkSize = inp.readLong()
                val chunkCount = inp.readInt()
                val valLen = inp.readInt()
                val validHeader = total > 0L && chunkSize > 0L && chunkCount in 1..MAX_CHUNK_COUNT
                val validValidator = valLen in 0..MAX_VALIDATOR_BYTES
                if (!validHeader || !validValidator) {
                    return null
                }
                val valBytes = ByteArray(valLen)
                inp.readFully(valBytes)
                val bits = ByteArray(((chunkCount - 1) ushr BYTE_SHIFT) + 1)
                inp.readFully(bits)
                ChunkBitmap(
                    totalBytes = total,
                    chunkSize = chunkSize,
                    chunkCount = chunkCount,
                    validator = if (valLen == 0) null else String(valBytes, Charsets.UTF_8),
                    bits = bits,
                )
            }
        }.getOrNull()
    }

    /** Thread-safe throttled moving-window speed and progress reporter. */
    private class AtomicSpeedMeter(
        private val totalBytes: Long,
        private val onProgress: (suspend (bytesDone: Long, totalBytes: Long, speedMbps: Double) -> Unit)?,
    ) {
        private val lock = Any()
        private val samples = ArrayDeque<Pair<Long, Long>>()
        private var lastPublishMs = 0L

        suspend fun report(bytesDone: Long) {
            val cb = onProgress ?: return
            val clamped = bytesDone.coerceIn(0L, totalBytes)
            val now = System.currentTimeMillis()
            val mbps: Double? =
                synchronized(lock) {
                    if (now - lastPublishMs < PROGRESS_INTERVAL_MS) return
                    lastPublishMs = now
                    samples.addLast(now to clamped)
                    while (samples.size > 1 && now - samples.first().first > SPEED_WINDOW_MS) {
                        samples.removeFirst()
                    }
                    val (oldT, oldB) = samples.first()
                    val spanSec = (now - oldT) / 1_000.0
                    if (spanSec >= MIN_SPEED_SPAN_SEC) {
                        ((clamped - oldB).coerceAtLeast(0L) * BITS_PER_BYTE) / BITS_PER_MEGABIT / spanSec
                    } else {
                        0.0
                    }
                }
            if (mbps != null) {
                cb(clamped, totalBytes, mbps)
            }
        }
    }
}
