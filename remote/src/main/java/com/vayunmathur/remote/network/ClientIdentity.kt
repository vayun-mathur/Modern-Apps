package com.vayunmathur.remote.network

import android.annotation.SuppressLint
import com.vayunmathur.remote.data.StoredClientIdentity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager

/** Thrown when a paired TV presents a certificate whose SHA-256 differs from the pinned value. */
internal class CertMismatchException(
    message: String,
) : CertificateException(message)

/**
 * Pure-JVM RSA-2048 client identity and TLS trust managers for Android TV Remote Protocol v2.
 *
 * The protocol requires an RSA client certificate (both pairing secret derivation and
 * subsequent port-6466 mutual TLS authenticate the client via its RSA certificate) and
 * self-signed TV certificates. During pairing, the TV's certificate is captured and
 * authenticated by the user-verified 6-character hex code; its SHA-256 fingerprint is then
 * pinned for all future remote sessions.
 */
internal class ClientIdentity(
    val privateKey: PrivateKey,
    val certificate: X509Certificate,
) {
    fun toStored(): StoredClientIdentity =
        StoredClientIdentity(
            privateKeyBase64 = Base64.getEncoder().encodeToString(privateKey.encoded),
            certBase64 = Base64.getEncoder().encodeToString(certificate.encoded),
        )

    /** Builds an mTLS [SSLContext] using this client identity and [trustManager]. */
    fun sslContext(trustManager: X509ExtendedTrustManager): SSLContext {
        val rng = SecureRandom()
        val password = CharArray(24) { (rng.nextInt(26) + 'a'.code).toChar() }
        val keyStore =
            KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry(KEY_ALIAS, privateKey, password, arrayOf(certificate))
            }
        val kmf =
            KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                init(keyStore, password)
            }
        password.fill(0.toChar())
        return SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, arrayOf(trustManager), SecureRandom())
        }
    }

    companion object {
        private const val KEY_ALIAS = "androidtv-remote-client"
        private const val RSA_BITS = 2048
        private const val BACKDATE_MS = 24L * 60 * 60 * 1000
        private const val LIFETIME_MS = 3650L * 24 * 60 * 60 * 1000

        private val OID_SHA256_WITH_RSA = intArrayOf(1, 2, 840, 113549, 1, 1, 11)
        private val OID_COMMON_NAME = intArrayOf(2, 5, 4, 3)

        fun generate(commonName: String = "Modern Apps Remote"): ClientIdentity {
            val keyPair =
                KeyPairGenerator.getInstance("RSA").run {
                    initialize(RSA_BITS, SecureRandom())
                    generateKeyPair()
                }
            val cert = buildSelfSignedCert(keyPair, commonName)
            return ClientIdentity(keyPair.private, cert)
        }

        fun fromStored(stored: StoredClientIdentity): ClientIdentity? =
            runCatching {
                val keyBytes = Base64.getDecoder().decode(stored.privateKeyBase64)
                val certBytes = Base64.getDecoder().decode(stored.certBase64)
                val privateKey =
                    KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyBytes))
                val cert =
                    CertificateFactory
                        .getInstance("X.509")
                        .generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
                ClientIdentity(privateKey, cert)
            }.getOrNull()

        /** Lowercase hex SHA-256 fingerprint of [certificate]'s DER encoding. */
        fun sha256Hex(certificate: X509Certificate): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            return digest.joinToString("") { "%02x".format(Locale.US, it) }
        }

        /**
         * Trust manager used ONLY on the pairing socket (port 6467) where the TV's
         * self-signed certificate is authenticated out-of-band by the 6-char hex code.
         */
        @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
        fun pairingTrustManager(onPeerCert: (X509Certificate) -> Unit): X509ExtendedTrustManager =
            object : X509ExtendedTrustManager() {
                override fun checkClientTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                ) = Unit

                override fun checkServerTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                ) {
                    val leaf = chain?.firstOrNull() ?: throw CertificateException("No peer certificate")
                    onPeerCert(leaf)
                }

                override fun checkClientTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                    socket: Socket?,
                ) = Unit

                override fun checkServerTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                    socket: Socket?,
                ) = checkServerTrusted(chain, authType)

                override fun checkClientTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                    engine: SSLEngine?,
                ) = Unit

                override fun checkServerTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                    engine: SSLEngine?,
                ) = checkServerTrusted(chain, authType)

                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }

        /**
         * Trust manager for paired remote control sessions (port 6466): accepts ONLY the
         * exact certificate whose SHA-256 matches [expectedSha256Hex].
         */
        @SuppressLint("CustomX509TrustManager")
        fun pinnedTrustManager(expectedSha256Hex: String): X509ExtendedTrustManager {
            val expected = expectedSha256Hex.lowercase(Locale.US)
            return object : X509ExtendedTrustManager() {
                override fun checkClientTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                ): Unit = throw CertificateException("Client authentication not supported")

                override fun checkServerTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                ) {
                    val leaf = chain?.firstOrNull() ?: throw CertificateException("No peer certificate")
                    val actual = sha256Hex(leaf)
                    if (!MessageDigest.isEqual(actual.toByteArray(), expected.toByteArray())) {
                        throw CertMismatchException("TV certificate fingerprint changed")
                    }
                }

                override fun checkClientTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                    socket: Socket?,
                ) = checkClientTrusted(chain, authType)

                override fun checkServerTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                    socket: Socket?,
                ) = checkServerTrusted(chain, authType)

                override fun checkClientTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                    engine: SSLEngine?,
                ) = checkClientTrusted(chain, authType)

                override fun checkServerTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                    engine: SSLEngine?,
                ) = checkServerTrusted(chain, authType)

                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        }

        internal fun buildSelfSignedCert(
            keyPair: KeyPair,
            commonName: String,
            nowMs: Long = System.currentTimeMillis(),
        ): X509Certificate {
            val sigAlg = Der.seq(Der.oid(OID_SHA256_WITH_RSA), Der.NULL)
            val name = Der.seq(Der.set(Der.seq(Der.oid(OID_COMMON_NAME), Der.utf8(commonName))))
            val serial = BigInteger(127, SecureRandom()).add(BigInteger.ONE)
            val tbs =
                Der.seq(
                    Der.explicit(0, Der.int(BigInteger.valueOf(2))),
                    Der.int(serial),
                    sigAlg,
                    name,
                    Der.seq(Der.time(nowMs - BACKDATE_MS), Der.time(nowMs + LIFETIME_MS)),
                    name,
                    keyPair.public.encoded,
                )
            val signature =
                Signature.getInstance("SHA256withRSA").run {
                    initSign(keyPair.private)
                    update(tbs)
                    sign()
                }
            val der = Der.seq(tbs, sigAlg, Der.bitString(signature))
            return CertificateFactory
                .getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
        }
    }

    private object Der {
        private const val TAG_INTEGER = 0x02
        private const val TAG_BIT_STRING = 0x03
        private const val TAG_NULL = 0x05
        private const val TAG_OID = 0x06
        private const val TAG_UTF8 = 0x0C
        private const val TAG_UTC_TIME = 0x17
        private const val TAG_GENERALIZED_TIME = 0x18
        private const val TAG_SEQUENCE = 0x30
        private const val TAG_SET = 0x31
        private const val TAG_EXPLICIT_BASE = 0xA0
        private const val UTC_CUTOFF_MS = 2_524_608_000_000L // 2050-01-01T00:00:00Z
        private const val OID_FIRST_ARC_FACTOR = 40
        private const val OID_MAX_SUB_BYTES = 5
        private const val VARINT_MASK = 0x7F
        private const val VARINT_CONT = 0x80
        private const val VARINT_SHIFT = 7
        private const val SHORT_LEN_LIMIT = 0x80
        private const val ONE_BYTE_LEN_LIMIT = 0x100
        private const val LEN_ONE_BYTE_TAG = 0x81
        private const val LEN_TWO_BYTE_TAG = 0x82
        private const val BYTE_SHIFT = 8
        private const val BYTE_MASK = 0xFF

        val NULL: ByteArray = byteArrayOf(TAG_NULL.toByte(), 0)

        fun seq(vararg parts: ByteArray): ByteArray = wrap(TAG_SEQUENCE, concat(parts))

        fun set(vararg parts: ByteArray): ByteArray = wrap(TAG_SET, concat(parts))

        fun explicit(
            tag: Int,
            inner: ByteArray,
        ): ByteArray = wrap(TAG_EXPLICIT_BASE + tag, inner)

        fun int(value: BigInteger): ByteArray = wrap(TAG_INTEGER, value.toByteArray())

        fun utf8(text: String): ByteArray = wrap(TAG_UTF8, text.toByteArray(Charsets.UTF_8))

        fun bitString(bytes: ByteArray): ByteArray {
            val content = ByteArray(bytes.size + 1)
            System.arraycopy(bytes, 0, content, 1, bytes.size)
            return wrap(TAG_BIT_STRING, content)
        }

        fun time(epochMs: Long): ByteArray {
            val useGen = epochMs >= UTC_CUTOFF_MS
            val pattern = if (useGen) "yyyyMMddHHmmss'Z'" else "yyMMddHHmmss'Z'"
            val fmt =
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
            val encoded = fmt.format(Date(epochMs)).toByteArray(Charsets.US_ASCII)
            return wrap(if (useGen) TAG_GENERALIZED_TIME else TAG_UTC_TIME, encoded)
        }

        fun oid(arcs: IntArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(arcs[0] * OID_FIRST_ARC_FACTOR + arcs[1])
            for (i in 2 until arcs.size) {
                var v = arcs[i]
                val tmp = IntArray(OID_MAX_SUB_BYTES)
                var count = 0
                do {
                    tmp[count++] = v and VARINT_MASK
                    v = v ushr VARINT_SHIFT
                } while (v != 0)
                for (j in count - 1 downTo 0) {
                    out.write(tmp[j] or if (j > 0) VARINT_CONT else 0)
                }
            }
            return wrap(TAG_OID, out.toByteArray())
        }

        private fun concat(parts: Array<out ByteArray>): ByteArray {
            val out = ByteArrayOutputStream()
            parts.forEach { out.write(it) }
            return out.toByteArray()
        }

        private fun wrap(
            tag: Int,
            content: ByteArray,
        ): ByteArray {
            val out = ByteArrayOutputStream(content.size + 6)
            out.write(tag)
            val len = content.size
            when {
                len < SHORT_LEN_LIMIT -> out.write(len)
                len < ONE_BYTE_LEN_LIMIT -> {
                    out.write(LEN_ONE_BYTE_TAG)
                    out.write(len)
                }
                else -> {
                    out.write(LEN_TWO_BYTE_TAG)
                    out.write((len ushr BYTE_SHIFT) and BYTE_MASK)
                    out.write(len and BYTE_MASK)
                }
            }
            out.write(content)
            return out.toByteArray()
        }
    }
}
