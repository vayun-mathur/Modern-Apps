package com.vayunmathur.library.network

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Thrown when the peer resets a single HTTP/2 stream with `RST_STREAM`. */
internal class Http2StreamResetException(
    val streamId: Int,
    val errorCode: Int,
) : IOException("HTTP/2 stream $streamId reset by peer (errorCode=$errorCode)")

/**
 * Thrown when the peer sends `GOAWAY` with `lastStreamId < streamId`, guaranteeing this stream
 * was never processed by the server and is safe to retry on a fresh connection.
 */
internal class Http2GoAwayException(
    val lastStreamId: Int,
    val errorCode: Int,
) : IOException("HTTP/2 connection draining (GOAWAY lastStreamId=$lastStreamId, errorCode=$errorCode)")

/** Decoded HTTP/2 response head (`:status` + regular response headers). */
internal class Http2ResponseHead(
    val status: Int,
    val headers: Map<String, List<String>>,
)

/**
 * Per-stream state for one multiplexed HTTP/2 request/response exchange on an [Http2Connection].
 *
 * The connection's reader thread delivers response headers, `DATA` chunks, `END_STREAM`, and
 * reset/GOAWAY errors into this object; the caller thread awaits headers and reads the body
 * incrementally via [inputStream], triggering stream-level `WINDOW_UPDATE` frames as bytes are
 * consumed.
 */
internal class Http2Stream(
    val id: Int,
    initialSendWindow: Long,
    private val readTimeoutMs: Long,
    private val deadlineNanos: Long?,
    private val onSendWindowUpdate: (streamId: Int, increment: Int) -> Unit,
    private val onCancel: (streamId: Int) -> Unit,
    private val onFinished: (streamId: Int) -> Unit,
) : Closeable {
    private val lock = ReentrantLock()
    private val stateChanged = lock.newCondition()

    /** Peer receive window for request DATA sent on this stream; guarded by connection flowLock. */
    var sendWindow: Long = initialSendWindow

    private var responseHead: Http2ResponseHead? = null
    private val responseTrailers = LinkedHashMap<String, MutableList<String>>()
    private val chunks = ArrayDeque<ByteArray>()
    private var currentChunk: ByteArray? = null
    private var currentOffset: Int = 0
    private var unackedRecvBytes: Int = 0
    private var remoteClosed: Boolean = false
    private var localCancelled: Boolean = false
    private var failure: IOException? = null
    private var finishedNotified: Boolean = false

    val isFailed: Boolean
        get() = lock.withLock { failure != null || localCancelled }

    val failureCause: IOException?
        get() = lock.withLock { failure }

    /** Live response body stream; closing it cancels the HTTP/2 stream if still open. */
    val inputStream: InputStream =
        object : InputStream() {
            private val singleByte = ByteArray(1)

            override fun read(): Int {
                val n = read(singleByte, 0, 1)
                return if (n < 0) -1 else singleByte[0].toInt() and BYTE_MASK
            }

            override fun read(
                b: ByteArray,
                off: Int,
                len: Int,
            ): Int = readBodyChunk(b, off, len)

            override fun close() {
                this@Http2Stream.close()
            }
        }

    /** Delivers decoded response headers (or trailers) from the connection reader thread. */
    fun onHeaders(
        headers: List<HpackHeader>,
        endStream: Boolean,
    ) {
        var notifyFinish = false
        lock.withLock {
            if (responseHead == null) {
                val parsed = parseResponseHead(headers)
                if (parsed != null) {
                    responseHead = parsed
                }
            } else {
                for (h in headers) {
                    if (!h.name.startsWith(":")) {
                        responseTrailers.getOrPut(h.name) { mutableListOf() }.add(h.value)
                    }
                }
            }
            if (endStream) {
                remoteClosed = true
                notifyFinish = markFinishedLocked()
            }
            stateChanged.signalAll()
        }
        if (notifyFinish) onFinished(id)
    }

    /** Returns an immutable snapshot of any HTTP/2 trailing `HEADERS` received on this stream. */
    fun trailersSnapshot(): Map<String, List<String>> =
        lock.withLock {
            if (responseTrailers.isEmpty()) {
                emptyMap()
            } else {
                responseTrailers.mapValues { (_, values) -> values.toList() }
            }
        }

    /** Delivers one `DATA` frame slice from the connection reader thread. */
    fun onData(
        data: ByteArray,
        offset: Int,
        length: Int,
        wireFrameLength: Int,
        endStream: Boolean,
    ) {
        var windowDelta = 0
        var notifyFinish = false
        lock.withLock {
            if (!localCancelled && failure == null && length > 0) {
                chunks.addLast(data.copyOfRange(offset, offset + length))
            }
            val padBytes = wireFrameLength - length
            if (padBytes > 0) {
                unackedRecvBytes += padBytes
            }
            if (localCancelled && length > 0) {
                unackedRecvBytes += length
            }
            if (endStream) {
                remoteClosed = true
                notifyFinish = markFinishedLocked()
            } else if (unackedRecvBytes >= STREAM_WINDOW_UPDATE_THRESHOLD) {
                windowDelta = unackedRecvBytes
                unackedRecvBytes = 0
            }
            stateChanged.signalAll()
        }
        if (windowDelta > 0) onSendWindowUpdate(id, windowDelta)
        if (notifyFinish) onFinished(id)
    }

    /** Fails this stream (due to `RST_STREAM`, `GOAWAY`, or connection drop). */
    fun fail(cause: IOException) {
        var notifyFinish = false
        lock.withLock {
            if (failure == null) failure = cause
            remoteClosed = true
            notifyFinish = markFinishedLocked()
            stateChanged.signalAll()
        }
        if (notifyFinish) onFinished(id)
    }

    /** Blocks until the final response headers arrive, or throws on timeout / reset / IO error. */
    fun awaitHeaders(): Http2ResponseHead {
        val waitDeadline = computeWaitDeadlineNanos()
        lock.withLock {
            while (responseHead == null) {
                failure?.let { throw it }
                if (remoteClosed) streamError("HTTP/2 stream $id closed before response headers")
                val remaining = waitDeadline - System.nanoTime()
                if (remaining <= 0L) {
                    throw handleHeaderTimeoutLocked()
                }
                awaitNanosOrInterrupt(remaining)
            }
            return responseHead ?: streamError("Missing HTTP/2 response headers on stream $id")
        }
    }

    private fun handleHeaderTimeoutLocked(): SocketTimeoutException {
        val timeout = SocketTimeoutException("Timed out waiting for HTTP/2 headers on stream $id")
        localCancelled = true
        failure = timeout
        val notify = markFinishedLocked()
        lock.unlock()
        try {
            onCancel(id)
            if (notify) onFinished(id)
        } finally {
            lock.lock()
        }
        return timeout
    }

    private fun streamError(message: String): Nothing = throw IOException(message)

    override fun close() {
        var shouldCancel = false
        var notifyFinish = false
        lock.withLock {
            if (!localCancelled) {
                localCancelled = true
                if (!remoteClosed && failure == null) {
                    shouldCancel = true
                }
                chunks.clear()
                currentChunk = null
                notifyFinish = markFinishedLocked()
                stateChanged.signalAll()
            }
        }
        if (shouldCancel) onCancel(id)
        if (notifyFinish) onFinished(id)
    }

    private fun readBodyChunk(
        dest: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        if (len == 0) return 0
        val waitDeadline = computeWaitDeadlineNanos()
        var copied = 0
        var windowDelta = 0

        lock.withLock {
            while (currentChunk == null && chunks.isEmpty()) {
                failure?.let { throw it }
                if (remoteClosed || localCancelled) return -1
                val remaining = waitDeadline - System.nanoTime()
                if (remaining <= 0L) {
                    throw handleReadTimeoutLocked()
                }
                awaitNanosOrInterrupt(remaining)
            }

            val chunk = currentChunk ?: chunks.removeFirst()
            val available = chunk.size - currentOffset
            copied = minOf(len, available)
            System.arraycopy(chunk, currentOffset, dest, off, copied)
            currentOffset += copied
            if (currentOffset >= chunk.size) {
                currentChunk = null
                currentOffset = 0
            } else {
                currentChunk = chunk
            }

            if (!remoteClosed) {
                unackedRecvBytes += copied
                if (unackedRecvBytes >= STREAM_WINDOW_UPDATE_THRESHOLD) {
                    windowDelta = unackedRecvBytes
                    unackedRecvBytes = 0
                }
            }
        }

        if (windowDelta > 0) onSendWindowUpdate(id, windowDelta)
        return copied
    }

    private fun handleReadTimeoutLocked(): SocketTimeoutException {
        val timeout = SocketTimeoutException("Timed out reading HTTP/2 body on stream $id")
        localCancelled = true
        failure = timeout
        val notify = markFinishedLocked()
        lock.unlock()
        try {
            onCancel(id)
            if (notify) onFinished(id)
        } finally {
            lock.lock()
        }
        return timeout
    }

    private fun computeWaitDeadlineNanos(): Long {
        val readDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(readTimeoutMs)
        val callDeadline = deadlineNanos ?: return readDeadline
        return minOf(readDeadline, callDeadline)
    }

    private fun awaitNanosOrInterrupt(nanos: Long) {
        try {
            stateChanged.awaitNanos(nanos)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Interrupted waiting on HTTP/2 stream $id", e)
        }
    }

    private fun markFinishedLocked(): Boolean {
        if (finishedNotified) return false
        finishedNotified = true
        return true
    }

    private fun parseResponseHead(headers: List<HpackHeader>): Http2ResponseHead? {
        var status = -1
        val map = LinkedHashMap<String, MutableList<String>>()
        for (h in headers) {
            if (h.name == ":status") {
                status = h.value.toIntOrNull() ?: throw IOException("Invalid HTTP/2 :status '${h.value}'")
            } else if (!h.name.startsWith(":")) {
                map.getOrPut(h.name) { mutableListOf() }.add(h.value)
            }
        }
        if (status < 0) throw IOException("Missing HTTP/2 :status pseudo-header")
        // Ignore 1xx informational responses (e.g. 100 Continue, 103 Early Hints) and await final headers.
        if (status in INFO_STATUS_MIN..INFO_STATUS_MAX) return null
        return Http2ResponseHead(status, map)
    }

    companion object {
        private const val BYTE_MASK = 0xFF
        private const val INFO_STATUS_MIN = 100
        private const val INFO_STATUS_MAX = 199
        private const val STREAM_WINDOW_UPDATE_THRESHOLD = 32 * 1024
    }
}
