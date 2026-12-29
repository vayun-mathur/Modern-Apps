package com.vayunmathur.library.network

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import javax.net.ssl.SSLSocket
import kotlin.concurrent.withLock

/**
 * One multiplexed RFC 9113 HTTP/2 connection over a single ALPN-negotiated TLS [SSLSocket].
 *
 * Runs a dedicated daemon reader thread that dispatches incoming frames (`SETTINGS`, `HEADERS` +
 * `CONTINUATION`, `DATA`, `PING`, `WINDOW_UPDATE`, `RST_STREAM`, `GOAWAY`) to per-stream
 * [Http2Stream] receivers, while concurrent callers multiplex requests through a synchronized
 * frame writer with flow-controlled `DATA` chunking.
 */
internal class Http2Connection(
    val host: String,
    val port: Int,
    private val socket: SSLSocket,
    private val idleTimeoutMs: Long,
    private val onClosed: (Http2Connection) -> Unit,
) : Closeable {
    private val input = BufferedInputStream(socket.getInputStream(), IO_BUFFER_BYTES)
    private val output = BufferedOutputStream(socket.getOutputStream(), IO_BUFFER_BYTES)

    private val writeLock = Any()
    private val flowLock = ReentrantLock()
    private val flowChanged = flowLock.newCondition()

    private val hpackEncoder = HpackEncoder(HpackDynamicTable.DEFAULT_TABLE_SIZE)
    private val hpackDecoder = HpackDecoder(LOCAL_HEADER_TABLE_SIZE)
    private val streams = ConcurrentHashMap<Int, Http2Stream>()

    /** Next client stream ID (always odd: 1, 3, 5, ...); guarded by [writeLock]. */
    private var nextStreamId: Int = 1

    /** Peer settings (RFC 9113 defaults until peer SETTINGS arrives). */
    @Volatile
    private var peerMaxConcurrentStreams: Int = DEFAULT_MAX_CONCURRENT_STREAMS

    @Volatile
    private var peerMaxFrameSize: Int = Http2Frame.DEFAULT_MAX_FRAME_SIZE

    /** Guarded by [flowLock]. */
    private var peerInitialWindowSize: Int = Http2Frame.DEFAULT_INITIAL_WINDOW_SIZE
    private var connSendWindow: Long = Http2Frame.DEFAULT_INITIAL_WINDOW_SIZE.toLong()
    private var unackedConnRecvBytes: Int = 0

    @Volatile
    var isDraining: Boolean = false
        private set

    @Volatile
    var isClosed: Boolean = false
        private set

    @Volatile
    var lastActivityNanos: Long = System.nanoTime()
        private set

    val activeStreamCount: Int get() = streams.size

    init {
        socket.soTimeout = idleTimeoutMs.coerceIn(MIN_IDLE_POLL_MS, MAX_IDLE_POLL_MS).toInt()
        sendClientPrefaceAndInitialSettings()
        Thread({ readLoop() }, "h2-reader-$host:$port").apply {
            isDaemon = true
            start()
        }
    }

    /** True if this connection can accept another concurrent stream right now. */
    fun canAcceptStream(): Boolean {
        if (isClosed || isDraining) return false
        return streams.size < peerMaxConcurrentStreams
    }

    /**
     * Opens a new multiplexed HTTP/2 stream, writes request `HEADERS` (and `DATA` chunks if
     * [bodyBytes] is non-empty), and returns the [Http2Stream] ready for [Http2Stream.awaitHeaders].
     */
    fun startStream(
        requestHeaders: List<HpackHeader>,
        bodyBytes: ByteArray?,
        readTimeoutMs: Long,
        deadlineNanos: Long?,
    ): Http2Stream {
        val hasBody = bodyBytes != null && bodyBytes.isNotEmpty()
        val stream = allocateAndSendHeaders(requestHeaders, hasBody, readTimeoutMs, deadlineNanos)
        if (hasBody) {
            try {
                writeRequestBody(stream, bodyBytes, readTimeoutMs, deadlineNanos)
            } catch (e: IOException) {
                stream.close()
                throw e
            }
        }
        return stream
    }

    override fun close() {
        closeInternal(IOException("HTTP/2 connection to $host:$port closed"), sendGoAway = true)
    }

    private fun sendClientPrefaceAndInitialSettings() {
        synchronized(writeLock) {
            output.write(Http2Frame.CLIENT_PREFACE)
            val settingsPayload =
                Http2Frame.buildSettingsPayload(
                    listOf(
                        Http2Frame.SETTINGS_HEADER_TABLE_SIZE to LOCAL_HEADER_TABLE_SIZE,
                        Http2Frame.SETTINGS_ENABLE_PUSH to 0,
                        Http2Frame.SETTINGS_INITIAL_WINDOW_SIZE to LOCAL_INITIAL_WINDOW_SIZE,
                        Http2Frame.SETTINGS_MAX_FRAME_SIZE to Http2Frame.DEFAULT_MAX_FRAME_SIZE,
                    ),
                )
            Http2Frame.writeFrame(
                output = output,
                type = Http2Frame.TYPE_SETTINGS,
                flags = 0,
                streamId = 0,
                payload = settingsPayload,
                flush = false,
            )
            val connDelta = LOCAL_CONN_WINDOW_SIZE - Http2Frame.DEFAULT_INITIAL_WINDOW_SIZE
            Http2Frame.writeFrame(
                output = output,
                type = Http2Frame.TYPE_WINDOW_UPDATE,
                flags = 0,
                streamId = 0,
                payload = Http2Frame.buildInt32Payload(connDelta),
                flush = true,
            )
        }
    }

    private fun allocateAndSendHeaders(
        requestHeaders: List<HpackHeader>,
        hasBody: Boolean,
        readTimeoutMs: Long,
        deadlineNanos: Long?,
    ): Http2Stream =
        synchronized(writeLock) {
            if (isClosed || isDraining) {
                throw Http2GoAwayException(lastStreamId = nextStreamId - 2, errorCode = Http2Frame.ERROR_NO_ERROR)
            }
            val streamId = nextStreamId
            if (streamId >= MAX_CLIENT_STREAM_ID) {
                isDraining = true
                throw Http2GoAwayException(lastStreamId = streamId, errorCode = Http2Frame.ERROR_NO_ERROR)
            }
            nextStreamId = streamId + 2
            val initialWindow = flowLock.withLock { peerInitialWindowSize.toLong() }
            val stream =
                Http2Stream(
                    id = streamId,
                    initialSendWindow = initialWindow,
                    readTimeoutMs = readTimeoutMs,
                    deadlineNanos = deadlineNanos,
                    onSendWindowUpdate = ::sendWindowUpdateSafe,
                    onCancel = ::sendRstStreamSafe,
                    onFinished = ::onStreamFinished,
                )
            streams[streamId] = stream
            lastActivityNanos = System.nanoTime()

            try {
                val block = hpackEncoder.encode(requestHeaders)
                writeHeaderBlockLocked(streamId, block, endStream = !hasBody)
            } catch (e: IOException) {
                streams.remove(streamId)
                closeInternal(e, sendGoAway = false)
                throw e
            }
            stream
        }

    private fun writeHeaderBlockLocked(
        streamId: Int,
        block: ByteArray,
        endStream: Boolean,
    ) {
        val maxFrame = peerMaxFrameSize
        var offset = 0
        var first = true
        while (offset < block.size || first) {
            val chunkLen = minOf(maxFrame, block.size - offset)
            val isLast = offset + chunkLen >= block.size
            var flags = 0
            if (isLast) flags = flags or Http2Frame.FLAG_END_HEADERS
            if (first && endStream) flags = flags or Http2Frame.FLAG_END_STREAM
            val type = if (first) Http2Frame.TYPE_HEADERS else Http2Frame.TYPE_CONTINUATION
            Http2Frame.writeFrame(
                output = output,
                type = type,
                flags = flags,
                streamId = streamId,
                payload = block,
                offset = offset,
                length = chunkLen,
                flush = isLast,
            )
            offset += chunkLen
            first = false
        }
    }

    private fun writeRequestBody(
        stream: Http2Stream,
        bodyBytes: ByteArray,
        readTimeoutMs: Long,
        deadlineNanos: Long?,
    ) {
        var offset = 0
        while (offset < bodyBytes.size) {
            val remaining = bodyBytes.size - offset
            val toSend = acquireSendWindow(stream, remaining, readTimeoutMs, deadlineNanos)
            val isLast = offset + toSend >= bodyBytes.size
            val flags = if (isLast) Http2Frame.FLAG_END_STREAM else 0
            synchronized(writeLock) {
                if (isClosed) throw IOException("HTTP/2 connection closed while sending body")
                Http2Frame.writeFrame(
                    output = output,
                    type = Http2Frame.TYPE_DATA,
                    flags = flags,
                    streamId = stream.id,
                    payload = bodyBytes,
                    offset = offset,
                    length = toSend,
                    flush = true,
                )
            }
            lastActivityNanos = System.nanoTime()
            offset += toSend
        }
    }

    private fun acquireSendWindow(
        stream: Http2Stream,
        desired: Int,
        readTimeoutMs: Long,
        deadlineNanos: Long?,
    ): Int {
        val readDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(readTimeoutMs)
        val waitDeadline = if (deadlineNanos != null) minOf(readDeadline, deadlineNanos) else readDeadline
        return flowLock.withLock {
            while (connSendWindow <= 0L || stream.sendWindow <= 0L) {
                stream.failureCause?.let { throw it }
                if (stream.isFailed || isClosed) {
                    h2Error("HTTP/2 stream ${stream.id} closed while awaiting send window")
                }
                val left = waitDeadline - System.nanoTime()
                if (left <= 0L) {
                    throw SocketTimeoutException("Timed out waiting for HTTP/2 send window on stream ${stream.id}")
                }
                try {
                    flowChanged.awaitNanos(left)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    h2Error("Interrupted waiting for HTTP/2 send window", e)
                }
            }
            val granted = minOf(desired.toLong(), peerMaxFrameSize.toLong(), connSendWindow, stream.sendWindow).toInt()
            connSendWindow -= granted
            stream.sendWindow -= granted
            granted
        }
    }

    private fun readLoop() {
        var closeCause: IOException? = null
        var keepReading = true
        try {
            while (!isClosed && keepReading) {
                val frame = Http2Frame.readFrameOrTimeout(input, Http2Frame.DEFAULT_MAX_FRAME_SIZE)
                if (frame == null) {
                    val idleNanos = System.nanoTime() - lastActivityNanos
                    val expired = isDraining || idleNanos >= TimeUnit.MILLISECONDS.toNanos(idleTimeoutMs)
                    if (streams.isEmpty() && expired) {
                        keepReading = false
                    }
                } else {
                    lastActivityNanos = System.nanoTime()
                    dispatchFrame(frame)
                }
            }
        } catch (e: EOFException) {
            closeCause = e
        } catch (e: IOException) {
            closeCause = e
        } finally {
            closeInternal(closeCause ?: IOException("HTTP/2 connection idle closed"), sendGoAway = false)
        }
    }

    private fun dispatchFrame(frame: Http2RawFrame) {
        when (frame.type) {
            Http2Frame.TYPE_DATA -> handleData(frame)
            Http2Frame.TYPE_HEADERS -> handleHeaders(frame)
            Http2Frame.TYPE_SETTINGS -> handleSettings(frame)
            Http2Frame.TYPE_PING -> handlePing(frame)
            Http2Frame.TYPE_WINDOW_UPDATE -> handleWindowUpdate(frame)
            Http2Frame.TYPE_RST_STREAM -> handleRstStream(frame)
            Http2Frame.TYPE_GOAWAY -> handleGoAway(frame)
            Http2Frame.TYPE_PRIORITY -> Unit
            else -> Unit
        }
    }

    private fun handleSettings(frame: Http2RawFrame) {
        if (frame.streamId != 0) throw IOException("HTTP/2 SETTINGS on non-zero stream ${frame.streamId}")
        if ((frame.flags and Http2Frame.FLAG_ACK) != 0) return
        if (frame.payload.size % Http2Frame.SETTING_ENTRY_BYTES != 0) {
            throw IOException("Invalid HTTP/2 SETTINGS payload length ${frame.payload.size}")
        }
        var off = 0
        while (off < frame.payload.size) {
            val id = Http2Frame.readUint16(frame.payload, off)
            val value = Http2Frame.readInt32(frame.payload, off + 2)
            applyPeerSetting(id, value)
            off += Http2Frame.SETTING_ENTRY_BYTES
        }
        synchronized(writeLock) {
            if (!isClosed) {
                Http2Frame.writeFrame(
                    output = output,
                    type = Http2Frame.TYPE_SETTINGS,
                    flags = Http2Frame.FLAG_ACK,
                    streamId = 0,
                    payload = EMPTY_BYTES,
                    flush = true,
                )
            }
        }
    }

    private fun applyPeerSetting(
        id: Int,
        value: Int,
    ) {
        when (id) {
            Http2Frame.SETTINGS_HEADER_TABLE_SIZE -> {
                val safeSize = if (value < 0) Int.MAX_VALUE else value
                synchronized(writeLock) { hpackEncoder.updateMaxTableSize(safeSize) }
            }
            Http2Frame.SETTINGS_MAX_CONCURRENT_STREAMS -> {
                peerMaxConcurrentStreams = if (value < 0) Int.MAX_VALUE else maxOf(1, value)
            }
            Http2Frame.SETTINGS_INITIAL_WINDOW_SIZE -> {
                if (value < 0) throw IOException("Invalid negative HTTP/2 INITIAL_WINDOW_SIZE")
                flowLock.withLock {
                    val delta = value.toLong() - peerInitialWindowSize.toLong()
                    peerInitialWindowSize = value
                    for (stream in streams.values) {
                        stream.sendWindow += delta
                    }
                    flowChanged.signalAll()
                }
            }
            Http2Frame.SETTINGS_MAX_FRAME_SIZE -> {
                if (value < Http2Frame.DEFAULT_MAX_FRAME_SIZE || value > Http2Frame.MAX_ALLOWED_FRAME_SIZE) {
                    throw IOException("Invalid HTTP/2 MAX_FRAME_SIZE $value")
                }
                peerMaxFrameSize = value
            }
        }
    }

    private fun handleHeaders(frame: Http2RawFrame) {
        if (frame.streamId == 0) throw IOException("HTTP/2 HEADERS on stream 0")
        val endStream = (frame.flags and Http2Frame.FLAG_END_STREAM) != 0
        val headerBlock = assembleHeaderBlock(frame)
        val decoded = hpackDecoder.decode(headerBlock)
        val stream = streams[frame.streamId] ?: return
        stream.onHeaders(decoded, endStream)
    }

    private fun assembleHeaderBlock(first: Http2RawFrame): ByteArray {
        val slice = Http2Frame.stripPaddingAndPriority(first.payload, first.flags, allowPriority = true)
        if ((first.flags and Http2Frame.FLAG_END_HEADERS) != 0) {
            return slice.data.copyOfRange(slice.offset, slice.offset + slice.length)
        }
        val out = ByteArrayOutputStream(slice.length * 2)
        out.write(slice.data, slice.offset, slice.length)
        while (true) {
            val cont =
                Http2Frame.readFrameOrTimeout(input, Http2Frame.DEFAULT_MAX_FRAME_SIZE)
                    ?: h2Error("Timed out waiting for HTTP/2 CONTINUATION frame")
            if (cont.type != Http2Frame.TYPE_CONTINUATION || cont.streamId != first.streamId) {
                h2Error("Expected HTTP/2 CONTINUATION for stream ${first.streamId}")
            }
            if (out.size() + cont.payload.size > MAX_HEADER_BLOCK_BYTES) {
                h2Error("HTTP/2 header block exceeds $MAX_HEADER_BLOCK_BYTES bytes")
            }
            out.write(cont.payload)
            if ((cont.flags and Http2Frame.FLAG_END_HEADERS) != 0) return out.toByteArray()
        }
    }

    private fun handleData(frame: Http2RawFrame) {
        if (frame.streamId == 0) throw IOException("HTTP/2 DATA on stream 0")
        val slice = Http2Frame.stripPaddingAndPriority(frame.payload, frame.flags, allowPriority = false)
        val wireLen = frame.payload.size
        if (wireLen > 0) {
            accountConnectionRecvBytes(wireLen)
        }
        val endStream = (frame.flags and Http2Frame.FLAG_END_STREAM) != 0
        val stream = streams[frame.streamId]
        if (stream != null) {
            stream.onData(slice.data, slice.offset, slice.length, wireLen, endStream)
        }
    }

    private fun accountConnectionRecvBytes(wireLen: Int) {
        var delta = 0
        flowLock.withLock {
            unackedConnRecvBytes += wireLen
            if (unackedConnRecvBytes >= CONN_WINDOW_UPDATE_THRESHOLD) {
                delta = unackedConnRecvBytes
                unackedConnRecvBytes = 0
            }
        }
        if (delta > 0) sendWindowUpdateSafe(0, delta)
    }

    private fun handlePing(frame: Http2RawFrame) {
        if (frame.streamId != 0 || frame.payload.size != Http2Frame.PING_PAYLOAD_BYTES) {
            throw IOException("Invalid HTTP/2 PING frame")
        }
        if ((frame.flags and Http2Frame.FLAG_ACK) != 0) return
        synchronized(writeLock) {
            if (!isClosed) {
                Http2Frame.writeFrame(
                    output = output,
                    type = Http2Frame.TYPE_PING,
                    flags = Http2Frame.FLAG_ACK,
                    streamId = 0,
                    payload = frame.payload,
                    flush = true,
                )
            }
        }
    }

    private fun handleWindowUpdate(frame: Http2RawFrame) {
        if (frame.payload.size != Http2Frame.WINDOW_UPDATE_BYTES) {
            h2Error("Invalid HTTP/2 WINDOW_UPDATE length ${frame.payload.size}")
        }
        val increment = Http2Frame.readInt31(frame.payload, 0)
        if (increment <= 0) h2Error("Invalid HTTP/2 WINDOW_UPDATE increment $increment")
        var overflowStream: Http2Stream? = null
        flowLock.withLock {
            if (frame.streamId == 0) {
                connSendWindow += increment
                if (connSendWindow > MAX_WINDOW_SIZE) {
                    h2Error("HTTP/2 connection send window overflow")
                }
            } else {
                val stream = streams[frame.streamId]
                if (stream != null) {
                    stream.sendWindow += increment
                    if (stream.sendWindow > MAX_WINDOW_SIZE) {
                        overflowStream = stream
                    }
                }
            }
            flowChanged.signalAll()
        }
        val failed = overflowStream
        if (failed != null) {
            streams.remove(frame.streamId)
            sendRstStreamSafe(frame.streamId, Http2Frame.ERROR_FLOW_CONTROL_ERROR)
            failed.fail(IOException("HTTP/2 stream ${frame.streamId} send window overflow"))
        }
    }

    private fun handleRstStream(frame: Http2RawFrame) {
        if (frame.streamId == 0 || frame.payload.size != Http2Frame.RST_STREAM_BYTES) {
            throw IOException("Invalid HTTP/2 RST_STREAM frame")
        }
        val errorCode = Http2Frame.readInt32(frame.payload, 0)
        val stream = streams.remove(frame.streamId) ?: return
        stream.fail(Http2StreamResetException(frame.streamId, errorCode))
        flowLock.withLock { flowChanged.signalAll() }
    }

    private fun handleGoAway(frame: Http2RawFrame) {
        if (frame.streamId != 0 || frame.payload.size < Http2Frame.GOAWAY_MIN_BYTES) {
            throw IOException("Invalid HTTP/2 GOAWAY frame")
        }
        val lastStreamId = Http2Frame.readInt31(frame.payload, 0)
        val errorCode = Http2Frame.readInt32(frame.payload, Http2Frame.WINDOW_UPDATE_BYTES)
        isDraining = true
        val toFail = streams.entries.filter { it.key > lastStreamId }.map { it.key }
        for (id in toFail) {
            streams.remove(id)?.fail(Http2GoAwayException(lastStreamId, errorCode))
        }
        flowLock.withLock { flowChanged.signalAll() }
        if (streams.isEmpty()) {
            closeInternal(Http2GoAwayException(lastStreamId, errorCode), sendGoAway = false)
        }
    }

    private fun sendWindowUpdateSafe(
        streamId: Int,
        increment: Int,
    ) {
        if (isClosed || increment <= 0) return
        try {
            synchronized(writeLock) {
                if (!isClosed) {
                    Http2Frame.writeFrame(
                        output = output,
                        type = Http2Frame.TYPE_WINDOW_UPDATE,
                        flags = 0,
                        streamId = streamId,
                        payload = Http2Frame.buildInt32Payload(increment),
                        flush = true,
                    )
                }
            }
        } catch (_: IOException) {
            // Reader loop will observe the socket error and tear down cleanly.
        }
    }

    private fun sendRstStreamSafe(
        streamId: Int,
        errorCode: Int = Http2Frame.ERROR_CANCEL,
    ) {
        if (isClosed) return
        try {
            synchronized(writeLock) {
                if (!isClosed) {
                    Http2Frame.writeFrame(
                        output = output,
                        type = Http2Frame.TYPE_RST_STREAM,
                        flags = 0,
                        streamId = streamId,
                        payload = Http2Frame.buildInt32Payload(errorCode),
                        flush = true,
                    )
                }
            }
        } catch (_: IOException) {
            // Connection already closing.
        }
    }

    private fun onStreamFinished(streamId: Int) {
        streams.remove(streamId)
        lastActivityNanos = System.nanoTime()
        if (isDraining && streams.isEmpty()) {
            closeInternal(IOException("Draining HTTP/2 connection finished last stream"), sendGoAway = false)
        }
    }

    private fun closeInternal(
        cause: IOException,
        sendGoAway: Boolean,
    ) {
        val newlyClosed: Boolean
        synchronized(writeLock) {
            newlyClosed = !isClosed
            isClosed = true
            isDraining = true
            if (newlyClosed && sendGoAway) {
                runCatching {
                    Http2Frame.writeFrame(
                        output = output,
                        type = Http2Frame.TYPE_GOAWAY,
                        flags = 0,
                        streamId = 0,
                        payload = Http2Frame.buildGoAwayPayload(0, Http2Frame.ERROR_NO_ERROR),
                        flush = true,
                    )
                }
            }
        }
        if (!newlyClosed) return
        val remaining = streams.keys.toList()
        for (id in remaining) {
            streams.remove(id)?.fail(cause)
        }
        flowLock.withLock { flowChanged.signalAll() }
        runCatching { socket.close() }
        onClosed(this)
    }

    companion object {
        private val EMPTY_BYTES = ByteArray(0)
        private const val IO_BUFFER_BYTES = 32 * 1024
        private const val LOCAL_HEADER_TABLE_SIZE = 4096
        private const val LOCAL_INITIAL_WINDOW_SIZE = 1024 * 1024
        private const val LOCAL_CONN_WINDOW_SIZE = 4 * 1024 * 1024
        private const val CONN_WINDOW_UPDATE_THRESHOLD = 32 * 1024
        private const val DEFAULT_MAX_CONCURRENT_STREAMS = 100
        private const val MAX_WINDOW_SIZE = 0x7FFFFFFFL
        private const val MAX_CLIENT_STREAM_ID = 0x7FFFFFF0
        private const val MAX_HEADER_BLOCK_BYTES = 256 * 1024
        private const val MIN_IDLE_POLL_MS = 1_000L
        private const val MAX_IDLE_POLL_MS = 60_000L

        private fun h2Error(
            message: String,
            cause: Throwable? = null,
        ): Nothing = throw IOException(message, cause)
    }
}
