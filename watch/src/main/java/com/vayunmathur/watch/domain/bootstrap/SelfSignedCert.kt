package com.vayunmathur.watch.domain.bootstrap

import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Calendar
import java.util.TimeZone

/**
 * Builds the self-signed X.509 certificate the phone presents for ADB TLS
 * (pairing and connect). adbd accepts any certificate at pairing time and
 * later trusts the public key from the exchanged PeerInfo, so the certificate
 * only needs to be well-formed, long-lived and bound to the ADB identity key.
 * DER is assembled directly (no Android API creates certificates); the result
 * is parsed back through [CertificateFactory] so a malformed encoding fails
 * at creation, not on the watch.
 */
object SelfSignedCert {
    fun create(
        keyPair: KeyPair,
        commonName: String = "Modern Apps Bootstrap",
    ): X509Certificate {
        val now = System.currentTimeMillis()
        val tbs =
            sequence(
                explicit(0, integer(byteArrayOf(2))),
                integer(serial()),
                algorithmId(),
                name(commonName),
                sequence(utcTime(now - DAY_MS), utcTime(now + YEARS_20_MS)),
                name(commonName),
                keyPair.public.encoded,
                explicit(3, sequence(extensionBasicConstraints())),
            )
        val signature = Signature.getInstance("SHA256withRSA")
        signature.initSign(keyPair.private)
        signature.update(tbs)
        val cert = sequence(tbs, algorithmId(), bitString(signature.sign()))
        val parsed =
            CertificateFactory
                .getInstance("X.509")
                .generateCertificate(cert.inputStream()) as X509Certificate
        parsed.verify(keyPair.public)
        return parsed
    }

    private const val DAY_MS = 86_400_000L
    private const val YEARS_20_MS = 20L * 365 * DAY_MS

    private fun serial(): ByteArray {
        val bytes = ByteArray(16)
        java.security.SecureRandom().nextBytes(bytes)
        bytes[0] = (bytes[0].toInt() and 0x7f).toByte()
        if (bytes[0].toInt() == 0) bytes[0] = 1
        return bytes
    }

    private fun algorithmId(): ByteArray = sequence(oid(1, 2, 840, 113549, 1, 1, 11), byteArrayOf(0x05, 0x00))

    private fun name(commonName: String): ByteArray = sequence(set(sequence(oid(2, 5, 4, 3), utf8(commonName))))

    private fun extensionBasicConstraints(): ByteArray = sequence(oid(2, 5, 29, 19), octetString(sequence()))

    private fun utcTime(epochMs: Long): ByteArray {
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = epochMs }
        val text =
            "%02d%02d%02d%02d%02d%02dZ".format(
                calendar.get(Calendar.YEAR) % 100,
                calendar.get(Calendar.MONTH) + 1,
                calendar.get(Calendar.DAY_OF_MONTH),
                calendar.get(Calendar.HOUR_OF_DAY),
                calendar.get(Calendar.MINUTE),
                calendar.get(Calendar.SECOND),
            )
        return tag(0x17, text.toByteArray(Charsets.US_ASCII))
    }

    private fun explicit(
        number: Int,
        content: ByteArray,
    ): ByteArray = tag(0xa0 + number, content)

    private fun sequence(vararg parts: ByteArray): ByteArray = tag(0x30, concat(*parts))

    private fun set(vararg parts: ByteArray): ByteArray = tag(0x31, concat(*parts))

    private fun integer(bytes: ByteArray): ByteArray = tag(0x02, bytes)

    private fun utf8(text: String): ByteArray = tag(0x0c, text.toByteArray(Charsets.UTF_8))

    private fun octetString(content: ByteArray): ByteArray = tag(0x04, content)

    private fun bitString(content: ByteArray): ByteArray = tag(0x03, byteArrayOf(0) + content)

    private fun oid(vararg arcs: Int): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(arcs[0] * 40 + arcs[1])
        for (arc in arcs.drop(2)) {
            val encoded = mutableListOf(arc and 0x7f)
            var remaining = arc ushr 7
            while (remaining > 0) {
                encoded.add(0, (remaining and 0x7f) or 0x80)
                remaining = remaining ushr 7
            }
            encoded.forEach { body.write(it) }
        }
        return tag(0x06, body.toByteArray())
    }

    private fun tag(
        number: Int,
        content: ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(number)
        when {
            content.size < 128 -> out.write(content.size)
            content.size < 256 -> {
                out.write(0x81)
                out.write(content.size)
            }
            else -> {
                out.write(0x82)
                out.write(content.size ushr 8)
                out.write(content.size)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }
}
