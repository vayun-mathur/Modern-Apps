package com.vayunmathur.appstore.data.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Fingerprint normalisation: F-Droid publishes lowercase hex while Play's
 * `CertificateSet.sha256` is base64url of the raw 32 bytes. Both must land on
 * the same lowercase-hex value or the signer comparison can never match.
 */
@RunWith(RobolectricTestRunner::class)
class FingerprintNormalizeTest {

    private val hex = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

    @Test
    fun `lowercase hex passes through unchanged`() {
        assertEquals(hex, ApkCertificates.normalizeFingerprint(hex))
    }

    @Test
    fun `uppercase hex is lowercased`() {
        assertEquals(hex, ApkCertificates.normalizeFingerprint(hex.uppercase()))
    }

    @Test
    fun `surrounding whitespace is tolerated`() {
        assertEquals(hex, ApkCertificates.normalizeFingerprint("  $hex\n"))
    }

    @Test
    fun `base64url of the raw bytes decodes to the same hex`() {
        // base64url(SHA-256("")) == "47DEQpj8HBSa-_TImW-5JCeuQeRkm5NMpJWZG3hSuFU".
        val base64url = "47DEQpj8HBSa-_TImW-5JCeuQeRkm5NMpJWZG3hSuFU"

        assertEquals(hex, ApkCertificates.normalizeFingerprint(base64url))
    }

    @Test
    fun `wrong-length values are rejected`() {
        assertNull(ApkCertificates.normalizeFingerprint("abcd"))
        assertNull(ApkCertificates.normalizeFingerprint("z".repeat(64)))
        assertNull(ApkCertificates.normalizeFingerprint(""))
    }

    @Test
    fun `file hashing matches the known empty-input vector`() {
        val file = kotlin.io.path.createTempFile(suffix = ".bin").toFile()
        try {
            assertEquals(hex, ApkCertificates.sha256(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `abbreviation shows the first eight bytes`() {
        assertEquals("E3:B0:C4:42:98:FC:1C:14", ApkCertificates.abbreviate(hex))
    }
}
