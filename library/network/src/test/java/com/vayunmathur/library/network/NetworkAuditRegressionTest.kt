package com.vayunmathur.library.network

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class NetworkAuditRegressionTest {
    @AfterTest
    fun tearDown() {
        NetworkClient.initWithFactory(null)
        StaticMirror.transport = null
        PooledHttpEngine.USE_POOLED_ENGINE = true
        PooledHttpEngine.resetForTests()
    }

    @Test
    fun crossOriginRedirectStripsSensitiveHeadersAndKeepsSameOrigin() {
        val headers =
            mapOf(
                "Authorization" to "Bearer secret",
                "Proxy-Authorization" to "Basic abc",
                "Cookie" to "sid=123",
                "X-Trace" to "keep-me",
                "Content-Type" to "application/json",
            )
        val cross =
            HttpUrlEngine.sanitizeRedirectHeaders(
                headers,
                fromUrl = "https://a.example/start",
                toUrl = "https://b.example/next",
            )
        assertFalse("Authorization" in cross)
        assertFalse("Proxy-Authorization" in cross)
        assertFalse("Cookie" in cross)
        assertEquals("keep-me", cross["X-Trace"])

        val downgrade =
            HttpUrlEngine.sanitizeRedirectHeaders(
                headers,
                fromUrl = "https://a.example/start",
                toUrl = "http://a.example/next",
            )
        assertFalse("Authorization" in downgrade)
        assertFalse("Cookie" in downgrade)

        val same =
            HttpUrlEngine.sanitizeRedirectHeaders(
                headers,
                fromUrl = "https://a.example:443/start",
                toUrl = "https://a.example/next",
                stripBodyHeaders = true,
            )
        assertEquals("Bearer secret", same["Authorization"])
        assertEquals("sid=123", same["Cookie"])
        assertFalse("Content-Type" in same)
    }

    @Test
    fun crossPortRedirectStripsAuthorizationOverHttp() =
        runBlocking {
            val target = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val source = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val seenAuth = AtomicReference<String?>(null)
            val seenTrace = AtomicReference<String?>(null)
            val seenMethod = AtomicReference<String?>(null)
            target.createContext("/land") { ex ->
                seenAuth.set(ex.requestHeaders.getFirst("Authorization"))
                seenTrace.set(ex.requestHeaders.getFirst("X-Trace"))
                seenMethod.set(ex.requestMethod)
                ex.sendResponseHeaders(200, 2)
                ex.responseBody.use { it.write("ok".toByteArray()) }
            }
            source.createContext("/go") { ex ->
                ex.requestBody.use { it.readBytes() }
                ex.responseHeaders.add("Location", "http://127.0.0.1:${target.address.port}/land")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            target.start()
            source.start()
            try {
                val resp =
                    NetworkClient.performRequest(
                        url = "http://127.0.0.1:${source.address.port}/go",
                        method = "POST",
                        headers = mapOf("Authorization" to "Bearer secret", "X-Trace" to "ok"),
                        body = "payload",
                    )
                assertEquals(200, resp.status)
                assertNull(seenAuth.get(), "Authorization must not leak across origins/ports")
                assertEquals("ok", seenTrace.get())
                assertEquals("GET", seenMethod.get(), "302 on POST should switch to GET")
            } finally {
                source.stop(0)
                target.stop(0)
            }
        }

    @Test
    fun useSystemTrustOverridesDefaultFactoryInHttpUrlEngine() {
        val customFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
        NetworkClient.initWithFactory(customFactory, TrustBundle.FIRST_PARTY)
        assertFalse(
            PooledHttpEngine.canServe(explicitFactory = null, useSystemTrust = false),
            "bare defaultSslSocketFactory without manager must fall back to HttpUrlEngine",
        )
        assertTrue(
            PooledHttpEngine.canServe(explicitFactory = null, useSystemTrust = true),
            "useSystemTrust=true can still use the pooled system client",
        )
    }

    @Test
    fun getContentLengthReturnsNullOnErrorStatusAndDeadPort() =
        runBlocking {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val base = "http://127.0.0.1:${server.address.port}"
            server.createContext("/missing") { ex ->
                ex.responseHeaders.add("Content-Length", "999")
                ex.sendResponseHeaders(404, -1)
                ex.close()
            }
            server.start()
            try {
                assertNull(NetworkClient.getContentLength("$base/missing"))
                val dead = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
                val deadPort = dead.address.port
                dead.stop(0)
                assertNull(NetworkClient.getContentLength("http://127.0.0.1:$deadPort/x"))
            } finally {
                server.stop(0)
            }
        }

    @Test
    fun staticMirrorPropagatesCancellationException() {
        runBlocking {
            StaticMirror.transport = { throw CancellationException("cancelled") }
            assertFailsWith<CancellationException> {
                StaticMirror.getStatic("https://static.maproj.org/x")
            }
        }
    }

    @Test
    fun unpackBatchRejectsIntMaxLengthOverflow() {
        // count = 1, len = Int.MAX_VALUE (0x7FFFFFFF): pos + len would overflow signed Int.
        val malformed =
            byteArrayOf(
                0,
                0,
                0,
                1,
                0x7F,
                0xFF.toByte(),
                0xFF.toByte(),
                0xFF.toByte(),
                1,
                2,
                3,
                4,
            )
        assertNull(NativeHttpBridge.unpackBatch(malformed))
    }

    @Test
    fun retryDelaySaturatesWithoutOverflow() {
        val hugePolicy =
            RetryPolicy(
                initialDelayMs = Long.MAX_VALUE / 2,
                maxDelayMs = Long.MAX_VALUE,
                jitterMs = 1_000L,
            )
        val delay = retryDelayMs(hugePolicy, attempt = 5, retryAfterMs = 0L, random = Random(1))
        assertTrue(delay > 0L, "overflow must saturate to positive Long.MAX_VALUE, got $delay")
        assertEquals(Long.MAX_VALUE, delay)
    }

    @Test
    fun webSocketRejectsNon101Containing101InReason() {
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            runCatching {
                server.accept().use { sock ->
                    val input = sock.getInputStream()
                    val buf = ByteArray(1024)
                    input.read(buf)
                    sock.getOutputStream().write(
                        "HTTP/1.1 500 Error 1010\r\nContent-Length: 0\r\n\r\n".toByteArray(Charsets.US_ASCII),
                    )
                    sock.getOutputStream().flush()
                }
            }
        }
        try {
            val ex =
                assertFailsWith<WebSocketHandshakeException> {
                    runBlocking { WebSocketClient.connect("ws://127.0.0.1:${server.localPort}/ws") }
                }
            assertEquals(500, ex.statusCode)
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun webSocketReassemblesFragmentedBinaryAndEchoesPingPayload() =
        runBlocking {
            val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
            val pongPayload = AtomicReference<ByteArray?>(null)
            val pongSeen = CountDownLatch(1)
            val framesSent = CopyOnWriteArrayList<Int>()
            thread(isDaemon = true) {
                runCatching {
                    server.accept().use { sock ->
                        val input = sock.getInputStream()
                        val output = sock.getOutputStream()
                        val key = readWsKey(input)
                        val accept =
                            Base64.getEncoder().encodeToString(
                                MessageDigest
                                    .getInstance("SHA-1")
                                    .digest(
                                        (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII),
                                    ),
                            )
                        output.write(
                            (
                                "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                                    "Sec-WebSocket-Accept: $accept\r\n\r\n"
                            ).toByteArray(Charsets.US_ASCII),
                        )
                        output.flush()
                        // Fragmented binary message: FIN=0 BINARY + FIN=1 CONTINUATION
                        writeRawFrame(output, fin = false, opcode = 0x2, payload = byteArrayOf(1, 2, 3))
                        writeRawFrame(output, fin = true, opcode = 0x0, payload = byteArrayOf(4, 5))
                        // Ping with payload that client must echo in Pong
                        writeRawFrame(output, fin = true, opcode = 0x9, payload = "ping-42".toByteArray())
                        // Final text so client flow finishes after handling ping
                        writeRawFrame(output, fin = true, opcode = 0x1, payload = "done".toByteArray())
                        val clientFrame = readOneClientFrame(input)
                        if (clientFrame != null) {
                            framesSent.add(clientFrame.first)
                            if (clientFrame.first == 0xA) {
                                pongPayload.set(clientFrame.second)
                                pongSeen.countDown()
                            }
                        }
                    }
                }
            }
            try {
                val client = WebSocketClient.connect("ws://127.0.0.1:${server.localPort}/frag")
                val received = client.incomingFlow().take(2).toList()
                val bin = received[0] as WebSocketClient.WsFrame.Binary
                assertContentEquals(byteArrayOf(1, 2, 3, 4, 5), bin.bytes)
                assertEquals(WebSocketClient.WsFrame.Text("done"), received[1])
                assertTrue(pongSeen.await(3, TimeUnit.SECONDS), "expected Pong reply")
                assertEquals("ping-42", pongPayload.get()?.toString(Charsets.UTF_8))
                client.close()
            } finally {
                runCatching { server.close() }
            }
        }

    @Test
    fun webSocketCloseStillClosesSocketWhenCoroutineIsCancelled() =
        runBlocking {
            val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
            val peerSawEof = CountDownLatch(1)
            thread(isDaemon = true) {
                runCatching {
                    server.accept().use { sock ->
                        val input = sock.getInputStream()
                        val output = sock.getOutputStream()
                        val key = readWsKey(input)
                        val accept =
                            Base64.getEncoder().encodeToString(
                                MessageDigest
                                    .getInstance("SHA-1")
                                    .digest(
                                        (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII),
                                    ),
                            )
                        output.write(
                            (
                                "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                                    "Sec-WebSocket-Accept: $accept\r\n\r\n"
                            ).toByteArray(Charsets.US_ASCII),
                        )
                        output.flush()
                        while (input.read() != -1) {
                            // Drain until client closes the socket.
                        }
                        peerSawEof.countDown()
                    }
                }
            }
            try {
                val connected = CompletableDeferred<Unit>()
                val job =
                    launch {
                        webSocket("ws://127.0.0.1:${server.localPort}/cancel") {
                            connected.complete(Unit)
                            kotlinx.coroutines.awaitCancellation()
                        }
                    }
                connected.await()
                job.cancel()
                job.join()
                assertTrue(peerSawEof.await(3, TimeUnit.SECONDS), "socket must close even on cancellation")
            } finally {
                runCatching { server.close() }
            }
        }

    @Test
    fun openConnectionRejectsNonHttpSchemeWithIOException() {
        val ex =
            assertFailsWith<java.io.IOException> {
                HttpUrlEngine.openConnection(
                    urlString = "file:///etc/hosts",
                    method = "GET",
                    headers = emptyMap<String, Any>(),
                    bodyBytes = null,
                    connectTimeoutMs = 1_000L,
                )
            }
        assertTrue(ex.message.orEmpty().contains("Unsupported URL scheme"))
    }

    @Test
    fun headersForRedirectFailsClosedOnUnparseableUrl() {
        val headers =
            mapOf(
                "Authorization" to "Bearer secret",
                "Cookie" to "sid=1",
                "X-Trace" to "keep",
            )
        val out = HttpUrlEngine.headersForRedirect(headers, "not-a-valid-url", "https://a.example/next")
        assertFalse("Authorization" in out)
        assertFalse("Cookie" in out)
        assertEquals("keep", out["X-Trace"])
    }

    @Test
    fun webSocketRejectsCrlfHeaderInjection() {
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            runCatching { server.accept().close() }
        }
        try {
            val ex =
                assertFailsWith<java.io.IOException> {
                    runBlocking {
                        WebSocketClient.connect(
                            urlStr = "ws://127.0.0.1:${server.localPort}/ws",
                            headers = mapOf("X-Custom" to "ok\r\nX-Injected: evil"),
                        )
                    }
                }
            assertTrue(ex.message.orEmpty().contains("Invalid control character"))
        } finally {
            runCatching { server.close() }
        }
    }

    private fun readWsKey(input: InputStream): String {
        val header = ByteArrayOutputStream()
        var matched = 0
        while (matched < 4) {
            val b = input.read()
            if (b == -1) break
            header.write(b)
            matched =
                when {
                    b == '\r'.code && (matched == 0 || matched == 2) -> matched + 1
                    b == '\n'.code && (matched == 1 || matched == 3) -> matched + 1
                    else -> if (b == '\r'.code) 1 else 0
                }
        }
        val lines = header.toString(Charsets.US_ASCII.name()).split("\r\n")
        return lines
            .first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
            .substringAfter(':')
            .trim()
    }

    private fun writeRawFrame(
        output: OutputStream,
        fin: Boolean,
        opcode: Int,
        payload: ByteArray,
    ) {
        output.write((if (fin) 0x80 else 0x00) or opcode)
        output.write(payload.size)
        output.write(payload)
        output.flush()
    }

    private fun readOneClientFrame(input: InputStream): Pair<Int, ByteArray>? {
        val b1 = input.read()
        if (b1 == -1) return null
        val b2 = input.read()
        if (b2 == -1) return null
        val opcode = b1 and 0x0F
        val masked = (b2 and 0x80) != 0
        val len = b2 and 0x7F
        val mask = if (masked) ByteArray(4).also { input.readNBytes(it, 0, 4) } else null
        val payload = ByteArray(len)
        var off = 0
        while (off < len) {
            val r = input.read(payload, off, len - off)
            if (r == -1) break
            off += r
        }
        if (mask != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            }
        }
        return opcode to payload
    }
}
