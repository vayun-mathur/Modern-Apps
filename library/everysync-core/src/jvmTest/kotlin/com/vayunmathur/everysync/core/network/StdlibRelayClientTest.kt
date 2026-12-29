package com.vayunmathur.everysync.core.network

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Loopback TLS verification for [StdlibRelayClient]: DER-pinned [FirstPartyPins] trust on
 * HTTPS POST (accepts pinned cert, rejects unpinned cert, rejects hostname mismatch) and
 * RFC 6455 [SSLSocket] WebSocket `subscribe` (masked subscribe payload, text/binary/fragmented
 * frames, `PING` -> `PONG` echo, and clean `CLOSE`).
 */
class StdlibRelayClientTest {
    @Test
    fun pinnedPostSucceedsOverTlsAndRejectsUntrustedOrMismatchedHost(): Unit =
        runBlocking {
            val goodCert = generateSelfSignedCert(ipSan = byteArrayOf(127, 0, 0, 1))
            val pinnedTm = FirstPartyPins.trustManager(listOf(goodCert.cert.encoded))
            val pinnedCtx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(pinnedTm), null) }
            val pinnedClient = StdlibRelayClient(pinnedCtx.socketFactory)

            val receivedBody = AtomicReference<String?>(null)
            val server = goodCert.createServerSocket()
            val serverThread =
                thread(isDaemon = true) {
                    runCatching {
                        (server.accept() as SSLSocket).use { sock ->
                            sock.startHandshake()
                            val raw = readHttpPostBody(sock.getInputStream())
                            receivedBody.set(raw)
                            val respBody = """{"seq":42}""".toByteArray(Charsets.UTF_8)
                            val hdr =
                                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                                    "Content-Length: ${respBody.size}\r\nConnection: close\r\n\r\n"
                            sock.getOutputStream().write(hdr.toByteArray(Charsets.US_ASCII))
                            sock.getOutputStream().write(respBody)
                            sock.getOutputStream().flush()
                        }
                    }
                }
            try {
                val resp = pinnedClient.post("https://127.0.0.1:${server.localPort}/append", """{"a":1}""")
                assertEquals(200, resp.status)
                assertEquals("""{"seq":42}""", resp.body)
                assertEquals("""{"a":1}""", receivedBody.get())
            } finally {
                runCatching { server.close() }
                serverThread.join(2_000)
            }

            // Unpinned client must reject the self-signed cert.
            val unpinnedServer = goodCert.createServerSocket()
            val t2 =
                thread(isDaemon = true) {
                    runCatching { (unpinnedServer.accept() as SSLSocket).use { it.startHandshake() } }
                }
            try {
                assertFailsWith<IOException> {
                    StdlibRelayClient.pinned().post("https://127.0.0.1:${unpinnedServer.localPort}/append", "{}")
                }
            } finally {
                runCatching { unpinnedServer.close() }
                t2.join(2_000)
            }

            // Pinned cert for wrong hostname must fail closed on hostname verification.
            val badHostCert = generateSelfSignedCert(dnsSan = "wrong.example")
            val badHostTm = FirstPartyPins.trustManager(listOf(badHostCert.cert.encoded))
            val badHostCtx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(badHostTm), null) }
            val badHostClient = StdlibRelayClient(badHostCtx.socketFactory)
            val badHostServer = badHostCert.createServerSocket()
            val t3 =
                thread(isDaemon = true) {
                    runCatching { (badHostServer.accept() as SSLSocket).use { it.startHandshake() } }
                }
            try {
                assertFailsWith<IOException> {
                    badHostClient.post("https://127.0.0.1:${badHostServer.localPort}/append", "{}")
                }
            } finally {
                runCatching { badHostServer.close() }
                t3.join(2_000)
            }
        }

    @Test
    fun pinnedWebSocketSubscribesReassemblesFragmentsAndRepliesToPing() =
        runBlocking {
            val cert = generateSelfSignedCert(ipSan = byteArrayOf(127, 0, 0, 1))
            val tm = FirstPartyPins.trustManager(listOf(cert.cert.encoded))
            val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
            val client = StdlibRelayClient(ctx.socketFactory)

            val subReceived = AtomicReference<String?>(null)
            val pongReceived = AtomicReference<String?>(null)
            val pongLatch = CountDownLatch(1)
            val server = cert.createServerSocket()

            val serverThread =
                thread(isDaemon = true) {
                    runCatching {
                        (server.accept() as SSLSocket).use { sock ->
                            sock.startHandshake()
                            val input = sock.getInputStream()
                            val output = sock.getOutputStream()
                            val key = readWsKey(input)
                            val accept =
                                Base64.getEncoder().encodeToString(
                                    MessageDigest.getInstance("SHA-1").digest(
                                        (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII),
                                    ),
                                )
                            val upgrade =
                                "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n" +
                                    "Connection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"
                            output.write(upgrade.toByteArray(Charsets.US_ASCII))
                            output.flush()

                            // Client immediately sends masked subscribe frame.
                            val subFrame = readClientWsFrame(input)
                            assertEquals(0x1, subFrame.first)
                            subReceived.set(subFrame.second.toString(Charsets.UTF_8))

                            // Send text, fragmented text, binary, PING, then CLOSE.
                            writeServerWsFrame(output, fin = true, opcode = 0x1, "msg-1".toByteArray())
                            writeServerWsFrame(output, fin = false, opcode = 0x1, "frag-".toByteArray())
                            writeServerWsFrame(output, fin = true, opcode = 0x0, "two".toByteArray())
                            writeServerWsFrame(output, fin = true, opcode = 0x2, "bin-3".toByteArray())
                            writeServerWsFrame(output, fin = true, opcode = 0x9, "hb-99".toByteArray())

                            val pongFrame = readClientWsFrame(input)
                            if (pongFrame.first == 0xA) {
                                pongReceived.set(pongFrame.second.toString(Charsets.UTF_8))
                                pongLatch.countDown()
                            }
                            writeServerWsFrame(output, fin = true, opcode = 0x8, byteArrayOf(0x03, 0xE8.toByte()))
                        }
                    }
                }

            try {
                val messages = client.subscribe("wss://127.0.0.1:${server.localPort}/personal/ws", "notes:v1").toList()
                assertEquals("""{"t":"sub","channel":"notes:v1"}""", subReceived.get())
                assertEquals(listOf("msg-1", "frag-two", "bin-3"), messages)
                assertTrue(pongLatch.await(3, TimeUnit.SECONDS), "expected PONG reply")
                assertEquals("hb-99", pongReceived.get())
            } finally {
                runCatching { server.close() }
                serverThread.join(2_000)
            }
        }

    private fun readHttpPostBody(input: InputStream): String {
        val headerBuf = ByteArrayOutputStream()
        var state = 0
        while (state < 4) {
            val b = input.read()
            if (b < 0) break
            headerBuf.write(b)
            state =
                when {
                    b == '\r'.code && (state == 0 || state == 2) -> state + 1
                    b == '\n'.code && (state == 1 || state == 3) -> state + 1
                    else -> if (b == '\r'.code) 1 else 0
                }
        }
        val headers = headerBuf.toByteArray().toString(Charsets.US_ASCII).split("\r\n")
        val contentLength =
            headers
                .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
                ?.toInt() ?: 0
        val body = ByteArray(contentLength)
        var off = 0
        while (off < contentLength) {
            val n = input.read(body, off, contentLength - off)
            if (n < 0) break
            off += n
        }
        return body.toString(Charsets.UTF_8)
    }

    private fun readWsKey(input: InputStream): String {
        val buf = ByteArrayOutputStream()
        var state = 0
        while (state < 4) {
            val b = input.read()
            if (b < 0) break
            buf.write(b)
            state =
                when {
                    b == '\r'.code && (state == 0 || state == 2) -> state + 1
                    b == '\n'.code && (state == 1 || state == 3) -> state + 1
                    else -> if (b == '\r'.code) 1 else 0
                }
        }
        return buf
            .toByteArray()
            .toString(Charsets.US_ASCII)
            .split("\r\n")
            .first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
            .substringAfter(':')
            .trim()
    }

    private fun writeServerWsFrame(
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

    private fun readClientWsFrame(input: InputStream): Pair<Int, ByteArray> {
        val b1 = input.read()
        val b2 = input.read()
        val opcode = b1 and 0x0F
        val masked = (b2 and 0x80) != 0
        val len = b2 and 0x7F
        val mask = if (masked) ByteArray(4).also { input.readNBytes(it, 0, 4) } else null
        val payload = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(payload, off, len - off)
            if (n < 0) break
            off += n
        }
        if (mask != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            }
        }
        return opcode to payload
    }

    private class TestCert(
        val cert: X509Certificate,
        val serverCtx: SSLContext,
    ) {
        fun createServerSocket(): SSLServerSocket =
            serverCtx.serverSocketFactory.createServerSocket(0, 8, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
    }

    private fun generateSelfSignedCert(
        ipSan: ByteArray? = null,
        dnsSan: String? = null,
    ): TestCert {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), SecureRandom.getInstance("SHA1PRNG").apply { setSeed(77L) })
        val kp = kpg.generateKeyPair()
        val sigAlg = derSeq(derTag(0x06, byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x04, 0x03, 0x02)))
        val version = derTag(0xA0, derTag(0x02, byteArrayOf(2)))
        val serial = derTag(0x02, byteArrayOf(1))
        val cn = dnsSan ?: "127.0.0.1"
        val name =
            derSeq(
                derTag(
                    0x31,
                    derSeq(derTag(0x06, byteArrayOf(0x55, 0x04, 0x03)), derTag(0x0C, cn.toByteArray())),
                ),
            )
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
        val san = ByteArrayOutputStream()
        if (ipSan != null) san.write(derTag(0x87, ipSan))
        if (dnsSan != null) san.write(derTag(0x82, dnsSan.toByteArray(Charsets.US_ASCII)))
        val sanExt =
            derSeq(
                derTag(0x06, byteArrayOf(0x55, 0x1d, 0x11)),
                derTag(0x04, derTag(0x30, san.toByteArray())),
            )
        val tbs = derSeq(version, serial, sigAlg, name, validity, name, kp.public.encoded, derTag(0xA3, derSeq(bcExt, sanExt)))
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(kp.private)
        signer.update(tbs)
        val full = derSeq(tbs, sigAlg, derTag(0x03, byteArrayOf(0x00) + signer.sign()))
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(full)) as X509Certificate

        val pass = "test".toCharArray()
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        ks.setKeyEntry("server", kp.private, pass, arrayOf(cert))
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, pass) }
        val ctx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        return TestCert(cert, ctx)
    }

    private fun derSeq(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (p in parts) out.write(p)
        return derTag(0x30, out.toByteArray())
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
