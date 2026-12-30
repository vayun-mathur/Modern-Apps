package com.vayunmathur.library.network

import com.vayunmathur.library.network.Http2LoopbackTestSupport.TestTlsBundle
import com.vayunmathur.library.network.Http2LoopbackTestSupport.ackSettingsIfNeeded
import com.vayunmathur.library.network.Http2LoopbackTestSupport.negotiateH2Server
import kotlinx.coroutines.runBlocking
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies RFC 9113 HTTP/2 response trailer capture on [RawResponse]:
 * - Normal `HEADERS` -> `DATA` -> trailing `HEADERS(END_STREAM)` populates [RawResponse.trailers]
 *   without polluting initial [RawResponse.headers].
 * - `Trailers-Only` (`HEADERS(END_HEADERS | END_STREAM)` with no `DATA`) keeps fields in
 *   [RawResponse.headers] and leaves [RawResponse.bytes] / [RawResponse.trailers] empty.
 */
class Http2TrailersTest {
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
    fun response_trailers_are_captured_for_data_plus_trailers_and_trailers_only() =
        runBlocking {
            val tls = TestTlsBundle.create(ipSan = byteArrayOf(127, 0, 0, 1))
            NetworkClient.initWithFactory(tls.clientFactory, tls.clientTrustManager, TrustBundle.FIRST_PARTY)

            val payload = byteArrayOf(0, 0, 0, 0, 3, 10, 20, 30)
            val server = tls.createServerSocket()
            val serverThread =
                thread(isDaemon = true, name = "test-h2-trailers-server") {
                    runCatching {
                        (server.accept() as SSLSocket).use { sock ->
                            serveTrailersResponses(sock, payload)
                        }
                    }
                }

            try {
                val base = "https://127.0.0.1:${server.localPort}"

                val normal =
                    NetworkClient.execute(
                        url = "$base/with-trailers",
                        method = "POST",
                        headers = mapOf("content-type" to "application/grpc", "te" to "trailers"),
                        body = byteArrayOf(0, 0, 0, 0, 0),
                        followRedirects = false,
                    )
                assertEquals(200, normal.status)
                assertContentEquals(payload, normal.bytes)
                assertEquals("application/grpc", normal.header("content-type"))
                assertNull(normal.header("grpc-status"), "trailers must remain separate from initial headers")
                assertEquals("0", normal.trailer("grpc-status"))
                assertEquals("0", normal.trailer("GRPC-STATUS"))
                assertEquals(listOf("v1", "v2"), normal.trailerValues("x-trailer"))
                assertTrue(PooledHttpEngine.lastUsedPooled)

                val trailersOnly =
                    NetworkClient.execute(
                        url = "$base/trailers-only",
                        method = "POST",
                        headers = mapOf("content-type" to "application/grpc", "te" to "trailers"),
                        body = byteArrayOf(0, 0, 0, 0, 0),
                        followRedirects = false,
                    )
                assertEquals(200, trailersOnly.status)
                assertTrue(trailersOnly.bytes.isEmpty())
                assertEquals("5", trailersOnly.header("grpc-status"))
                assertEquals("no%20such%20app", trailersOnly.header("grpc-message"))
                assertTrue(trailersOnly.trailers.isEmpty())
            } finally {
                runCatching { server.close() }
                serverThread.join(2_000)
            }
        }

    private fun serveTrailersResponses(
        sock: SSLSocket,
        payload: ByteArray,
    ) {
        negotiateH2Server(sock)
        val input = sock.getInputStream()
        val output = sock.getOutputStream()
        val hpackDec = HpackDecoder(4096)
        val hpackEnc = HpackEncoder(4096)
        val streamPaths = HashMap<Int, String>()
        var handled = 0

        while (handled < 2) {
            val frame = Http2Frame.readFrameOrTimeout(input, 16_384) ?: break
            when (frame.type) {
                Http2Frame.TYPE_SETTINGS -> ackSettingsIfNeeded(frame, output)
                Http2Frame.TYPE_HEADERS -> {
                    val decoded = hpackDec.decode(frame.payload)
                    val path = decoded.first { it.name == ":path" }.value
                    streamPaths[frame.streamId] = path
                    if ((frame.flags and Http2Frame.FLAG_END_STREAM) != 0) {
                        writeResponse(output, hpackEnc, frame.streamId, path, payload)
                        handled++
                    }
                }
                Http2Frame.TYPE_DATA -> {
                    if ((frame.flags and Http2Frame.FLAG_END_STREAM) != 0) {
                        val path = streamPaths.remove(frame.streamId) ?: continue
                        writeResponse(output, hpackEnc, frame.streamId, path, payload)
                        handled++
                    }
                }
            }
        }
    }

    private fun writeResponse(
        output: java.io.OutputStream,
        hpackEnc: HpackEncoder,
        streamId: Int,
        path: String,
        payload: ByteArray,
    ) {
        if (path == "/with-trailers") {
            val head =
                hpackEnc.encode(
                    listOf(
                        HpackHeader(":status", "200"),
                        HpackHeader("content-type", "application/grpc"),
                    ),
                )
            Http2Frame.writeFrame(output, Http2Frame.TYPE_HEADERS, Http2Frame.FLAG_END_HEADERS, streamId, head)
            Http2Frame.writeFrame(output, Http2Frame.TYPE_DATA, 0, streamId, payload)
            val trailers =
                hpackEnc.encode(
                    listOf(
                        HpackHeader("grpc-status", "0"),
                        HpackHeader("x-trailer", "v1"),
                        HpackHeader("x-trailer", "v2"),
                    ),
                )
            Http2Frame.writeFrame(
                output,
                Http2Frame.TYPE_HEADERS,
                Http2Frame.FLAG_END_HEADERS or Http2Frame.FLAG_END_STREAM,
                streamId,
                trailers,
            )
        } else {
            val headOnly =
                hpackEnc.encode(
                    listOf(
                        HpackHeader(":status", "200"),
                        HpackHeader("content-type", "application/grpc"),
                        HpackHeader("grpc-status", "5"),
                        HpackHeader("grpc-message", "no%20such%20app"),
                    ),
                )
            Http2Frame.writeFrame(
                output,
                Http2Frame.TYPE_HEADERS,
                Http2Frame.FLAG_END_HEADERS or Http2Frame.FLAG_END_STREAM,
                streamId,
                headOnly,
            )
        }
    }
}
