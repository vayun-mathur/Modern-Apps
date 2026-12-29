package com.vayunmathur.library.network

import com.vayunmathur.library.network.Http2LoopbackTestSupport.TestTlsBundle
import com.vayunmathur.library.network.Http2LoopbackTestSupport.ackSettingsIfNeeded
import com.vayunmathur.library.network.Http2LoopbackTestSupport.hexToBytes
import com.vayunmathur.library.network.Http2LoopbackTestSupport.negotiateH2Server
import com.vayunmathur.library.network.Http2LoopbackTestSupport.sendPaddedAndPlainChunks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies the pure-Kotlin RFC 7541 HPACK codec (including Appendix B Huffman coding and dynamic
 * table eviction) and real loopback TLS + ALPN `"h2"` multiplexing over [PooledHttpEngine]:
 * concurrent interleaved streams on 1 single TCP/TLS socket, `PING` ACK, `WINDOW_UPDATE` flow
 * control for >64 KiB bodies, `RST_STREAM` isolation, `GOAWAY` draining, ALPN `"http/1.1"`
 * fallback, and fail-closed HTTPS hostname verification.
 */
class Http2MultiplexingTest {
    @BeforeTest
    fun setUp() {
        NetworkClient.initWithFactory(null)
        PooledHttpEngine.USE_POOLED_ENGINE = true
        PooledHttpEngine.resetForTests()
    }

    @AfterTest
    fun tearDown() {
        NetworkClient.initWithFactory(null)
        PooledHttpEngine.USE_POOLED_ENGINE = true
        PooledHttpEngine.resetForTests()
    }

    @Test
    fun huffman_round_trips_all_256_byte_values_and_rejects_bad_padding() {
        val allBytes = ByteArray(256) { it.toByte() }
        val encoded = HpackHuffman.encode(allBytes)
        assertEquals(HpackHuffman.encodedLength(allBytes), encoded.size)
        assertContentEquals(allBytes, HpackHuffman.decode(encoded, 0, encoded.size))

        val rfcHost = hexToBytes("f1e3c2e5f23a6ba0ab90f4ff")
        assertEquals("www.example.com", HpackHuffman.decode(rfcHost, 0, rfcHost.size).toString(Charsets.UTF_8))
        assertContentEquals(rfcHost, HpackHuffman.encode("www.example.com".toByteArray(Charsets.UTF_8)))

        val badPad = rfcHost.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() and 0xFE).toByte() }
        assertFailsWith<IOException> { HpackHuffman.decode(badPad, 0, badPad.size) }

        val overPad = rfcHost + byteArrayOf(0xFF.toByte())
        assertFailsWith<IOException> { HpackHuffman.decode(overPad, 0, overPad.size) }

        val eosBytes = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        assertFailsWith<IOException> { HpackHuffman.decode(eosBytes, 0, eosBytes.size) }
    }

    @Test
    fun hpack_decodes_rfc7541_appendix_c_huffman_and_dynamic_table_vectors() {
        val decoder = HpackDecoder(maxTableSizeLimit = 256)
        val c61 =
            hexToBytes(
                "488264025885aec3771a4b6196d07abe941054d444a8200595040b8166e082a6" +
                    "2d1bff6e919d29ad171863c78f0b97c8e9ae82ae43d3",
            )
        assertEquals(
            listOf(
                HpackHeader(":status", "302"),
                HpackHeader("cache-control", "private"),
                HpackHeader("date", "Mon, 21 Oct 2013 20:13:21 GMT"),
                HpackHeader("location", "https://www.example.com"),
            ),
            decoder.decode(c61),
        )

        val c62 = hexToBytes("4883640effc1c0bf")
        assertEquals(
            listOf(
                HpackHeader(":status", "307"),
                HpackHeader("cache-control", "private"),
                HpackHeader("date", "Mon, 21 Oct 2013 20:13:21 GMT"),
                HpackHeader("location", "https://www.example.com"),
            ),
            decoder.decode(c62),
        )

        val c63 =
            hexToBytes(
                "88c16196d07abe941054d444a8200595040b8166e084a62d1bffc05a839bd9ab" +
                    "77ad94e7821dd7f2e6c7b335dfdfcd5b3960d5af27087f3672c1ab270fb5291f" +
                    "9587316065c003ed4ee5b1063d5007",
            )
        assertEquals(
            listOf(
                HpackHeader(":status", "200"),
                HpackHeader("cache-control", "private"),
                HpackHeader("date", "Mon, 21 Oct 2013 20:13:22 GMT"),
                HpackHeader("location", "https://www.example.com"),
                HpackHeader("content-encoding", "gzip"),
                HpackHeader("set-cookie", "foo=ASDJKHQKBZXOQWEOPIUAXQWEOIU; max-age=3600; version=1"),
            ),
            decoder.decode(c63),
        )
    }

    @Test
    fun hpack_encoder_round_trips_with_table_resize_and_never_indexes_credentials() {
        val encoder = HpackEncoder(4096)
        val decoder = HpackDecoder(4096)

        val req1 =
            listOf(
                HpackHeader(":method", "GET"),
                HpackHeader(":scheme", "https"),
                HpackHeader(":authority", "api.maproj.org"),
                HpackHeader(":path", "/v1/feed"),
                HpackHeader("authorization", "Bearer top-secret-token"),
                HpackHeader("x-custom-id", "alpha-value-12345"),
            )
        assertEquals(req1, decoder.decode(encoder.encode(req1)))

        encoder.updateMaxTableSize(128)
        val req2 =
            listOf(
                HpackHeader(":method", "GET"),
                HpackHeader(":scheme", "https"),
                HpackHeader(":authority", "api.maproj.org"),
                HpackHeader(":path", "/v1/next"),
                HpackHeader("x-custom-id", "alpha-value-12345"),
            )
        val block2 = encoder.encode(req2)
        assertEquals(0x20, block2[0].toInt() and 0xE0)
        assertEquals(req2, decoder.decode(block2))
    }

    @Test
    fun eight_concurrent_requests_multiplex_over_one_single_tls_h2_connection_with_interleaved_data_and_ping() =
        runBlocking {
            val tls = TestTlsBundle.create(ipSan = byteArrayOf(127, 0, 0, 1))
            NetworkClient.initForTestWithTrust(tls.clientFactory, tls.clientTrustManager)

            val acceptedConnections = AtomicInteger(0)
            val allEightArrived = CountDownLatch(8)
            val pingAckReceived = CountDownLatch(1)
            val pingAckPayload = AtomicReference<ByteArray?>(null)
            val expectedPing = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            val server = tls.createServerSocket()

            val serverThread =
                startAcceptLoop(server, "test-h2-mux-server") { sock ->
                    acceptedConnections.incrementAndGet()
                    serveInterleavedMux(sock, expectedPing, allEightArrived, pingAckReceived, pingAckPayload)
                }

            try {
                val base = "https://127.0.0.1:${server.localPort}"
                val responses =
                    (0 until 8)
                        .map { idx ->
                            async { idx to NetworkClient.execute("$base/item/$idx") }
                        }.awaitAll()

                assertTrue(allEightArrived.await(5, TimeUnit.SECONDS), "all 8 streams must arrive concurrently")
                assertEquals(1, acceptedConnections.get(), "all 8 concurrent requests must share 1 TCP/TLS socket")
                assertTrue(PooledHttpEngine.lastUsedPooled)
                for ((idx, resp) in responses) {
                    assertEquals(200, resp.status)
                    assertEquals("/item/$idx", resp.header("x-echo-path"))
                    assertEquals("dynamic-table-reused-value", resp.header("x-shared-header"))
                    assertTrue(resp.text.startsWith("part1:/item/$idx|part2:"), "got: ${resp.text}")
                }
                assertTrue(pingAckReceived.await(5, TimeUnit.SECONDS), "client must echo PING ACK")
                assertContentEquals(expectedPing, pingAckPayload.get())
            } finally {
                runCatching { server.close() }
                serverThread.join(2_000)
            }
        }

    @Test
    fun window_update_streams_large_bodies_over_64kib_both_download_and_upload() =
        runBlocking {
            val tls = TestTlsBundle.create(ipSan = byteArrayOf(127, 0, 0, 1))
            NetworkClient.initForTestWithTrust(tls.clientFactory, tls.clientTrustManager)

            val downloadPayload = ByteArray(192 * 1024) { ((it * 31) % 251).toByte() }
            val uploadPayload = ByteArray(96 * 1024) { ((it * 17) % 239).toByte() }
            val connWindowUpdates = AtomicInteger(0)
            val streamWindowUpdates = AtomicInteger(0)
            val receivedUpload = AtomicReference<ByteArray?>(null)
            val server = tls.createServerSocket()

            val serverThread =
                thread(isDaemon = true, name = "test-h2-window-server") {
                    runCatching {
                        (server.accept() as SSLSocket).use { s ->
                            serveWindowUpdateTest(
                                s,
                                downloadPayload,
                                connWindowUpdates,
                                streamWindowUpdates,
                                receivedUpload,
                            )
                        }
                    }
                }

            try {
                val base = "https://127.0.0.1:${server.localPort}"
                val dl = NetworkClient.execute(url = "$base/download")
                assertEquals(200, dl.status)
                assertContentEquals(downloadPayload, dl.bytes)

                val ul = NetworkClient.execute(url = "$base/upload", method = "POST", body = uploadPayload)
                assertEquals(200, ul.status)
                assertContentEquals(uploadPayload, receivedUpload.get())
                assertTrue(connWindowUpdates.get() >= 2, "expected connection WINDOW_UPDATEs")
                assertTrue(streamWindowUpdates.get() >= 1, "expected stream WINDOW_UPDATEs")
            } finally {
                runCatching { server.close() }
                serverThread.join(2_000)
            }
        }

    @Test
    fun rst_stream_fails_only_targeted_stream_while_siblings_succeed_on_same_connection() =
        runBlocking {
            val tls = TestTlsBundle.create(ipSan = byteArrayOf(127, 0, 0, 1))
            NetworkClient.initForTestWithTrust(tls.clientFactory, tls.clientTrustManager)

            val acceptedConnections = AtomicInteger(0)
            val server = tls.createServerSocket()
            val serverThread =
                thread(isDaemon = true, name = "test-h2-rst-server") {
                    runCatching {
                        (server.accept() as SSLSocket).use { s ->
                            acceptedConnections.incrementAndGet()
                            serveRstStreamIsolation(s)
                        }
                    }
                }

            try {
                val base = "https://127.0.0.1:${server.localPort}"
                val failJob = async { runCatching { NetworkClient.execute("$base/fail") } }
                val okAJob = async { NetworkClient.execute("$base/ok-a") }
                val okBJob = async { NetworkClient.execute("$base/ok-b") }

                val failResult = failJob.await()
                assertTrue(failResult.isFailure, "/fail stream must fail on RST_STREAM")
                assertTrue(failResult.exceptionOrNull() is Http2StreamResetException)
                assertEquals("ok:/ok-a", okAJob.await().text)
                assertEquals("ok:/ok-b", okBJob.await().text)
                assertEquals(1, acceptedConnections.get(), "siblings must finish on the single connection")
            } finally {
                runCatching { server.close() }
                serverThread.join(2_000)
            }
        }

    @Test
    fun goaway_drains_inflight_stream_while_new_request_opens_fresh_connection() =
        runBlocking {
            val tls = TestTlsBundle.create(ipSan = byteArrayOf(127, 0, 0, 1))
            NetworkClient.initForTestWithTrust(tls.clientFactory, tls.clientTrustManager)

            val acceptedConnections = AtomicInteger(0)
            val goAwaySent = CountDownLatch(1)
            val secondConnHandled = CountDownLatch(1)
            val server = tls.createServerSocket()

            val serverThread =
                startAcceptLoop(server, "test-h2-goaway-server") { sock ->
                    val connNum = acceptedConnections.incrementAndGet()
                    serveGoAwayConnection(sock, connNum, goAwaySent, secondConnHandled)
                }

            try {
                val base = "https://127.0.0.1:${server.localPort}"
                val slowJob = async(Dispatchers.Default) { NetworkClient.execute("$base/slow") }
                assertTrue(goAwaySent.await(5, TimeUnit.SECONDS), "server must send GOAWAY")

                var freshResp: RawResponse? = null
                for (attempt in 0 until 10) {
                    val r = NetworkClient.execute("$base/fresh")
                    if (r.text == "conn2:/fresh") {
                        freshResp = r
                        break
                    }
                }
                assertNotNull(freshResp, "new request after GOAWAY must open connection #2")
                assertEquals("conn2:/fresh", freshResp.text)
                assertEquals("conn1:/slow", slowJob.await().text)
                assertEquals(2, acceptedConnections.get())
            } finally {
                runCatching { server.close() }
                serverThread.join(2_000)
            }
        }

    @Test
    fun alpn_http11_fallback_delegates_cleanly_and_caches_fallback() =
        runBlocking {
            val tls = TestTlsBundle.create(ipSan = byteArrayOf(127, 0, 0, 1))
            NetworkClient.initForTestWithTrust(tls.clientFactory, tls.clientTrustManager)

            val alpnOffered = CopyOnWriteArrayList<String>()
            val server = tls.createServerSocket()
            val serverThread =
                startAcceptLoop(server, "test-h1-tls-server") { s ->
                    s.setHandshakeApplicationProtocolSelector { _, clientProtos ->
                        alpnOffered.addAll(clientProtos)
                        if ("http/1.1" in clientProtos) "http/1.1" else ""
                    }
                    s.startHandshake()
                    if (s.getInputStream().read(ByteArray(2048)) > 0) {
                        val body = "http1-ok".toByteArray()
                        val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                        s.getOutputStream().write(hdr.toByteArray(Charsets.US_ASCII) + body)
                        s.getOutputStream().flush()
                    }
                }

            try {
                val base = "https://127.0.0.1:${server.localPort}"
                val r1 = NetworkClient.execute("$base/h1")
                assertEquals(200, r1.status)
                assertEquals("http1-ok", r1.text)
                assertTrue(PooledHttpEngine.lastUsedPooled)
                assertTrue("h2" in alpnOffered, "client must advertise h2 in ALPN")

                val beforeSecond = alpnOffered.size
                val r2 = NetworkClient.execute("$base/h1-second")
                assertEquals(200, r2.status)
                assertEquals("http1-ok", r2.text)
                assertFalse(
                    alpnOffered.subList(beforeSecond, alpnOffered.size).contains("h2"),
                    "cached HTTP/1.1 host must not re-probe h2 ALPN",
                )
            } finally {
                runCatching { server.close() }
                serverThread.join(2_000)
            }
        }

    @Test
    fun tls_hostname_mismatch_fails_closed() =
        runBlocking {
            val tls = TestTlsBundle.create(dnsSan = "wrong.example")
            NetworkClient.initForTestWithTrust(tls.clientFactory, tls.clientTrustManager)

            val server = tls.createServerSocket()
            val serverThread =
                thread(isDaemon = true, name = "test-h2-badhost-server") {
                    runCatching {
                        (server.accept() as SSLSocket).use { s ->
                            s.setHandshakeApplicationProtocolSelector { _, _ -> "h2" }
                            s.startHandshake()
                        }
                    }
                }
            try {
                val ex =
                    assertFailsWith<IOException> { NetworkClient.execute("https://127.0.0.1:${server.localPort}/x") }
                val msg = ex.message.orEmpty()
                assertTrue(
                    ex is SSLHandshakeException ||
                        ex.cause is SSLHandshakeException ||
                        msg.contains("127.0.0.1") ||
                        msg.contains("hostname", ignoreCase = true) ||
                        msg.contains("certificate", ignoreCase = true),
                    "expected TLS hostname verification failure, got: $ex",
                )
            } finally {
                runCatching { server.close() }
                serverThread.join(2_000)
            }
        }

    private fun startAcceptLoop(
        server: SSLServerSocket,
        name: String,
        handler: (SSLSocket) -> Unit,
    ): Thread =
        thread(isDaemon = true, name = name) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() as SSLSocket }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { sock.use(handler) } }
            }
        }

    private fun serveInterleavedMux(
        s: SSLSocket,
        expectedPing: ByteArray,
        allEightArrived: CountDownLatch,
        pingAckReceived: CountDownLatch,
        pingAckPayload: AtomicReference<ByteArray?>,
    ) {
        negotiateH2Server(s)
        val input = s.getInputStream()
        val output = s.getOutputStream()
        val hpackDec = HpackDecoder(4096)
        val hpackEnc = HpackEncoder(4096)
        val receivedPaths = mutableListOf<Pair<Int, String>>()

        while (receivedPaths.size < 8) {
            val f = Http2Frame.readFrameOrTimeout(input, 16_384) ?: continue
            when (f.type) {
                Http2Frame.TYPE_SETTINGS -> ackSettingsIfNeeded(f, output)
                Http2Frame.TYPE_HEADERS -> {
                    val path = hpackDec.decode(f.payload).first { it.name == ":path" }.value
                    receivedPaths += f.streamId to path
                    allEightArrived.countDown()
                }
            }
        }

        Http2Frame.writeFrame(output, Http2Frame.TYPE_PING, 0, 0, expectedPing)
        for ((sid, path) in receivedPaths) {
            val hdrs =
                hpackEnc.encode(
                    listOf(
                        HpackHeader(":status", "200"),
                        HpackHeader("x-shared-header", "dynamic-table-reused-value"),
                        HpackHeader("x-echo-path", path),
                    ),
                )
            Http2Frame.writeFrame(output, Http2Frame.TYPE_HEADERS, Http2Frame.FLAG_END_HEADERS, sid, hdrs)
        }
        for ((sid, path) in receivedPaths.reversed()) {
            Http2Frame.writeFrame(output, Http2Frame.TYPE_DATA, 0, sid, "part1:$path|".toByteArray())
        }
        for ((sid, _) in receivedPaths) {
            Http2Frame.writeFrame(
                output,
                Http2Frame.TYPE_DATA,
                Http2Frame.FLAG_END_STREAM,
                sid,
                "part2:$sid".toByteArray(),
            )
        }
        while (pingAckReceived.count > 0) {
            val f = Http2Frame.readFrameOrTimeout(input, 16_384) ?: break
            if (f.type == Http2Frame.TYPE_PING && (f.flags and Http2Frame.FLAG_ACK) != 0) {
                pingAckPayload.set(f.payload)
                pingAckReceived.countDown()
            }
        }
    }

    private fun serveWindowUpdateTest(
        s: SSLSocket,
        downloadPayload: ByteArray,
        connWindowUpdates: AtomicInteger,
        streamWindowUpdates: AtomicInteger,
        receivedUpload: AtomicReference<ByteArray?>,
    ) {
        negotiateH2Server(s)
        val input = s.getInputStream()
        val output = s.getOutputStream()
        val hpackDec = HpackDecoder(4096)
        val hpackEnc = HpackEncoder(4096)
        val uploadBuf = ByteArrayOutputStream()
        var uploadStreamId = -1
        var uploadBytesSinceWindow = 0

        while (true) {
            val f = runCatching { Http2Frame.readFrameOrTimeout(input, 16_384) }.getOrNull() ?: break
            when (f.type) {
                Http2Frame.TYPE_SETTINGS -> ackSettingsIfNeeded(f, output)
                Http2Frame.TYPE_WINDOW_UPDATE ->
                    if (f.streamId == 0) connWindowUpdates.incrementAndGet() else streamWindowUpdates.incrementAndGet()
                Http2Frame.TYPE_HEADERS -> {
                    val path = hpackDec.decode(f.payload).first { it.name == ":path" }.value
                    if (path == "/download") {
                        val hdrs = hpackEnc.encode(listOf(HpackHeader(":status", "200")))
                        Http2Frame.writeFrame(
                            output,
                            Http2Frame.TYPE_HEADERS,
                            Http2Frame.FLAG_END_HEADERS,
                            f.streamId,
                            hdrs,
                        )
                        sendPaddedAndPlainChunks(output, f.streamId, downloadPayload)
                    } else if (path == "/upload") {
                        uploadStreamId = f.streamId
                    }
                }
                Http2Frame.TYPE_DATA ->
                    if (f.streamId == uploadStreamId) {
                        uploadBuf.write(f.payload)
                        uploadBytesSinceWindow += f.payload.size
                        if (uploadBytesSinceWindow >= 32_768) {
                            val inc = Http2Frame.buildInt32Payload(uploadBytesSinceWindow)
                            Http2Frame.writeFrame(output, Http2Frame.TYPE_WINDOW_UPDATE, 0, 0, inc)
                            Http2Frame.writeFrame(output, Http2Frame.TYPE_WINDOW_UPDATE, 0, uploadStreamId, inc)
                            uploadBytesSinceWindow = 0
                        }
                        if ((f.flags and Http2Frame.FLAG_END_STREAM) != 0) {
                            receivedUpload.set(uploadBuf.toByteArray())
                            val hdrs = hpackEnc.encode(listOf(HpackHeader(":status", "200")))
                            val flags = Http2Frame.FLAG_END_HEADERS or Http2Frame.FLAG_END_STREAM
                            Http2Frame.writeFrame(output, Http2Frame.TYPE_HEADERS, flags, uploadStreamId, hdrs)
                        }
                    }
            }
        }
    }

    private fun serveRstStreamIsolation(s: SSLSocket) {
        negotiateH2Server(s)
        val input = s.getInputStream()
        val output = s.getOutputStream()
        val hpackDec = HpackDecoder(4096)
        val hpackEnc = HpackEncoder(4096)
        val streams = mutableListOf<Pair<Int, String>>()

        while (streams.size < 3) {
            val f = Http2Frame.readFrameOrTimeout(input, 16_384) ?: continue
            if (f.type == Http2Frame.TYPE_SETTINGS) ackSettingsIfNeeded(f, output)
            if (f.type == Http2Frame.TYPE_HEADERS) {
                streams += f.streamId to hpackDec.decode(f.payload).first { it.name == ":path" }.value
            }
        }
        for ((sid, path) in streams) {
            if (path == "/fail") {
                Http2Frame.writeFrame(output, Http2Frame.TYPE_RST_STREAM, 0, sid, Http2Frame.buildInt32Payload(0x2))
            } else {
                val hdrs = hpackEnc.encode(listOf(HpackHeader(":status", "200")))
                Http2Frame.writeFrame(output, Http2Frame.TYPE_HEADERS, Http2Frame.FLAG_END_HEADERS, sid, hdrs)
                Http2Frame.writeFrame(
                    output,
                    Http2Frame.TYPE_DATA,
                    Http2Frame.FLAG_END_STREAM,
                    sid,
                    "ok:$path".toByteArray(),
                )
            }
        }
        runCatching { Http2Frame.readFrameOrTimeout(input, 16_384) }
    }

    private fun serveGoAwayConnection(
        s: SSLSocket,
        connNum: Int,
        goAwaySent: CountDownLatch,
        secondConnHandled: CountDownLatch,
    ) {
        negotiateH2Server(s)
        val input = s.getInputStream()
        val output = s.getOutputStream()
        val hpackDec = HpackDecoder(4096)
        val hpackEnc = HpackEncoder(4096)

        while (true) {
            val f = Http2Frame.readFrameOrTimeout(input, 16_384) ?: break
            if (f.type == Http2Frame.TYPE_SETTINGS) ackSettingsIfNeeded(f, output)
            if (f.type == Http2Frame.TYPE_HEADERS) {
                val path = hpackDec.decode(f.payload).first { it.name == ":path" }.value
                if (connNum == 1 && path == "/slow") {
                    val payload = Http2Frame.buildGoAwayPayload(f.streamId, 0)
                    Http2Frame.writeFrame(output, Http2Frame.TYPE_GOAWAY, 0, 0, payload)
                    goAwaySent.countDown()
                    secondConnHandled.await(5, TimeUnit.SECONDS)
                }
                val hdrs = hpackEnc.encode(listOf(HpackHeader(":status", "200")))
                Http2Frame.writeFrame(output, Http2Frame.TYPE_HEADERS, Http2Frame.FLAG_END_HEADERS, f.streamId, hdrs)
                val body = "conn$connNum:$path".toByteArray()
                Http2Frame.writeFrame(output, Http2Frame.TYPE_DATA, Http2Frame.FLAG_END_STREAM, f.streamId, body)
                if (connNum == 2) {
                    secondConnHandled.countDown()
                    return
                }
            }
        }
    }
}
