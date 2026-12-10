package com.vayunmathur.appstore.data.security

import java.io.File
import java.security.cert.X509Certificate
import java.util.jar.JarFile

/**
 * Verifies the signed `entry.jar` that authenticates an F-Droid repository's index-v2.
 *
 * This is the check that makes everything downstream mean anything: the per-APK SHA-256
 * and `signer` fingerprints only bind the APK to the index, so an index we haven't
 * authenticated could simply state a hostile APK's own hash and key. Pinning the index
 * signing certificate is what stops a malicious mirror from rewriting both sides.
 *
 * [JarFile] with verification enabled checks the PKCS#7 signature block against the
 * per-entry digests in `META-INF/MANIFEST.MF` as entries are read — but only for entries
 * that are actually consumed, and an unsigned entry simply reports no certificates. Hence
 * [readVerified] reads the entry to completion first and treats a missing certificate as
 * a failure rather than as "unsigned but fine".
 */
object SignedJarIndex {

    /** Signals that signed-jar index verification failed. */
    class VerificationException(message: String) : Exception(message)

    /** Verified signed content together with its signer certificate hash. */
    data class Verified(
        val content: ByteArray,
        /** Lowercase-hex SHA-256 of the signing certificate. */
        val signerSha256: String,
    )

    /**
     * Read [entryName] out of the signed [jar], enforcing that it is covered by the JAR
     * signature. The signing certificate must match [pinnedFingerprint].
     */
    fun readVerified(jar: File, entryName: String, pinnedFingerprint: String): Verified {
        var content = ByteArray(0)
        val fingerprint = consumeVerified(jar, entryName, pinnedFingerprint) { input ->
            content = input.readBytes()
        }
        return Verified(content, fingerprint)
    }

    /** Result of a streaming verified read: the parsed value plus the signer hash. */
    data class Streamed<T>(val value: T, val signerSha256: String)

    /**
     * Streaming form of [readVerified] for entries too large to hold in memory
     * (index-v1.json is ~79 MB uncompressed). [consume] must read the stream to
     * the end: the certificate check afterwards is what makes the read verified,
     * and it only attaches once the entry has been consumed to completion.
     */
    fun <T> readVerifiedStreaming(
        jar: File,
        entryName: String,
        pinnedFingerprint: String,
        consume: (java.io.InputStream) -> T,
    ): Streamed<T> {
        var value: T? = null
        val fingerprint = consumeVerified(jar, entryName, pinnedFingerprint) { input ->
            value = consume(input)
        }
        @Suppress("UNCHECKED_CAST")
        return Streamed(value as T, fingerprint)
    }

    private fun consumeVerified(
        jar: File,
        entryName: String,
        pinnedFingerprint: String,
        consume: (java.io.InputStream) -> Unit,
    ): String {
        JarFile(jar, true).use { jarFile ->
            if (jarFile.manifest == null) {
                throw VerificationException("Index JAR has no manifest — it is not signed")
            }
            val entry = jarFile.getJarEntry(entryName)
                ?: throw VerificationException("Index JAR does not contain $entryName")

            // Certificates are only attached once the entry has been read to completion
            // and its digest checked, so this read *is* the verification step, not just IO.
            // Wrap in a non-closing stream and drain any trailing bytes after consume() so
            // streaming parsers (e.g. JsonReader stopping at '}') still trigger JarVerifier's
            // EOF digest finalization across the entire entry.
            jarFile.getInputStream(entry).use { raw ->
                val shielded = object : java.io.FilterInputStream(raw) {
                    override fun close() {
                        // Managed by the enclosing use {} after draining to EOF.
                    }
                }
                consume(shielded)
                val drainBuf = ByteArray(DRAIN_BUFFER_SIZE)
                while (raw.read(drainBuf) != -1) {
                    // Drain remaining bytes so JarVerifier hashes the full entry.
                }
            }

            val signer = signerOf(entry, entryName)
            val fingerprint = ApkCertificates.sha256(signer.encoded)
            checkPinned(fingerprint, pinnedFingerprint)
            return fingerprint
        }
    }

    private fun signerOf(
        entry: java.util.jar.JarEntry,
        entryName: String,
    ): X509Certificate {
        val certificates = entry.certificates
            ?: throw VerificationException("$entryName is not covered by the JAR signature")
        return certificates.filterIsInstance<X509Certificate>().firstOrNull()
            ?: throw VerificationException("$entryName has no X.509 signer")
    }

    private fun checkPinned(fingerprint: String, pinnedFingerprint: String) {
        if (!fingerprint.equals(pinnedFingerprint, true)) {
            throw VerificationException(
                "Repository signing key changed: pinned " +
                    "${ApkCertificates.abbreviate(pinnedFingerprint)}, " +
                    "got ${ApkCertificates.abbreviate(fingerprint)}"
            )
        }
    }

    private const val DRAIN_BUFFER_SIZE = 8 * 1024
}
