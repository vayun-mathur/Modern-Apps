package com.vayunmathur.library.network

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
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
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** Deterministic pure-stdlib X.509v3 test TLS fixtures and HTTP/2 loopback server helpers. */
internal object Http2LoopbackTestSupport {
    fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

    fun negotiateH2Server(sock: SSLSocket) {
        sock.setHandshakeApplicationProtocolSelector { _, clientProtos ->
            if ("h2" in clientProtos) "h2" else ""
        }
        sock.startHandshake()
        assertEquals("h2", sock.applicationProtocol, "ALPN must negotiate h2")
        val preface = ByteArray(Http2Frame.CLIENT_PREFACE.size)
        var off = 0
        val input = sock.getInputStream()
        while (off < preface.size) {
            val n = input.read(preface, off, preface.size - off)
            if (n < 0) throw IOException("EOF before client preface")
            off += n
        }
        assertContentEquals(Http2Frame.CLIENT_PREFACE, preface)
        val serverSettings =
            Http2Frame.buildSettingsPayload(
                listOf(
                    Http2Frame.SETTINGS_MAX_CONCURRENT_STREAMS to 64,
                    Http2Frame.SETTINGS_MAX_FRAME_SIZE to 16_384,
                ),
            )
        Http2Frame.writeFrame(sock.getOutputStream(), Http2Frame.TYPE_SETTINGS, 0, 0, serverSettings)
    }

    fun ackSettingsIfNeeded(
        frame: Http2RawFrame,
        output: OutputStream,
    ) {
        if ((frame.flags and Http2Frame.FLAG_ACK) == 0) {
            Http2Frame.writeFrame(output, Http2Frame.TYPE_SETTINGS, Http2Frame.FLAG_ACK, 0, ByteArray(0))
        }
    }

    fun sendPaddedAndPlainChunks(
        output: OutputStream,
        streamId: Int,
        payload: ByteArray,
    ) {
        var off = 0
        while (off < payload.size) {
            val chunk = minOf(16_000, payload.size - off)
            val isLast = off + chunk >= payload.size
            if (off == 0) {
                val padLen = 7
                val padded = ByteArray(1 + chunk + padLen)
                padded[0] = padLen.toByte()
                System.arraycopy(payload, 0, padded, 1, chunk)
                Http2Frame.writeFrame(output, Http2Frame.TYPE_DATA, Http2Frame.FLAG_PADDED, streamId, padded)
            } else {
                val flags = if (isLast) Http2Frame.FLAG_END_STREAM else 0
                Http2Frame.writeFrame(output, Http2Frame.TYPE_DATA, flags, streamId, payload, off, chunk)
            }
            off += chunk
        }
    }

    class TestTlsBundle(
        val serverContext: SSLContext,
        val clientFactory: SSLSocketFactory,
        val clientTrustManager: X509TrustManager,
    ) {
        fun createServerSocket(): SSLServerSocket =
            serverContext.serverSocketFactory.createServerSocket(
                0,
                16,
                InetAddress.getByName("127.0.0.1"),
            ) as SSLServerSocket

        companion object {
            fun create(
                ipSan: ByteArray? = null,
                dnsSan: String? = null,
            ): TestTlsBundle {
                val kpg = KeyPairGenerator.getInstance("EC")
                val rng = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(42L) }
                kpg.initialize(ECGenParameterSpec("secp256r1"), rng)
                val kp = kpg.generateKeyPair()
                val cert = buildSelfSignedX509(kp, cn = dnsSan ?: "127.0.0.1", ipSan = ipSan, dnsSan = dnsSan)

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
                return TestTlsBundle(serverCtx, clientCtx.socketFactory, tm)
            }

            private fun buildSelfSignedX509(
                kp: KeyPair,
                cn: String,
                ipSan: ByteArray?,
                dnsSan: String?,
            ): X509Certificate {
                val oidEcdsa = byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x04, 0x03, 0x02)
                val sigAlg = derSeq(derTag(0x06, oidEcdsa))
                val version = derTag(0xA0, derTag(0x02, byteArrayOf(2)))
                val serial = derTag(0x02, byteArrayOf(1))
                val cnAttr = derSeq(derTag(0x06, byteArrayOf(0x55, 0x04, 0x03)), derTag(0x0C, cn.toByteArray()))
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
                val sanEntries = ByteArrayOutputStream()
                if (ipSan != null) sanEntries.write(derTag(0x87, ipSan))
                if (dnsSan != null) sanEntries.write(derTag(0x82, dnsSan.toByteArray(Charsets.US_ASCII)))
                val sanExt =
                    derSeq(
                        derTag(0x06, byteArrayOf(0x55, 0x1d, 0x11)),
                        derTag(0x04, derTag(0x30, sanEntries.toByteArray())),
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
}
