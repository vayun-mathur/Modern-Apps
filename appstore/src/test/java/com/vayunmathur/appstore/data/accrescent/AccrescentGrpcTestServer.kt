package com.vayunmathur.appstore.data.accrescent

import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.RawResponse
import com.vayunmathur.library.network.TrustBundle
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

internal data class GrpcTestRequest(
    val path: String,
    val headers: Map<String, String>,
    val payload: ByteArray,
)

internal sealed interface GrpcTestResponse {
    data class Ok(
        val payload: ByteArray,
        val gzip: Boolean = false,
        val contentType: String = "application/grpc",
    ) : GrpcTestResponse

    data class ErrorInTrailers(
        val code: Int,
        val message: String,
    ) : GrpcTestResponse

    data class TrailersOnlyError(
        val code: Int,
        val message: String,
    ) : GrpcTestResponse
}

/** Hermetic offline [AccrescentApi] whose transport always throws [IOException]. */
internal fun offlineAccrescentApi(): AccrescentApi =
    AccrescentApi { _, _, _ -> throw IOException("offline test double") }

/**
 * In-memory [GrpcHttpTransport] that speaks real gRPC LPM framing and HTTP/2 trailers without
 * opening a socket, for ViewModel / InstallCoordinator tests.
 */
internal fun fakeGrpcTransport(
    handler: suspend (method: String, requestPayload: ByteArray) -> GrpcTestResponse,
): GrpcHttpTransport =
    GrpcHttpTransport { url, _, body ->
        val method = url.substringAfterLast('/')
        val reqPayload = GrpcHttp2Client.decodeLpm(body, grpcEncoding = null)
        when (val resp = handler(method, reqPayload)) {
            is GrpcTestResponse.Ok -> {
                val framed = frameResponse(resp.payload, resp.gzip)
                val headers =
                    buildMap {
                        put("content-type", listOf(resp.contentType))
                        if (resp.gzip) put("grpc-encoding", listOf("gzip"))
                    }
                RawResponse(
                    status = 200,
                    statusMessage = "OK",
                    bytes = framed,
                    headers = headers,
                    url = url,
                    trailers = mapOf("grpc-status" to listOf("0")),
                )
            }
            is GrpcTestResponse.ErrorInTrailers ->
                RawResponse(
                    status = 200,
                    statusMessage = "OK",
                    bytes = ByteArray(0),
                    headers = mapOf("content-type" to listOf("application/grpc")),
                    url = url,
                    trailers =
                        mapOf(
                            "grpc-status" to listOf(resp.code.toString()),
                            "grpc-message" to listOf(percentEncodeGrpcMessage(resp.message)),
                        ),
                )
            is GrpcTestResponse.TrailersOnlyError ->
                RawResponse(
                    status = 200,
                    statusMessage = "OK",
                    bytes = ByteArray(0),
                    headers =
                        mapOf(
                            "content-type" to listOf("application/grpc"),
                            "grpc-status" to listOf(resp.code.toString()),
                            "grpc-message" to listOf(percentEncodeGrpcMessage(resp.message)),
                        ),
                    url = url,
                    trailers = emptyMap(),
                )
        }
    }

internal fun frameResponse(
    payload: ByteArray,
    gzip: Boolean,
): ByteArray {
    if (!gzip) return GrpcHttp2Client.encodeLpm(payload)
    val gzOut = ByteArrayOutputStream()
    GZIPOutputStream(gzOut).use { it.write(payload) }
    val compressed = gzOut.toByteArray()
    val out = ByteArray(5 + compressed.size)
    out[0] = 1
    val len = compressed.size
    out[1] = ((len ushr 24) and 0xFF).toByte()
    out[2] = ((len ushr 16) and 0xFF).toByte()
    out[3] = ((len ushr 8) and 0xFF).toByte()
    out[4] = (len and 0xFF).toByte()
    System.arraycopy(compressed, 0, out, 5, len)
    return out
}

internal fun percentEncodeGrpcMessage(message: String): String {
    val bytes = message.toByteArray(Charsets.UTF_8)
    val sb = StringBuilder(bytes.size)
    for (b in bytes) {
        val v = b.toInt() and 0xFF
        if (v in 0x20..0x7E && v != '%'.code) {
            sb.append(v.toChar())
        } else {
            sb.append('%')
            sb.append("0123456789ABCDEF"[v ushr 4])
            sb.append("0123456789ABCDEF"[v and 0x0F])
        }
    }
    return sb.toString()
}

/**
 * Real loopback TLS + ALPN `"h2"` HTTP/2 gRPC server for verifying [AccrescentApi] and
 * [GrpcHttp2Client] end-to-end through [NetworkClient.execute] (`PooledHttpEngine` +
 * `Http2Connection` + `Http2Stream` trailers).
 */
internal class AccrescentGrpcTestServer(
    private val handler: (GrpcTestRequest) -> GrpcTestResponse,
) : AutoCloseable {
    private val tls = LoopbackTls.create()
    private val serverSocket: SSLServerSocket =
        tls.serverContext.serverSocketFactory.createServerSocket(
            0,
            16,
            InetAddress.getByName("127.0.0.1"),
        ) as SSLServerSocket

    val baseUrl: String get() = "https://127.0.0.1:${serverSocket.localPort}"
    val acceptedConnections = AtomicInteger(0)

    private var acceptThread: Thread? = null

    fun start() {
        NetworkClient.initWithFactory(tls.clientFactory, tls.clientTrustManager, TrustBundle.FIRST_PARTY)
        acceptThread =
            thread(isDaemon = true, name = "test-grpc-h2-accept") {
                while (!serverSocket.isClosed) {
                    val sock = runCatching { serverSocket.accept() as SSLSocket }.getOrNull() ?: break
                    acceptedConnections.incrementAndGet()
                    thread(isDaemon = true, name = "test-grpc-h2-conn") {
                        runCatching { sock.use(::serveConnection) }
                    }
                }
            }
    }

    override fun close() {
        runCatching { serverSocket.close() }
        acceptThread?.join(2_000)
        NetworkClient.initWithFactory(null)
    }

    private fun serveConnection(sock: SSLSocket) {
        sock.setHandshakeApplicationProtocolSelector { _, clientProtos ->
            if ("h2" in clientProtos) "h2" else ""
        }
        sock.startHandshake()
        val input = sock.getInputStream()
        val output = sock.getOutputStream()
        val writeLock = Any()

        val preface = readExact(input, CLIENT_PREFACE.size)
        if (!preface.contentEquals(CLIENT_PREFACE)) throw IOException("Bad HTTP/2 client preface")

        val settingsPayload = byteArrayOf(0, 3, 0, 0, 0, 64) // MAX_CONCURRENT_STREAMS = 64
        synchronized(writeLock) {
            writeFrame(output, TYPE_SETTINGS, 0, 0, settingsPayload)
        }

        val hpack = MinimalHpackDecoder()
        val streamHeaders = HashMap<Int, Map<String, String>>()
        val streamBodies = HashMap<Int, ByteArrayOutputStream>()

        while (!sock.isClosed) {
            val frame = readFrame(input) ?: break
            when (frame.type) {
                TYPE_SETTINGS ->
                    if ((frame.flags and FLAG_ACK) == 0) {
                        synchronized(writeLock) { writeFrame(output, TYPE_SETTINGS, FLAG_ACK, 0, ByteArray(0)) }
                    }
                TYPE_PING ->
                    if ((frame.flags and FLAG_ACK) == 0) {
                        synchronized(writeLock) { writeFrame(output, TYPE_PING, FLAG_ACK, 0, frame.payload) }
                    }
                TYPE_HEADERS -> {
                    val decoded = hpack.decode(frame.payload)
                    streamHeaders[frame.streamId] = decoded
                    streamBodies.putIfAbsent(frame.streamId, ByteArrayOutputStream())
                    if ((frame.flags and FLAG_END_STREAM) != 0) {
                        dispatchStream(frame.streamId, streamHeaders, streamBodies, output, writeLock)
                    }
                }
                TYPE_DATA -> {
                    streamBodies.getOrPut(frame.streamId) { ByteArrayOutputStream() }.write(frame.payload)
                    if ((frame.flags and FLAG_END_STREAM) != 0) {
                        dispatchStream(frame.streamId, streamHeaders, streamBodies, output, writeLock)
                    }
                }
                TYPE_GOAWAY -> break
            }
        }
    }

    private fun dispatchStream(
        streamId: Int,
        streamHeaders: MutableMap<Int, Map<String, String>>,
        streamBodies: MutableMap<Int, ByteArrayOutputStream>,
        output: OutputStream,
        writeLock: Any,
    ) {
        val headers = streamHeaders.remove(streamId).orEmpty()
        val rawBody = streamBodies.remove(streamId)?.toByteArray() ?: ByteArray(0)
        val path = headers[":path"].orEmpty()
        val reqPayload =
            if (rawBody.size >= 5) GrpcHttp2Client.decodeLpm(rawBody, headers["grpc-encoding"]) else ByteArray(0)
        val response = handler(GrpcTestRequest(path, headers, reqPayload))
        synchronized(writeLock) {
            when (response) {
                is GrpcTestResponse.Ok -> {
                    val headFields =
                        buildList {
                            add(":status" to "200")
                            add("content-type" to response.contentType)
                            if (response.gzip) add("grpc-encoding" to "gzip")
                        }
                    writeFrame(output, TYPE_HEADERS, FLAG_END_HEADERS, streamId, encodeLiteralHeaders(headFields))
                    val framed = frameResponse(response.payload, response.gzip)
                    writeFrame(output, TYPE_DATA, 0, streamId, framed)
                    val trailers = listOf("grpc-status" to "0")
                    writeFrame(
                        output,
                        TYPE_HEADERS,
                        FLAG_END_HEADERS or FLAG_END_STREAM,
                        streamId,
                        encodeLiteralHeaders(trailers),
                    )
                }
                is GrpcTestResponse.ErrorInTrailers -> {
                    val headFields = listOf(":status" to "200", "content-type" to "application/grpc")
                    writeFrame(output, TYPE_HEADERS, FLAG_END_HEADERS, streamId, encodeLiteralHeaders(headFields))
                    val trailers =
                        listOf(
                            "grpc-status" to response.code.toString(),
                            "grpc-message" to percentEncodeGrpcMessage(response.message),
                        )
                    writeFrame(
                        output,
                        TYPE_HEADERS,
                        FLAG_END_HEADERS or FLAG_END_STREAM,
                        streamId,
                        encodeLiteralHeaders(trailers),
                    )
                }
                is GrpcTestResponse.TrailersOnlyError -> {
                    val headOnly =
                        listOf(
                            ":status" to "200",
                            "content-type" to "application/grpc",
                            "grpc-status" to response.code.toString(),
                            "grpc-message" to percentEncodeGrpcMessage(response.message),
                        )
                    writeFrame(
                        output,
                        TYPE_HEADERS,
                        FLAG_END_HEADERS or FLAG_END_STREAM,
                        streamId,
                        encodeLiteralHeaders(headOnly),
                    )
                }
            }
        }
    }

    private data class RawFrame(
        val type: Int,
        val flags: Int,
        val streamId: Int,
        val payload: ByteArray,
    )

    private fun readFrame(input: InputStream): RawFrame? {
        val hdr = ByteArray(9)
        val first = input.read()
        if (first < 0) return null
        hdr[0] = first.toByte()
        readInto(input, hdr, 1, 8)
        val len = ((hdr[0].toInt() and 0xFF) shl 16) or ((hdr[1].toInt() and 0xFF) shl 8) or (hdr[2].toInt() and 0xFF)
        val type = hdr[3].toInt() and 0xFF
        val flags = hdr[4].toInt() and 0xFF
        val streamId =
            ((hdr[5].toInt() and 0x7F) shl 24) or
                ((hdr[6].toInt() and 0xFF) shl 16) or
                ((hdr[7].toInt() and 0xFF) shl 8) or
                (hdr[8].toInt() and 0xFF)
        val payload = readExact(input, len)
        return RawFrame(type, flags, streamId, payload)
    }

    private fun writeFrame(
        output: OutputStream,
        type: Int,
        flags: Int,
        streamId: Int,
        payload: ByteArray,
    ) {
        val len = payload.size
        val hdr =
            byteArrayOf(
                ((len ushr 16) and 0xFF).toByte(),
                ((len ushr 8) and 0xFF).toByte(),
                (len and 0xFF).toByte(),
                type.toByte(),
                flags.toByte(),
                ((streamId ushr 24) and 0x7F).toByte(),
                ((streamId ushr 16) and 0xFF).toByte(),
                ((streamId ushr 8) and 0xFF).toByte(),
                (streamId and 0xFF).toByte(),
            )
        output.write(hdr)
        if (len > 0) output.write(payload)
        output.flush()
    }

    private fun encodeLiteralHeaders(fields: List<Pair<String, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((k, v) in fields) {
            out.write(0x00) // Literal Header Field without Indexing, new name
            writeHpackString(out, k)
            writeHpackString(out, v)
        }
        return out.toByteArray()
    }

    private fun writeHpackString(
        out: ByteArrayOutputStream,
        s: String,
    ) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        writeHpackInt(out, bytes.size, 7, 0)
        out.write(bytes)
    }

    private fun writeHpackInt(
        out: ByteArrayOutputStream,
        value: Int,
        prefixBits: Int,
        mask: Int,
    ) {
        val maxPrefix = (1 shl prefixBits) - 1
        if (value < maxPrefix) {
            out.write(mask or value)
            return
        }
        out.write(mask or maxPrefix)
        var rem = value - maxPrefix
        while (rem >= 0x80) {
            out.write((rem and 0x7F) or 0x80)
            rem = rem ushr 7
        }
        out.write(rem)
    }

    private fun readExact(
        input: InputStream,
        count: Int,
    ): ByteArray {
        val buf = ByteArray(count)
        readInto(input, buf, 0, count)
        return buf
    }

    private fun readInto(
        input: InputStream,
        buf: ByteArray,
        offset: Int,
        count: Int,
    ) {
        var pos = offset
        val end = offset + count
        while (pos < end) {
            val n = input.read(buf, pos, end - pos)
            if (n < 0) throw EOFException("Unexpected EOF")
            pos += n
        }
    }

    private companion object {
        val CLIENT_PREFACE: ByteArray = "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".toByteArray(Charsets.US_ASCII)
        const val TYPE_DATA = 0x0
        const val TYPE_HEADERS = 0x1
        const val TYPE_SETTINGS = 0x4
        const val TYPE_PING = 0x6
        const val TYPE_GOAWAY = 0x7
        const val FLAG_END_STREAM = 0x1
        const val FLAG_ACK = 0x1
        const val FLAG_END_HEADERS = 0x4
    }
}

/** Minimal RFC 7541 HPACK decoder (static + dynamic table + Appendix B canonical Huffman). */
private class MinimalHpackDecoder {
    private val dynamicTable = ArrayDeque<Pair<String, String>>()
    private var maxDynamicSize = 4096
    private var currentDynamicSize = 0

    fun decode(block: ByteArray): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var pos = 0

        fun readInt(prefixBits: Int): Int {
            val mask = (1 shl prefixBits) - 1
            var v = block[pos++].toInt() and mask
            if (v < mask) return v
            var shift = 0
            while (true) {
                val b = block[pos++].toInt() and 0xFF
                v += (b and 0x7F) shl shift
                if ((b and 0x80) == 0) return v
                shift += 7
            }
        }

        fun readStr(): String {
            val huffman = (block[pos].toInt() and 0x80) != 0
            val len = readInt(7)
            val raw = block.copyOfRange(pos, pos + len)
            pos += len
            val decoded = if (huffman) TestHuffman.decode(raw) else raw
            return decoded.toString(Charsets.UTF_8)
        }

        fun lookup(index: Int): Pair<String, String> =
            if (index <= STATIC_TABLE.size) {
                STATIC_TABLE[index - 1]
            } else {
                dynamicTable[index - STATIC_TABLE.size - 1]
            }

        fun insertDynamic(entry: Pair<String, String>) {
            val entrySize = entry.first.length + entry.second.length + 32
            if (entrySize > maxDynamicSize) {
                dynamicTable.clear()
                currentDynamicSize = 0
                return
            }
            while (currentDynamicSize + entrySize > maxDynamicSize && dynamicTable.isNotEmpty()) {
                val removed = dynamicTable.removeLast()
                currentDynamicSize -= (removed.first.length + removed.second.length + 32)
            }
            dynamicTable.addFirst(entry)
            currentDynamicSize += entrySize
        }

        while (pos < block.size) {
            val b = block[pos].toInt() and 0xFF
            when {
                (b and 0x80) != 0 -> {
                    val (k, v) = lookup(readInt(7))
                    result[k] = v
                }
                (b and 0xC0) == 0x40 -> {
                    val idx = readInt(6)
                    val name = if (idx == 0) readStr() else lookup(idx).first
                    val value = readStr()
                    result[name] = value
                    insertDynamic(name to value)
                }
                (b and 0xE0) == 0x20 -> {
                    maxDynamicSize = readInt(5)
                    while (currentDynamicSize > maxDynamicSize && dynamicTable.isNotEmpty()) {
                        val removed = dynamicTable.removeLast()
                        currentDynamicSize -= (removed.first.length + removed.second.length + 32)
                    }
                }
                else -> {
                    val idx = readInt(4)
                    val name = if (idx == 0) readStr() else lookup(idx).first
                    val value = readStr()
                    result[name] = value
                }
            }
        }
        return result
    }

    private companion object {
        val STATIC_TABLE: Array<Pair<String, String>> =
            arrayOf(
                ":authority" to "",
                ":method" to "GET",
                ":method" to "POST",
                ":path" to "/",
                ":path" to "/index.html",
                ":scheme" to "http",
                ":scheme" to "https",
                ":status" to "200",
                ":status" to "204",
                ":status" to "206",
                ":status" to "304",
                ":status" to "400",
                ":status" to "404",
                ":status" to "500",
                "accept-charset" to "",
                "accept-encoding" to "gzip, deflate",
                "accept-language" to "",
                "accept-ranges" to "",
                "accept" to "",
                "access-control-allow-origin" to "",
                "age" to "",
                "allow" to "",
                "authorization" to "",
                "cache-control" to "",
                "content-disposition" to "",
                "content-encoding" to "",
                "content-language" to "",
                "content-length" to "",
                "content-location" to "",
                "content-range" to "",
                "content-type" to "",
                "cookie" to "",
                "date" to "",
                "etag" to "",
                "expect" to "",
                "expires" to "",
                "from" to "",
                "host" to "",
                "if-match" to "",
                "if-modified-since" to "",
                "if-none-match" to "",
                "if-range" to "",
                "if-unmodified-since" to "",
                "last-modified" to "",
                "link" to "",
                "location" to "",
                "max-forwards" to "",
                "proxy-authenticate" to "",
                "proxy-authorization" to "",
                "range" to "",
                "referer" to "",
                "refresh" to "",
                "retry-after" to "",
                "server" to "",
                "set-cookie" to "",
                "strict-transport-security" to "",
                "transfer-encoding" to "",
                "user-agent" to "",
                "vary" to "",
                "via" to "",
                "www-authenticate" to "",
            )
    }
}

private object TestHuffman {
    private class Node {
        var zero: Node? = null
        var one: Node? = null
        var symbol: Int = -1
    }

    private val lengths: IntArray =
        (
            "13,23,28,28,28,28,28,28,28,24,30,28,28,30,28,28," +
                "28,28,28,28,28,28,30,28,28,28,28,28,28,28,28,28," +
                "6,10,10,12,13,6,8,11,10,10,8,11,8,6,6,6," +
                "5,5,5,6,6,6,6,6,6,6,7,8,15,6,12,10," +
                "13,6,7,7,7,7,7,7,7,7,7,7,7,7,7,7," +
                "7,7,7,7,7,7,7,7,8,7,8,13,19,13,14,6," +
                "15,5,6,5,6,5,6,6,6,5,7,7,6,6,6,5," +
                "6,7,6,5,5,6,7,7,7,7,7,15,11,14,13,28," +
                "20,22,20,20,22,22,22,23,22,23,23,23,23,23,24,23," +
                "24,24,22,23,24,23,23,23,23,21,22,23,22,23,23,24," +
                "22,21,20,22,22,23,23,21,23,22,22,24,21,22,23,23," +
                "21,21,22,21,23,22,23,23,20,22,22,22,23,22,22,23," +
                "26,26,20,19,22,23,22,25,26,26,26,27,27,26,24,25," +
                "19,21,26,27,27,26,27,24,21,21,26,26,28,27,27,27," +
                "20,24,20,21,22,21,21,23,22,22,25,25,24,24,26,23," +
                "26,27,26,26,27,27,27,27,27,28,27,27,27,27,27,26"
        ).split(',').map { it.toInt() }.toIntArray()

    private val root = Node()

    init {
        var code = 0
        var prevLen = 0
        for (bitLen in 1..30) {
            if (prevLen > 0) code = code shl (bitLen - prevLen)
            prevLen = bitLen
            for (sym in 0 until 256) {
                if (lengths[sym] == bitLen) {
                    var node = root
                    for (shift in (bitLen - 1) downTo 0) {
                        val bit = (code ushr shift) and 1
                        node =
                            if (bit == 0) {
                                node.zero ?: Node().also { node.zero = it }
                            } else {
                                node.one ?: Node().also { node.one = it }
                            }
                    }
                    node.symbol = sym
                    code++
                }
            }
        }
    }

    fun decode(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(bytes.size * 2)
        var node = root
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            for (shift in 7 downTo 0) {
                val bit = (v ushr shift) and 1
                node = (if (bit == 0) node.zero else node.one) ?: throw IOException("Invalid Huffman bit")
                if (node.symbol >= 0) {
                    out.write(node.symbol)
                    node = root
                }
            }
        }
        return out.toByteArray()
    }
}

private class LoopbackTls(
    val serverContext: SSLContext,
    val clientFactory: SSLSocketFactory,
    val clientTrustManager: X509TrustManager,
) {
    companion object {
        fun create(): LoopbackTls {
            val kpg = KeyPairGenerator.getInstance("EC")
            val rng = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(42L) }
            kpg.initialize(ECGenParameterSpec("secp256r1"), rng)
            val kp = kpg.generateKeyPair()
            val cert = buildSelfSignedX509(kp, byteArrayOf(127, 0, 0, 1))

            val pass = "test".toCharArray()
            val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
            ks.setKeyEntry("server", kp.private, pass, arrayOf(cert))
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(ks, pass)
            val serverCtx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }

            val ts = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
            ts.setCertificateEntry("ca", cert)
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(ts)
            val tm = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
            val clientCtx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
            return LoopbackTls(serverCtx, clientCtx.socketFactory, tm)
        }

        private fun buildSelfSignedX509(
            kp: KeyPair,
            ipSan: ByteArray,
        ): X509Certificate {
            val oidEcdsa = byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x04, 0x03, 0x02)
            val sigAlg = derSeq(derTag(0x06, oidEcdsa))
            val version = derTag(0xA0, derTag(0x02, byteArrayOf(2)))
            val serial = derTag(0x02, byteArrayOf(1))
            val cnAttr = derSeq(derTag(0x06, byteArrayOf(0x55, 0x04, 0x03)), derTag(0x0C, "127.0.0.1".toByteArray()))
            val name = derSeq(derTag(0x31, cnAttr))
            val validity =
                derSeq(
                    derTag(0x17, "200101000000Z".toByteArray(Charsets.US_ASCII)),
                    derTag(0x18, "20991231235959Z".toByteArray(Charsets.US_ASCII)),
                )
            val bcExt =
                derSeq(
                    derTag(0x06, byteArrayOf(0x55, 0x1d, 0x13)),
                    byteArrayOf(0x01, 0x01, 0xFF.toByte()),
                    derTag(0x04, derSeq(byteArrayOf(0x01, 0x01, 0xFF.toByte()))),
                )
            val sanExt =
                derSeq(
                    derTag(0x06, byteArrayOf(0x55, 0x1d, 0x11)),
                    derTag(0x04, derTag(0x30, derTag(0x87, ipSan))),
                )
            val extensions = derTag(0xA3, derSeq(bcExt, sanExt))
            val tbs = derSeq(version, serial, sigAlg, name, validity, name, kp.public.encoded, extensions)

            val signer = Signature.getInstance("SHA256withECDSA")
            signer.initSign(kp.private)
            signer.update(tbs)
            val bitString = derTag(0x03, byteArrayOf(0x00) + signer.sign())
            val fullDer = derSeq(tbs, sigAlg, bitString)
            val cf = CertificateFactory.getInstance("X.509")
            return cf.generateCertificate(ByteArrayInputStream(fullDer)) as X509Certificate
        }

        private fun derSeq(vararg parts: ByteArray): ByteArray {
            val body = ByteArrayOutputStream()
            for (p in parts) body.write(p)
            return derTag(0x30, body.toByteArray())
        }

        private fun derTag(
            tag: Int,
            content: ByteArray,
        ): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(tag)
            val len = content.size
            when {
                len < 128 -> out.write(len)
                len < 256 -> {
                    out.write(0x81)
                    out.write(len)
                }
                else -> {
                    out.write(0x82)
                    out.write((len ushr 8) and 0xFF)
                    out.write(len and 0xFF)
                }
            }
            out.write(content)
            return out.toByteArray()
        }
    }
}
