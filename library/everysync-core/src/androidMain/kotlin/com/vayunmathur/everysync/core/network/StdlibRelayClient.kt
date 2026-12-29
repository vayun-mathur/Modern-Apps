package com.vayunmathur.everysync.core.network

import com.vayunmathur.everysync.core.platform.SecureStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Pure-stdlib `RelayHttpClient` over [HttpsURLConnection] + RFC 6455 [SSLSocket] WebSocket
 * with FIRST_PARTY DER pinning (ISRG X1/X2 + GTS R1-R4 for `api.maproj.org`).
 *
 * TWIN: `jvmMain/.../StdlibRelayClient.kt` is the same file for desktop JVM
 * (classloader resources + stdlib TLS/sockets are identical on both). Keep them in sync;
 * the only difference is the transport entry point class below.
 */
class StdlibRelayClient internal constructor(
    private val sslSocketFactory: SSLSocketFactory,
) : RelayHttpClient {

    override suspend fun post(url: String, jsonBody: String): RelayHttpResponse =
        withContext(Dispatchers.IO) {
            val parsed = URL(url)
            val scheme = parsed.protocol.lowercase()
            if (scheme != "https" && scheme != "http") {
                throw IOException("Unsupported relay URL scheme: ${parsed.protocol}")
            }
            val bodyBytes = jsonBody.toByteArray(Charsets.UTF_8)
            val conn =
                (parsed.openConnection() as? HttpURLConnection)
                    ?: throw IOException("Not an HTTP connection: $url")
            try {
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                conn.doInput = true
                conn.doOutput = true
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                if (conn is HttpsURLConnection) {
                    conn.sslSocketFactory = sslSocketFactory
                }
                conn.setFixedLengthStreamingMode(bodyBytes.size)
                conn.outputStream.use { it.write(bodyBytes) }
                val code = conn.responseCode
                val stream =
                    try {
                        if (code >= HTTP_ERROR_MIN) conn.errorStream ?: conn.inputStream else conn.inputStream
                    } catch (_: IOException) {
                        null
                    }
                val body = stream?.use { readBounded(it, MAX_RESPONSE_BYTES) }.orEmpty()
                RelayHttpResponse(code, body)
            } finally {
                conn.disconnect()
            }
        }

    override fun subscribe(wsUrl: String, channel: String): Flow<String> =
        callbackFlow {
            val socketRef = AtomicReference<Socket?>(null)
            val readerJob =
                launch(Dispatchers.IO) {
                    var sock: Socket? = null
                    try {
                        val endpoint = parseWsEndpoint(wsUrl)
                        sock = openWsSocket(endpoint)
                        socketRef.set(sock)
                        val input = sock.getInputStream()
                        val output = sock.getOutputStream()
                        performWsHandshake(endpoint, input, output)
                        sock.soTimeout = 0

                        val escaped = channel.replace("\\", "\\\\").replace("\"", "\\\"")
                        val subPayload = """{"t":"sub","channel":"$escaped"}""".toByteArray(Charsets.UTF_8)
                        writeWsFrame(output, OPCODE_TEXT, subPayload)

                        readWsLoop(input, output) { message -> trySend(message) }
                        close()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        close(e)
                    } catch (e: IllegalArgumentException) {
                        close(IOException("Invalid WebSocket handshake: ${e.message}", e))
                    } finally {
                        runCatching { sock?.close() }
                    }
                }
            awaitClose {
                val s = socketRef.getAndSet(null)
                runCatching {
                    if (s != null && !s.isClosed) {
                        val closePayload = byteArrayOf((CLOSE_NORMAL ushr SHIFT_8).toByte(), CLOSE_NORMAL.toByte())
                        runCatching { writeWsFrame(s.getOutputStream(), OPCODE_CLOSE, closePayload) }
                        s.close()
                    }
                }
                readerJob.cancel()
            }
        }

    private fun readBounded(
        input: InputStream,
        maxBytes: Int,
    ): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(IO_BUF_BYTES)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IOException("Relay response exceeds $maxBytes bytes")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray().toString(Charsets.UTF_8)
    }

    private data class WsEndpoint(
        val scheme: String,
        val host: String,
        val port: Int,
        val path: String,
    )

    private fun parseWsEndpoint(wsUrl: String): WsEndpoint {
        val uri = URI(wsUrl)
        val scheme = uri.scheme?.lowercase() ?: throw IOException("Missing WebSocket scheme: $wsUrl")
        if (scheme != "wss" && scheme != "ws" && scheme != "https" && scheme != "http") {
            throw IOException("Unsupported WebSocket scheme: $scheme")
        }
        val host = uri.host ?: throw IOException("Missing WebSocket host: $wsUrl")
        val secure = scheme == "wss" || scheme == "https"
        val port = if (uri.port != -1) uri.port else if (secure) DEFAULT_HTTPS_PORT else DEFAULT_HTTP_PORT
        val rawPath = uri.rawPath.takeUnless { it.isNullOrBlank() } ?: "/"
        val path = if (uri.rawQuery.isNullOrBlank()) rawPath else "$rawPath?${uri.rawQuery}"
        requireNoCrlf(host, "WebSocket host")
        requireNoCrlf(path, "WebSocket path")
        return WsEndpoint(scheme, host, port, path)
    }

    private fun openWsSocket(endpoint: WsEndpoint): Socket {
        val secure = endpoint.scheme == "wss" || endpoint.scheme == "https"
        val sock: Socket =
            if (secure) {
                val ssl =
                    sslSocketFactory.createSocket() as? SSLSocket
                        ?: throw IOException("TLS factory produced no SSLSocket for ${endpoint.host}:${endpoint.port}")
                try {
                    ssl.connect(InetSocketAddress(endpoint.host, endpoint.port), CONNECT_TIMEOUT_MS)
                    ssl.soTimeout = HANDSHAKE_TIMEOUT_MS
                    val params = ssl.sslParameters
                    params.endpointIdentificationAlgorithm = "HTTPS"
                    if (isDnsHostname(endpoint.host)) {
                        params.serverNames = listOf(SNIHostName(endpoint.host))
                    }
                    ssl.sslParameters = params
                    ssl.startHandshake()
                } catch (e: IOException) {
                    runCatching { ssl.close() }
                    throw e
                } catch (e: RuntimeException) {
                    runCatching { ssl.close() }
                    throw IOException("TLS handshake failed for ${endpoint.host}:${endpoint.port}: ${e.message}", e)
                }
                ssl
            } else {
                Socket().apply {
                    connect(InetSocketAddress(endpoint.host, endpoint.port), CONNECT_TIMEOUT_MS)
                    soTimeout = HANDSHAKE_TIMEOUT_MS
                }
            }
        sock.tcpNoDelay = true
        return sock
    }

    private fun performWsHandshake(
        endpoint: WsEndpoint,
        input: InputStream,
        output: OutputStream,
    ) {
        val keyBytes = ByteArray(WS_KEY_BYTES).also { secureRandom.nextBytes(it) }
        val key = Base64.getEncoder().encodeToString(keyBytes)
        val expectedAccept =
            Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray(Charsets.US_ASCII)),
            )

        val secure = endpoint.scheme == "wss" || endpoint.scheme == "https"
        val defaultPort = if (secure) DEFAULT_HTTPS_PORT else DEFAULT_HTTP_PORT
        val hostHeader = if (endpoint.port != defaultPort) "${endpoint.host}:${endpoint.port}" else endpoint.host

        val req =
            buildString {
                append("GET ").append(endpoint.path).append(" HTTP/1.1\r\n")
                append("Host: ").append(hostHeader).append("\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: ").append(key).append("\r\n")
                append("Sec-WebSocket-Version: 13\r\n\r\n")
            }
        synchronized(output) {
            output.write(req.toByteArray(Charsets.US_ASCII))
            output.flush()
        }

        val lines = readHandshakeLines(input)
        if (lines.isEmpty()) throw IOException("Empty WebSocket handshake response")
        val statusCode = lines.first().split(' ').getOrNull(1)?.toIntOrNull() ?: 0
        if (statusCode != HTTP_SWITCHING_PROTOCOLS) {
            throw IOException("WebSocket handshake rejected: ${lines.first()}")
        }
        val headersLower = mutableMapOf<String, String>()
        for (i in 1 until lines.size) {
            val idx = lines[i].indexOf(':')
            if (idx > 0) {
                headersLower[lines[i].substring(0, idx).trim().lowercase()] = lines[i].substring(idx + 1).trim()
            }
        }
        val accept = headersLower["sec-websocket-accept"]
        if (accept != expectedAccept) {
            throw IOException("WebSocket Sec-WebSocket-Accept mismatch")
        }
    }

    private fun readHandshakeLines(input: InputStream): List<String> {
        val lines = mutableListOf<String>()
        val lineBuf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException("EOF during WebSocket handshake")
            lineBuf.write(b)
            if (b == '\n'.code) {
                val line = lineBuf.toByteArray().toString(Charsets.US_ASCII).trim()
                lineBuf.reset()
                if (line.isEmpty()) return lines
                if (lines.size >= MAX_HANDSHAKE_HEADERS) throw IOException("Too many WebSocket handshake headers")
                lines += line
            }
            if (lineBuf.size() > MAX_HANDSHAKE_LINE_BYTES) throw IOException("WebSocket handshake header too long")
        }
    }

    private fun readWsLoop(
        input: InputStream,
        output: OutputStream,
        onMessage: (String) -> Unit,
    ) {
        var fragmentOpcode: Int? = null
        val fragmentBuf = ByteArrayOutputStream()

        while (true) {
            val b1 = input.read()
            if (b1 < 0) return
            val b2 = input.read()
            if (b2 < 0) return

            val fin = (b1 and FIN_BIT) != 0
            val opcode = b1 and OPCODE_MASK
            val masked = (b2 and MASK_BIT) != 0
            val payloadLen = readWsLength(input, b2 and PAYLOAD_LEN_MASK)
            if (payloadLen < 0 || payloadLen > MAX_WS_PAYLOAD_BYTES) {
                throw IOException("WebSocket frame too large: $payloadLen")
            }
            val maskKey = if (masked) readExact(input, MASK_KEY_BYTES) else null
            val payload = readExact(input, payloadLen.toInt())
            if (maskKey != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i % MASK_KEY_BYTES].toInt()).toByte()
                }
            }

            when (opcode) {
                OPCODE_CLOSE -> {
                    val closePayload = byteArrayOf((CLOSE_NORMAL ushr SHIFT_8).toByte(), CLOSE_NORMAL.toByte())
                    runCatching { writeWsFrame(output, OPCODE_CLOSE, closePayload) }
                    return
                }
                OPCODE_PING -> writeWsFrame(output, OPCODE_PONG, payload)
                OPCODE_PONG -> Unit
                OPCODE_TEXT, OPCODE_BINARY -> {
                    if (fin) {
                        onMessage(payload.toString(Charsets.UTF_8))
                    } else {
                        fragmentOpcode = opcode
                        fragmentBuf.reset()
                        fragmentBuf.write(payload)
                    }
                }
                OPCODE_CONTINUATION -> {
                    if (fragmentOpcode == null) {
                        onMessage(payload.toString(Charsets.UTF_8))
                    } else {
                        if (fragmentBuf.size().toLong() + payload.size > MAX_WS_PAYLOAD_BYTES) {
                            throw IOException("Fragmented WebSocket message too large")
                        }
                        fragmentBuf.write(payload)
                        if (fin) {
                            onMessage(fragmentBuf.toByteArray().toString(Charsets.UTF_8))
                            fragmentOpcode = null
                            fragmentBuf.reset()
                        }
                    }
                }
            }
        }
    }

    private fun readWsLength(
        input: InputStream,
        marker: Int,
    ): Long =
        when {
            marker < PAYLOAD_LEN_16 -> marker.toLong()
            marker == PAYLOAD_LEN_16 -> {
                val b = readExact(input, 2)
                ((b[0].toLong() and BYTE_MASK_LONG) shl SHIFT_8) or (b[1].toLong() and BYTE_MASK_LONG)
            }
            else -> ByteBuffer.wrap(readExact(input, LENGTH_64_BYTES)).long
        }

    private fun readExact(
        input: InputStream,
        count: Int,
    ): ByteArray {
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            val n = input.read(buf, off, count - off)
            if (n < 0) throw EOFException("Truncated WebSocket frame")
            off += n
        }
        return buf
    }

    private fun writeWsFrame(
        output: OutputStream,
        opcode: Int,
        payload: ByteArray,
    ) {
        val maskKey = ByteArray(MASK_KEY_BYTES).also { secureRandom.nextBytes(it) }
        val out = ByteArrayOutputStream(payload.size + WS_FRAME_OVERHEAD)
        out.write((FIN_BIT or opcode) and BYTE_MASK)
        val len = payload.size
        when {
            len < PAYLOAD_LEN_16 -> out.write(MASK_BIT or len)
            len <= PAYLOAD_16_MAX -> {
                out.write(MASK_BIT or PAYLOAD_LEN_16)
                out.write((len ushr SHIFT_8) and BYTE_MASK)
                out.write(len and BYTE_MASK)
            }
            else -> {
                out.write(MASK_BIT or PAYLOAD_LEN_64)
                out.write(ByteBuffer.allocate(LENGTH_64_BYTES).putLong(len.toLong()).array())
            }
        }
        out.write(maskKey)
        for (i in payload.indices) {
            out.write((payload[i].toInt() xor maskKey[i % MASK_KEY_BYTES].toInt()) and BYTE_MASK)
        }
        synchronized(output) {
            output.write(out.toByteArray())
            output.flush()
        }
    }

    private fun requireNoCrlf(
        value: String,
        label: String,
    ) {
        require(!value.contains('\r') && !value.contains('\n') && !value.contains('\u0000')) {
            "Invalid control character in $label"
        }
    }

    private fun isDnsHostname(host: String): Boolean {
        if (host.isEmpty() || host.contains(':')) return false
        return !host.all { it.isDigit() || it == '.' }
    }

    companion object {
        private val secureRandom = SecureRandom()
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val HANDSHAKE_TIMEOUT_MS = 30_000
        private const val HTTP_ERROR_MIN = 400
        private const val HTTP_SWITCHING_PROTOCOLS = 101
        private const val DEFAULT_HTTPS_PORT = 443
        private const val DEFAULT_HTTP_PORT = 80
        private const val IO_BUF_BYTES = 8 * 1024
        private const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024
        private const val MAX_WS_PAYLOAD_BYTES = 16L * 1024 * 1024
        private const val MAX_HANDSHAKE_HEADERS = 256
        private const val MAX_HANDSHAKE_LINE_BYTES = 8192
        private const val WS_KEY_BYTES = 16
        private const val WS_FRAME_OVERHEAD = 14
        private const val FIN_BIT = 0x80
        private const val MASK_BIT = 0x80
        private const val OPCODE_MASK = 0x0F
        private const val PAYLOAD_LEN_MASK = 0x7F
        private const val PAYLOAD_LEN_16 = 126
        private const val PAYLOAD_LEN_64 = 127
        private const val PAYLOAD_16_MAX = 0xFFFF
        private const val MASK_KEY_BYTES = 4
        private const val LENGTH_64_BYTES = 8
        private const val BYTE_MASK = 0xFF
        private const val BYTE_MASK_LONG = 0xFFL
        private const val SHIFT_8 = 8
        private const val OPCODE_CONTINUATION = 0x0
        private const val OPCODE_TEXT = 0x1
        private const val OPCODE_BINARY = 0x2
        private const val OPCODE_CLOSE = 0x8
        private const val OPCODE_PING = 0x9
        private const val OPCODE_PONG = 0xA
        private const val CLOSE_NORMAL = 1000

        /** Builds a pinned client: FIRST_PARTY DERs from classloader resources + system issuers. */
        fun pinned(): StdlibRelayClient {
            val pins = FirstPartyPins.fileNames.mapNotNull { name -> loadResource("ca/$name") }
            val trustManager = FirstPartyPins.trustManager(pins)
            val sslContext =
                SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf(trustManager), null)
                }
            return StdlibRelayClient(sslContext.socketFactory)
        }

        private fun loadResource(path: String): ByteArray? =
            runCatching {
                StdlibRelayClient::class.java.classLoader?.getResourceAsStream(path)?.use { it.readBytes() }
            }.getOrNull()
    }
}

/**
 * FIRST_PARTY pinning roots (ISRG X1/X2 + GTS R1-R4) for `api.maproj.org`.
 * Copied by `syncCaResources` into `src/commonMain/resources/ca/`.
 */
object FirstPartyPins {
    val fileNames =
        listOf(
            "isrgrootx1.der",
            "isrgrootx2.der",
            "gts-root-r1.der",
            "gts-root-r2.der",
            "gts-root-r3.der",
            "gts-root-r4.der",
        )

    /**
     * Builds a trust manager over the pinned roots plus system issuers
     * (rotation headroom — a freshly rotated relay cert chains to a public
     * root while pins catch up). When [pinnedDer] is empty (resources missing
     * from the AAR), falls back to system trust rather than failing closed
     * at the TLS layer — the relay is untrusted anyway; E2EE does not depend
     * on TLS.
     */
    fun trustManager(pinnedDer: List<ByteArray>): X509TrustManager {
        val cf = CertificateFactory.getInstance("X.509")
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        pinnedDer.forEachIndexed { idx, der ->
            val cert = cf.generateCertificate(ByteArrayInputStream(der)) as X509Certificate
            ks.setCertificateEntry("pin-$idx", cert)
        }
        TrustManagerFactory
            .getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(null as KeyStore?) }
            .trustManagers
            .filterIsInstance<X509TrustManager>()
            .flatMap { it.acceptedIssuers.toList() }
            .forEachIndexed { idx, cert -> ks.setCertificateEntry("system-$idx", cert) }
        val tmf =
            TrustManagerFactory
                .getInstance(TrustManagerFactory.getDefaultAlgorithm())
                .apply { init(ks) }
        return tmf.trustManagers.first { it is X509TrustManager } as X509TrustManager
    }
}

/** Android entry point: pinned transport over the caller's store + production PQC. */
class AndroidRelayTransport(
    store: SecureStore,
    crypto: PqcCrypto = AndroidPqcCrypto(),
    private val http: RelayHttpClient = StdlibRelayClient.pinned(),
) : SharedRelayTransport(store, crypto) {
    override fun client(): RelayHttpClient = http
}
