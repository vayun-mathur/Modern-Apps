package com.vayunmathur.library.network

import android.util.Base64
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Thrown when the HTTP upgrade is answered with something other than 101.
 * [statusCode] is 0 when the status line could not be parsed. Callers branch on
 * it the way okhttp's `onFailure(.., response)` used to (403 = logged out, other
 * 4xx = fatal, 5xx = retryable).
 */
class WebSocketHandshakeException(
    val statusCode: Int,
    message: String,
) : IOException(message)

/**
 * Android-only pure Socket/SSLSocket WebSocket (RFC6455).
 *
 * No OkHttp / Ktor dependency.
 * - Handshake: Sec-WebSocket-Key = base64(random 16 bytes), verify SHA1 accept (lenient log)
 * - Frame codec: TEXT(0x1), BINARY(0x2), CLOSE(0x8), PING(0x9), PONG(0xA), masking on send
 * - Exposes WsSession { send(String/ByteArray), incoming Flow<WsFrame>, close() }
 * - Top-level webSocket(url, headers, block) for OfficeSync WS & CableTunnel WS
 * - TLS: uses explicit factory, else NetworkClient.defaultSslSocketFactory, else system default;
 *   hostname verification (endpoint identification "HTTPS") plus connect/handshake timeouts
 *   apply before the upgrade, and a failed handshake fails [connect] instead of being swallowed.
 */
class WebSocketClient private constructor(
    private val socket: Socket,
    private val input: InputStream,
    private val output: OutputStream,
    val responseHeaders: Map<String, List<String>>,
    val capturedHeaders: Map<String, String> = emptyMap(),
) {
    @Volatile private var closed = false
    private var fragmentOpcode: Int? = null
    private val fragmentBuffer = ByteArrayOutputStream()

    /** One WebSocket message or control frame, as decoded by the frame codec. */
    sealed class WsFrame {
        /** A UTF-8 text message. */
        data class Text(
            val text: String,
        ) : WsFrame()

        /** A binary message, payload uninterpreted. */
        data class Binary(
            val bytes: ByteArray,
        ) : WsFrame()

        /** A close frame: RFC 6455 status [code] plus an optional [reason]. */
        data class Close(
            val code: Int = CLOSE_NORMAL,
            val reason: String = "",
        ) : WsFrame()

        /** A ping control frame; the client auto-replies with [Pong]. */
        object Ping : WsFrame()

        /** A pong control frame, reply to a peer's ping. */
        object Pong : WsFrame()
    }

    /** Blocking read loop exposed as Flow. Cancel coroutine to stop. Auto-replies PING with PONG. */
    fun incomingFlow(): Flow<WsFrame> =
        flow {
            var open = true
            while (open) {
                open = emitNextFrame()
            }
        }

    /**
     * Reads one frame and emits it. Returns false when the stream is over
     * (close frame seen or read error), true to keep going.
     */
    private suspend fun FlowCollector<WsFrame>.emitNextFrame(): Boolean {
        val decoded =
            try {
                withContext(Dispatchers.IO) { readWireFrame() }
            } catch (e: IOException) {
                if (!closed) Log.dev(TAG, "ws read error ${e.message}")
                return false
            }
        return when (decoded) {
            is DecodedFrame.Ignore -> true
            is DecodedFrame.Ping -> {
                try {
                    withContext(Dispatchers.IO) { sendPong(decoded.payload) }
                } catch (expected: IOException) {
                    if (!closed) Log.dev(TAG, "ws pong write error ${expected.message}")
                }
                true
            }
            is DecodedFrame.Emit -> {
                if (decoded.frame is WsFrame.Close) {
                    closed = true
                    emit(decoded.frame)
                    false
                } else {
                    emit(decoded.frame)
                    true
                }
            }
        }
    }

    suspend fun send(text: String) =
        withContext(Dispatchers.IO) {
            if (closed) throw IOException("WebSocket closed")
            val payload = text.toByteArray(Charsets.UTF_8)
            writeFrame(opcode = OPCODE_TEXT, payload = payload, mask = true)
        }

    suspend fun send(bytes: ByteArray) =
        withContext(Dispatchers.IO) {
            if (closed) throw IOException("WebSocket closed")
            writeFrame(opcode = OPCODE_BINARY, payload = bytes, mask = true)
        }

    /**
     * Sends a PING frame. okhttp did this on a timer via `pingInterval`; callers
     * that need keepalive (Signal, Meta MQTT) run their own loop over this.
     */
    suspend fun ping() =
        withContext(Dispatchers.IO) {
            if (closed) throw IOException("WebSocket closed")
            writeFrame(opcode = OPCODE_PING, payload = ByteArray(0), mask = true)
        }

    /** True once a CLOSE frame was seen or [close] was called. */
    val isClosed: Boolean get() = closed

    suspend fun close(
        code: Int = CLOSE_NORMAL,
        reason: String = "",
    ) {
        if (closed) return
        closed = true
        try {
            // NonCancellable ensures the close frame and socket close still run when
            // invoked from a finally block of a cancelled coroutine (e.g. webSocket()).
            withContext(NonCancellable + Dispatchers.IO) {
                val buf = ByteArrayOutputStream()
                buf.write((code shr BYTE_SHIFT) and BYTE_MASK)
                buf.write(code and BYTE_MASK)
                if (reason.isNotEmpty()) buf.write(reason.toByteArray(Charsets.UTF_8))
                runCatching { writeFrame(opcode = OPCODE_CLOSE, payload = buf.toByteArray(), mask = true) }
                runCatching { output.flush() }
                runCatching { socket.close() }
            }
        } catch (e: CancellationException) {
            runCatching { socket.close() }
            throw e
        } catch (expected: Exception) {
            Log.dev(TAG, "ws close error ${expected.message}")
            runCatching { socket.close() }
        }
    }

    /**
     * Hard, non-blocking teardown: closes the underlying socket immediately WITHOUT
     * the graceful close-frame write. Unlike [close], this can never hang on a
     * half-open socket (a blocking close-frame write into a full send buffer would).
     * Closing the socket unblocks any read or write currently blocked on it, so a
     * keepalive watchdog can use this to break a wedged connection and force a
     * reconnect. Safe to call from any thread; idempotent.
     */
    fun abort() {
        closed = true
        runCatching { socket.close() }
    }

    private fun sendPong(payload: ByteArray = ByteArray(0)) {
        writeFrame(opcode = OPCODE_PONG, payload = payload, mask = true)
    }

    private fun writeFrame(
        opcode: Int,
        payload: ByteArray,
        mask: Boolean,
    ) {
        val maskKey =
            if (mask) {
                val k = ByteArray(MASK_KEY_BYTES)
                secureRandom.nextBytes(k)
                k
            } else {
                null
            }

        val out = ByteArrayOutputStream()
        out.write((FIN_BIT or opcode) and BYTE_MASK)

        val len = payload.size
        var second = if (mask) MASK_BIT else 0x00
        when {
            len < PAYLOAD_LEN_16 -> {
                second = second or len
                out.write(second)
            }
            len <= EXTENDED_PAYLOAD_16_MAX -> {
                second = second or PAYLOAD_LEN_16
                out.write(second)
                out.write((len shr BYTE_SHIFT) and BYTE_MASK)
                out.write(len and BYTE_MASK)
            }
            else -> {
                second = second or PAYLOAD_LEN_64
                out.write(second)
                val bb = ByteBuffer.allocate(LENGTH_64_BYTES).putLong(len.toLong())
                out.write(bb.array())
            }
        }

        if (maskKey != null) out.write(maskKey)

        if (maskKey != null) {
            for (i in payload.indices) {
                out.write((payload[i].toInt() xor maskKey[i % MASK_KEY_BYTES].toInt()) and BYTE_MASK)
            }
        } else {
            out.write(payload)
        }

        synchronized(output) {
            output.write(out.toByteArray())
            output.flush()
        }
    }

    /** Header fields parsed off the wire before the payload is read. */
    private data class FrameHeader(
        val fin: Boolean,
        val opcode: Int,
        val payloadLen: Long,
        val maskKey: ByteArray?,
    )

    private sealed interface DecodedFrame {
        data class Emit(
            val frame: WsFrame,
        ) : DecodedFrame

        data class Ping(
            val payload: ByteArray,
        ) : DecodedFrame

        data object Ignore : DecodedFrame
    }

    private fun readWireFrame(): DecodedFrame {
        val header = readFrameHeader()
        val payload = readFramePayload(header)
        return decodeWireFrame(header.fin, header.opcode, payload)
    }

    private fun readFrameHeader(): FrameHeader {
        val b1 = input.read()
        if (b1 == -1) throw EOFException("ws closed")
        val b2 = input.read()
        if (b2 == -1) throw EOFException("ws closed")

        val fin = (b1 and FIN_BIT) != 0
        val opcode = b1 and OPCODE_MASK
        val masked = (b2 and MASK_BIT) != 0
        val payloadLen = readPayloadLength(b2 and PAYLOAD_LEN_MASK)
        val maskKey = if (masked) readExactBytes(MASK_KEY_BYTES, "ws mask EOF") else null
        return FrameHeader(fin, opcode, payloadLen, maskKey)
    }

    private fun readPayloadLength(marker: Int): Long {
        if (marker < PAYLOAD_LEN_16) return marker.toLong()
        if (marker == PAYLOAD_LEN_16) {
            val hi = input.read()
            val lo = input.read()
            if (hi == -1 || lo == -1) throw EOFException("ws len EOF")
            return (hi.toLong() shl BYTE_SHIFT) or lo.toLong()
        }
        val buf = readExactBytes(LENGTH_64_BYTES, "ws len64 EOF")
        return ByteBuffer.wrap(buf).long
    }

    private fun readExactBytes(
        count: Int,
        eofMessage: String,
    ): ByteArray {
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            val r = input.read(buf, off, count - off)
            if (r == -1) throw EOFException(eofMessage)
            off += r
        }
        return buf
    }

    private fun readFramePayload(header: FrameHeader): ByteArray {
        // A hostile/buggy peer can send a negative 64-bit length (high bit set)
        // or a multi-gigabyte length that would OOM the heap before reading.
        if (header.payloadLen < 0 || header.payloadLen > MAX_FRAME_PAYLOAD_BYTES) {
            throw IOException("ws frame too large ${header.payloadLen}")
        }
        val payload = readExactBytes(header.payloadLen.toInt(), "ws truncated frame")
        val maskKey = header.maskKey ?: return payload
        for (i in payload.indices) {
            payload[i] = (payload[i].toInt() xor maskKey[i % MASK_KEY_BYTES].toInt()).toByte()
        }
        return payload
    }

    private fun decodeWireFrame(
        fin: Boolean,
        opcode: Int,
        payload: ByteArray,
    ): DecodedFrame =
        when (opcode) {
            OPCODE_CLOSE -> DecodedFrame.Emit(decodeClose(payload))
            OPCODE_PING -> DecodedFrame.Ping(payload)
            OPCODE_PONG -> DecodedFrame.Emit(WsFrame.Pong)
            OPCODE_TEXT, OPCODE_BINARY -> decodeDataStart(fin, opcode, payload)
            OPCODE_CONTINUATION -> decodeContinuation(fin, payload)
            else -> DecodedFrame.Ignore
        }

    private fun decodeDataStart(
        fin: Boolean,
        opcode: Int,
        payload: ByteArray,
    ): DecodedFrame {
        if (fin) {
            val frame =
                if (opcode == OPCODE_BINARY) {
                    WsFrame.Binary(payload)
                } else {
                    WsFrame.Text(payload.toString(Charsets.UTF_8))
                }
            return DecodedFrame.Emit(frame)
        }
        fragmentOpcode = opcode
        fragmentBuffer.reset()
        fragmentBuffer.write(payload)
        return DecodedFrame.Ignore
    }

    private fun decodeContinuation(
        fin: Boolean,
        payload: ByteArray,
    ): DecodedFrame {
        val activeOpcode =
            fragmentOpcode
                ?: return DecodedFrame.Emit(WsFrame.Text(payload.toString(Charsets.UTF_8)))
        if (fragmentBuffer.size().toLong() + payload.size > MAX_FRAME_PAYLOAD_BYTES) {
            fragmentOpcode = null
            fragmentBuffer.reset()
            throw IOException("ws fragmented message too large")
        }
        fragmentBuffer.write(payload)
        if (!fin) return DecodedFrame.Ignore
        val assembled = fragmentBuffer.toByteArray()
        fragmentOpcode = null
        fragmentBuffer.reset()
        val frame =
            if (activeOpcode == OPCODE_BINARY) {
                WsFrame.Binary(assembled)
            } else {
                WsFrame.Text(assembled.toString(Charsets.UTF_8))
            }
        return DecodedFrame.Emit(frame)
    }

    private fun decodeClose(payload: ByteArray): WsFrame.Close {
        val code =
            if (payload.size >= CLOSE_CODE_BYTES) {
                ((payload[0].toInt() and BYTE_MASK) shl BYTE_SHIFT) or (payload[1].toInt() and BYTE_MASK)
            } else {
                CLOSE_NORMAL
            }
        val reason =
            if (payload.size > CLOSE_CODE_BYTES) {
                payload.copyOfRange(CLOSE_CODE_BYTES, payload.size).toString(Charsets.UTF_8)
            } else {
                ""
            }
        return WsFrame.Close(code, reason)
    }

    /** Frame-codec constants and the [webSocket] handshake factory. */
    companion object {
        private const val TAG = "WebSocketClient"
        private const val GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private val secureRandom = SecureRandom()
        private const val MAX_FRAME_PAYLOAD_BYTES = 64L * 1024 * 1024
        private const val MAX_HANDSHAKE_HEADERS = 256
        private const val HTTP_SWITCHING_PROTOCOLS = 101

        /** RFC 6455 frame codec constants. */
        private const val FIN_BIT = 0x80
        private const val MASK_BIT = 0x80
        private const val OPCODE_MASK = 0x0F
        private const val PAYLOAD_LEN_MASK = 0x7F
        private const val PAYLOAD_LEN_16 = 126
        private const val PAYLOAD_LEN_64 = 127
        private const val EXTENDED_PAYLOAD_16_MAX = 0xFFFF
        private const val BYTE_MASK = 0xFF
        private const val BYTE_SHIFT = 8
        private const val MASK_KEY_BYTES = 4
        private const val LENGTH_64_BYTES = 8
        private const val CLOSE_CODE_BYTES = 2
        private const val OPCODE_CONTINUATION = 0x0
        private const val OPCODE_TEXT = 0x1
        private const val OPCODE_BINARY = 0x2
        private const val OPCODE_CLOSE = 0x8
        private const val OPCODE_PING = 0x9
        private const val OPCODE_PONG = 0xA
        private const val CLOSE_NORMAL = 1000

        /** Handshake constants. */
        private const val WS_KEY_BYTES = 16
        private const val DEFAULT_WSS_PORT = 443
        private const val DEFAULT_WS_PORT = 80
        private const val MAX_HANDSHAKE_HEADER_BYTES = 8192
        private const val HANDSHAKE_ERROR_LINES = 10

        /** TCP connect budget; a peer that never answers must not hang the caller. */
        internal const val CONNECT_TIMEOUT_MS = 15_000

        /**
         * Read budget while the TLS + WebSocket upgrade handshakes are in flight.
         * Cleared back to 0 once the socket becomes a long-lived WebSocket, whose
         * frame reads block indefinitely by design (keepalive is the caller's loop).
         */
        internal const val HANDSHAKE_TIMEOUT_MS = 30_000

        /** Parsed endpoint pieces for one connection attempt. */
        private data class WsEndpoint(
            val uri: URI,
            val scheme: String,
            val host: String,
            val port: Int,
            val path: String,
        )

        /**
         * Opens a WebSocket to [urlStr] with optional [headers] (e.g. Sec-WebSocket-Protocol).
         * Validates Sec-WebSocket-Accept leniently (logs mismatch) per spec.
         * TLS trust: explicit factory wins, else app-wide default from NetworkClient, else system.
         */
        suspend fun connect(
            urlStr: String,
            headers: Map<String, String> = emptyMap(),
            captureResponseHeaders: List<String> = emptyList(),
            sslSocketFactory: SSLSocketFactory? = null,
            useSystemTrust: Boolean = false,
        ): WebSocketClient =
            withContext(Dispatchers.IO) {
                val endpoint = parseEndpoint(urlStr)
                val sock = openSocket(endpoint, sslSocketFactory, useSystemTrust)
                try {
                    val expectedAccept = sendHandshake(sock, endpoint, headers)
                    val responseLines = readHandshakeResponse(sock)
                    val respHeaders = parseHandshakeHeaders(responseLines)
                    checkAccept(respHeaders, expectedAccept)
                    val captured = captureHeaders(respHeaders, captureResponseHeaders)
                    // Upgrade done: frame reads block indefinitely by design, so the
                    // handshake read budget must not kill a healthy idle socket.
                    sock.soTimeout = 0
                    WebSocketClient(sock, sock.getInputStream(), sock.getOutputStream(), respHeaders.multi, captured)
                } catch (e: IOException) {
                    runCatching { sock.close() }
                    throw e
                } catch (e: IllegalArgumentException) {
                    runCatching { sock.close() }
                    throw IOException("ws invalid handshake data: ${e.message}", e)
                }
            }

        /** Response headers in both multi-value and lowercase-single forms. */
        private data class HandshakeHeaders(
            val multi: Map<String, List<String>>,
            val lower: Map<String, String>,
        )

        private fun parseEndpoint(urlStr: String): WsEndpoint {
            val uri =
                try {
                    URI(urlStr)
                } catch (_: Exception) {
                    URI(URL(urlStr).toString())
                }
            val scheme = uri.scheme?.lowercase() ?: if (urlStr.startsWith("wss")) "wss" else "ws"
            val host = uri.host ?: URL(urlStr).host
            val port = resolvePort(uri, scheme)
            val path =
                buildString {
                    val rp = uri.rawPath
                    append(if (rp.isNullOrBlank()) "/" else rp)
                    uri.rawQuery?.let { if (it.isNotBlank()) append("?").append(it) }
                }
            return WsEndpoint(uri, scheme, host, port, path)
        }

        private fun resolvePort(
            uri: URI,
            scheme: String,
        ): Int {
            if (uri.port != -1) return uri.port
            return when (scheme) {
                "wss", "https" -> DEFAULT_WSS_PORT
                else -> DEFAULT_WS_PORT
            }
        }

        private fun openSocket(
            endpoint: WsEndpoint,
            sslSocketFactory: SSLSocketFactory?,
            useSystemTrust: Boolean,
        ): Socket {
            val secure = endpoint.scheme == "wss" || endpoint.scheme == "https"
            val sock: Socket =
                if (secure) {
                    openTlsSocket(endpoint, sslSocketFactory, useSystemTrust)
                } else {
                    Socket().apply {
                        connect(InetSocketAddress(endpoint.host, endpoint.port), CONNECT_TIMEOUT_MS)
                        soTimeout = HANDSHAKE_TIMEOUT_MS
                    }
                }
            sock.tcpNoDelay = true
            return sock
        }

        private fun openTlsSocket(
            endpoint: WsEndpoint,
            sslSocketFactory: SSLSocketFactory?,
            useSystemTrust: Boolean,
        ): Socket {
            val defaultFactory = NetworkClient.defaultSslSocketFactory ?: SSLSocketFactory.getDefault()
            val factory: javax.net.SocketFactory =
                if (useSystemTrust) SSLSocketFactory.getDefault() else sslSocketFactory ?: defaultFactory
            val sock =
                factory.createSocket() as? SSLSocket
                    ?: throw IOException("TLS factory produced no SSLSocket for ${endpoint.host}:${endpoint.port}")
            try {
                sock.connect(InetSocketAddress(endpoint.host, endpoint.port), CONNECT_TIMEOUT_MS)
                sock.soTimeout = HANDSHAKE_TIMEOUT_MS
                // Hostname verification is off by default on a raw SSLSocket: without
                // endpoint identification the bundled pins would accept any host's
                // chain to our roots. Must be set before the handshake starts.
                sock.sslParameters =
                    sock.sslParameters.apply {
                        endpointIdentificationAlgorithm = "HTTPS"
                    }
                sock.startHandshake()
            } catch (e: IOException) {
                Log.error(TAG, "TLS handshake failed for ${endpoint.host}:${endpoint.port}", e)
                runCatching { sock.close() }
                throw IOException("TLS handshake failed for ${endpoint.host}:${endpoint.port}: ${e.message}", e)
            } catch (e: RuntimeException) {
                Log.error(TAG, "TLS handshake failed for ${endpoint.host}:${endpoint.port}", e)
                runCatching { sock.close() }
                throw IOException("TLS handshake failed for ${endpoint.host}:${endpoint.port}: ${e.message}", e)
            }
            return sock
        }

        private fun sendHandshake(
            sock: Socket,
            endpoint: WsEndpoint,
            headers: Map<String, String>,
        ): String {
            val keyBytes = ByteArray(WS_KEY_BYTES).also { secureRandom.nextBytes(it) }
            val key = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
            val expectedAccept =
                Base64.encodeToString(
                    MessageDigest.getInstance("SHA-1").digest((key + GUID).toByteArray(Charsets.US_ASCII)),
                    Base64.NO_WRAP,
                )

            val out = sock.getOutputStream()
            val writer = out.bufferedWriter(Charsets.US_ASCII)

            val nonDefaultPort =
                (endpoint.scheme == "wss" && endpoint.port != DEFAULT_WSS_PORT) ||
                    (endpoint.scheme == "ws" && endpoint.port != DEFAULT_WS_PORT)
            val hostHeader = if (nonDefaultPort) "${endpoint.host}:${endpoint.port}" else endpoint.host

            requireNoCrlf(endpoint.path, "WebSocket path")
            requireNoCrlf(hostHeader, "WebSocket host")
            headers.forEach { (k, v) ->
                requireNoCrlf(k, "WebSocket header name")
                requireNoCrlf(v, "WebSocket header value")
            }

            writer.write("GET ${endpoint.path} HTTP/1.1\r\n")
            writer.write("Host: $hostHeader\r\n")
            writer.write("Upgrade: websocket\r\n")
            writer.write("Connection: Upgrade\r\n")
            writer.write("Sec-WebSocket-Key: $key\r\n")
            writer.write("Sec-WebSocket-Version: 13\r\n")
            headers.forEach { (k, v) -> writer.write("$k: $v\r\n") }
            writer.write("\r\n")
            writer.flush()
            return expectedAccept
        }

        private fun requireNoCrlf(
            value: String,
            label: String,
        ) {
            require(!value.contains('\r') && !value.contains('\n') && !value.contains('\u0000')) {
                "Invalid control character in $label"
            }
        }

        private fun readHandshakeResponse(sock: Socket): List<String> {
            val rawIn = sock.getInputStream()
            val responseLines = readHeaderLines(rawIn)

            if (responseLines.isEmpty()) throw IOException("ws empty handshake response")
            checkHandshakeStatus(responseLines)
            return responseLines
        }

        private fun readHeaderLines(rawIn: InputStream): List<String> {
            val responseLines = mutableListOf<String>()
            val lineBuf = ByteArrayOutputStream()
            while (true) {
                val r = rawIn.read()
                if (r == -1) throw IOException("ws handshake EOF")
                lineBuf.write(r)
                if (r == '\n'.code) {
                    val line = lineBuf.toString(Charsets.US_ASCII.name()).trim()
                    lineBuf.reset()
                    if (line.isEmpty()) break
                    if (responseLines.size >= MAX_HANDSHAKE_HEADERS) {
                        throw IOException("ws too many handshake headers")
                    }
                    responseLines.add(line)
                }
                if (lineBuf.size() > MAX_HANDSHAKE_HEADER_BYTES) throw IOException("ws handshake header too long")
            }
            return responseLines
        }

        private fun checkHandshakeStatus(responseLines: List<String>) {
            val statusLine = responseLines.first()
            val statusCode = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            if (statusCode != HTTP_SWITCHING_PROTOCOLS) {
                throw WebSocketHandshakeException(
                    statusCode = statusCode,
                    message = buildHandshakeError(statusLine, responseLines),
                )
            }
        }

        private fun buildHandshakeError(
            statusLine: String,
            responseLines: List<String>,
        ): String = "ws handshake failed: $statusLine; ${responseLines.take(HANDSHAKE_ERROR_LINES)}"

        private fun parseHandshakeHeaders(responseLines: List<String>): HandshakeHeaders {
            val respHeaders = mutableMapOf<String, MutableList<String>>()
            val respHeadersLower = mutableMapOf<String, String>()
            for (i in 1 until responseLines.size) {
                val line = responseLines[i]
                val idx = line.indexOf(':')
                if (idx > 0) {
                    val k = line.substring(0, idx).trim()
                    val v = line.substring(idx + 1).trim()
                    respHeaders.getOrPut(k) { mutableListOf() }.add(v)
                    respHeadersLower[k.lowercase()] = v
                }
            }
            return HandshakeHeaders(respHeaders, respHeadersLower)
        }

        private fun checkAccept(
            respHeaders: HandshakeHeaders,
            expectedAccept: String,
        ) {
            val accept = respHeaders.lower["sec-websocket-accept"]
            if (accept == null || accept != expectedAccept) {
                Log.status(TAG, "ws accept mismatch expected=$expectedAccept got=$accept (continuing)")
            }
        }

        private fun captureHeaders(
            respHeaders: HandshakeHeaders,
            captureResponseHeaders: List<String>,
        ): Map<String, String> {
            val captured = mutableMapOf<String, String>()
            for (h in captureResponseHeaders) {
                respHeaders.lower[h.lowercase()]?.let { captured[h] = it }
                respHeaders.multi[h]?.firstOrNull()?.let { captured[h] = it }
            }
            return captured
        }
    }
}

/**
 * Convenience session wrapper exposing Flow frames like Ktor's API did.
 * Used by office OfficeSync and passwords CableTunnel.
 */
class WsSession internal constructor(
    private val client: WebSocketClient,
) {
    val incoming: Flow<WebSocketClient.WsFrame> = client.incomingFlow()
    val responseHeaders: Map<String, List<String>> get() = client.responseHeaders
    val capturedHeader: Map<String, String> get() = client.capturedHeaders

    suspend fun send(text: String) = client.send(text)

    suspend fun send(bytes: ByteArray) = client.send(bytes)

    /** Sends a PING frame. Callers that need keepalive run their own timer loop over this. */
    suspend fun ping() = client.ping()

    suspend fun close() = client.close()

    /** Hard, non-blocking teardown (see [WebSocketClient.abort]); unblocks a wedged read/write. */
    fun abort() = client.abort()
}

suspend fun webSocket(
    url: String,
    headers: Map<String, String> = emptyMap(),
    captureResponseHeaders: List<String> = emptyList(),
    sslSocketFactory: SSLSocketFactory? = null,
    useSystemTrust: Boolean = false,
    block: suspend WsSession.() -> Unit,
) {
    val c = WebSocketClient.connect(url, headers, captureResponseHeaders, sslSocketFactory, useSystemTrust)
    try {
        WsSession(c).block()
    } finally {
        // close() runs inside NonCancellable; never throw from finally or it masks block()'s exception.
        try {
            c.close()
        } catch (expected: Exception) {
            Log.dev("WebSocketClient", "ws cleanup close failed: ${expected.message}")
        }
    }
}
