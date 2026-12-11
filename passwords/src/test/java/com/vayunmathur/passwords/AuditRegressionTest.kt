package com.vayunmathur.passwords

import com.vayunmathur.passwords.data.PASSKEY_LINK_DETACHED
import com.vayunmathur.passwords.data.Passkey
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.domain.Cbor
import com.vayunmathur.passwords.domain.DomainMatch
import com.vayunmathur.passwords.domain.TOTP
import com.vayunmathur.passwords.platform.PasskeyUtils
import com.vayunmathur.passwords.platform.buildBackupExportEntries
import com.vayunmathur.passwords.platform.cable.CborReader
import com.vayunmathur.passwords.platform.cable.Crypter
import com.vayunmathur.passwords.platform.cable.P256
import com.vayunmathur.passwords.platform.remapBackupEntries
import com.vayunmathur.passwords.sync.EntryMapper
import com.vayunmathur.passwords.ui.sanitizeUrl
import java.math.BigInteger
import javax.crypto.AEADBadTagException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuditRegressionTest {

    // ---- P256 invalid-curve / quadratic non-residue validation ----

    @Test fun p256RejectsOffCurveCompressedAndUncompressedPoints() {
        // x = 5: x^3 - 3x + b is a quadratic non-residue mod p for P-256.
        // Verify x = 5 really has no square root mod p, then confirm decodePoint rejects it.
        val p = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
        val b = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)
        var nonResidueX = BigInteger.ONE
        while (true) {
            val rhs = (nonResidueX.pow(3) - nonResidueX.multiply(BigInteger.valueOf(3)) + b).mod(p)
            val y = rhs.modPow((p + BigInteger.ONE).shiftRight(2), p)
            if (y.multiply(y).mod(p) != rhs) break
            nonResidueX = nonResidueX.add(BigInteger.ONE)
        }
        val xBytes = nonResidueX.toByteArray().let {
            if (it.size >= 32) it.copyOfRange(it.size - 32, it.size) else ByteArray(32 - it.size) + it
        }
        assertFailsWith<IllegalArgumentException> {
            P256.decodePoint(byteArrayOf(0x02) + xBytes)
        }
        assertFailsWith<IllegalArgumentException> {
            P256.decodePoint(byteArrayOf(0x03) + xBytes)
        }
        // Uncompressed point with (x=1, y=1) is not on P-256.
        val offCurveUncompressed = ByteArray(65).apply {
            this[0] = 0x04
            this[32] = 1
            this[64] = 1
        }
        assertFailsWith<IllegalArgumentException> {
            P256.decodePoint(offCurveUncompressed)
        }
        // Coordinates >= p must be rejected.
        val overflowCoord = ByteArray(33) { 0xFF.toByte() }.apply { this[0] = 0x02 }
        assertFailsWith<IllegalArgumentException> {
            P256.decodePoint(overflowCoord)
        }
    }

    // ---- Cbor 64-bit encoding & CTAP2 canonical map ordering ----

    @Test fun cborEncodesAndDecodes64BitIntegers() {
        val values = listOf(
            0xFFFF_FFFFL,
            0x1_0000_0000L,
            1_700_000_000_000L,
            Long.MAX_VALUE,
            -0x1_0000_0001L,
            -1_700_000_000_000L,
            Long.MIN_VALUE,
        )
        for (v in values) {
            assertEquals(v, CborReader.decode(Cbor.encode(v)), "round-trip failed for $v")
        }
    }

    @Test fun cborSortsMapKeysByMajorTypeBeforeLength() {
        // Key 24 (major 0, 2 bytes: 0x18 0x18) must sort before -1 (major 1, 1 byte: 0x20).
        val encoded = Cbor.encode(mapOf(-1L to "neg", 24L to "pos"))
        val decoded = CborReader.decode(encoded) as LinkedHashMap<*, *>
        assertEquals(listOf(24L, -1L), decoded.keys.toList())
    }

    @Test fun cborRejectsNullElementsKeysAndValuesCleanly() {
        assertFailsWith<IllegalArgumentException> { Cbor.encode(listOf("ok", null)) }
        assertFailsWith<IllegalArgumentException> { Cbor.encode(mapOf<Any?, Any?>(null to "v")) }
        assertFailsWith<IllegalArgumentException> { Cbor.encode(mapOf<Any?, Any?>("k" to null)) }
    }

    // ---- CborReader DoS / overflow / depth / uint64-range guards ----

    @Test fun cborReaderRejectsOverflowingLengthsAndExcessiveNesting() {
        // Byte string claiming 0x7FFF_FFFF bytes after 1-byte prefix (pos + n would overflow Int).
        val overflowBstr = byteArrayOf(
            0x5A.toByte(), 0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
        )
        assertFailsWith<IllegalStateException> { CborReader.decode(overflowBstr) }

        // Array claiming 0x7FFF_FFFF elements must fail cleanly without OOM.
        val hugeArray = byteArrayOf(
            0x9A.toByte(), 0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
        )
        assertFailsWith<IllegalStateException> { CborReader.decode(hugeArray) }

        // Map claiming 0x4000_0000 entries (n * 2 would overflow Int) must fail cleanly.
        val hugeMap = byteArrayOf(
            0xBA.toByte(), 0x40, 0x00, 0x00, 0x00,
        )
        assertFailsWith<IllegalStateException> { CborReader.decode(hugeMap) }

        // Deeply nested arrays must fail cleanly instead of StackOverflowError.
        val deep = ByteArray(100) { 0x81.toByte() } + byteArrayOf(0x00)
        assertFailsWith<IllegalStateException> { CborReader.decode(deep) }

        // Uint64 with bit 63 set (2^63) cannot fit in signed Long without flipping sign.
        val uint64HighBit = byteArrayOf(
            0x1B, 0x80.toByte(), 0, 0, 0, 0, 0, 0, 0,
        )
        assertFailsWith<IllegalStateException> { CborReader.decode(uint64HighBit) }
    }

    // ---- Crypter failed decrypt must not advance readSeq ----

    @Test fun crypterFailedDecryptDoesNotCorruptSequenceForNextValidMessage() {
        val keyA = ByteArray(32) { it.toByte() }
        val keyB = ByteArray(32) { (it + 1).toByte() }
        val sender = Crypter(readKey = keyB, writeKey = keyA)
        val receiver = Crypter(readKey = keyA, writeKey = keyB)

        val valid = sender.encrypt("hello".toByteArray())
        val tampered = valid.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }

        assertFailsWith<AEADBadTagException> { receiver.decrypt(tampered) }
        assertContentEquals("hello".toByteArray(), receiver.decrypt(valid))
    }

    // ---- TOTP otpauth URI, SHA-256/SHA-512, digits, period, hyphens ----

    @Test fun totpSupportsOtpauthUriAlgorithmsDigitsPeriodAndHyphens() {
        val b32 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
        assertEquals("287082", TOTP.generate("GEZD-GNBV-GY3T-QOJQ-GEZD-GNBV-GY3T-QOJQ", 59))
        assertEquals("287082", TOTP.generate("otpauth://totp/Example:alice?secret=$b32&issuer=Example", 59))
        // RFC 6238 Appendix B SHA-256 8-digit test vector (ASCII "12345678901234567890123456789012").
        val sha256Secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA"
        assertEquals(
            "46119246",
            TOTP.generate(
                "otpauth://totp/Test?secret=$sha256Secret&algorithm=SHA256&digits=8&period=30",
                59,
            ),
        )
        assertEquals(
            60L,
            TOTP.periodSeconds("otpauth://totp/Test?secret=$b32&period=60"),
        )
        assertEquals(30L, TOTP.periodSeconds(b32))
    }

    // ---- EntryMapper PEM passkey decode & non-double-wrapped otpauth ----

    @Test fun entryMapperDecodesKeePassXcPemPrivateKeyAndAvoidsDoubleWrappedOtp() {
        val rawBytes = byteArrayOf(0x30, 0x41, 0x02, 0x01, 0x00, 0x11, 0x22, 0x33)
        val b64 = java.util.Base64.getEncoder().encodeToString(rawBytes)
        val pem = "-----BEGIN PRIVATE KEY-----\n${b64.take(4)}\n${b64.drop(4)}\n-----END PRIVATE KEY-----\n"
        val pk = EntryMapper.toPasskey(
            mapOf(
                "KPEX_PASSKEY_RELYING_PARTY" to "example.com",
                "KPEX_PASSKEY_CREDENTIAL_ID" to "cred-1",
                "KPEX_PASSKEY_PRIVATE_KEY_PEM" to pem,
            ),
        )
        assertContentEquals(rawBytes, pk.privateKeyBytes)

        val uri = "otpauth://totp/Acme?secret=JBSWY3DPEHPK3PXP&algorithm=SHA256&digits=8"
        val pw = Password(name = "Acme", totpSecret = uri, syncId = "s1", updatedAt = 1000L)
        val fields = EntryMapper.toFields(pw)
        assertEquals(uri, fields["otp"])
    }

    // ---- KdbxBackupFormat export -> import preserves manual passkey links ----

    @Test fun backupExportImportRoundTripPreservesManualLinksWithoutLeakingSyncIds() {
        val pw = Password(
            id = 1,
            name = "Example",
            username = "alice",
            password = "secret",
            syncId = "real-device-pw-sync-id",
            updatedAt = 1_700_000_000_000L,
        )
        val linkedPk = Passkey(
            id = 10,
            rpId = "example.com",
            credentialId = "cred-linked",
            linkedPasswordSyncId = "real-device-pw-sync-id",
            syncId = "real-device-pk-sync-id",
            creationTime = 1_700_000_000_000L,
            lastUsedTime = 1_700_000_000_000L,
            updatedAt = 1_700_000_000_000L,
        )
        val detachedPk = linkedPk.copy(
            id = 11,
            credentialId = "cred-detached",
            linkedPasswordSyncId = PASSKEY_LINK_DETACHED,
            syncId = "real-device-pk-2",
        )
        val unlinkedPw = pw.copy(id = 2, name = "Other", syncId = "unlinked-pw-sync-id")

        var exportCounter = 0
        val exported = buildBackupExportEntries(
            passwords = listOf(pw, unlinkedPw),
            passkeys = listOf(linkedPk, detachedPk),
            nextSyncId = { "ephemeral-${++exportCounter}" },
        )
        // Real device syncIds never leak into the standalone backup.
        for (entry in exported) {
            assertNotEquals("real-device-pw-sync-id", entry[EntryMapper.FIELD_SYNC_ID])
            assertNotEquals("real-device-pk-sync-id", entry[EntryMapper.FIELD_SYNC_ID])
            assertNull(entry[EntryMapper.FIELD_MODIFIED])
        }

        var importCounter = 0
        val (restoredPws, restoredPks) = remapBackupEntries(exported) { "imported-${++importCounter}" }
        val restoredExample = restoredPws.first { it.name == "Example" }
        val byCred = restoredPks.associateBy { it.credentialId }
        assertEquals(restoredExample.syncId, byCred.getValue("cred-linked").linkedPasswordSyncId)
        assertEquals(PASSKEY_LINK_DETACHED, byCred.getValue("cred-detached").linkedPasswordSyncId)
    }

    // ---- DomainMatch fragment, sanitizeUrl uppercase scheme, RP-ID host validation ----

    @Test fun normalizeSiteStripsFragmentAndSanitizeUrlHandlesUppercaseScheme() {
        assertEquals("example.com", DomainMatch.normalizeSite("https://example.com#login"))
        assertEquals("HTTPS://example.com", sanitizeUrl("HTTPS://example.com"))
        assertEquals("HTTP://example.com", sanitizeUrl("HTTP://example.com"))
    }

    @Test fun rpIdHostValidationEnforcesWebAuthnRules() {
        assertTrue(PasskeyUtils.isValidRpIdForHost("example.com", "example.com"))
        assertTrue(PasskeyUtils.isValidRpIdForHost("example.com", "www.example.com"))
        assertTrue(PasskeyUtils.isValidRpIdForHost("EXAMPLE.COM", "login.example.com"))
        assertFalse(PasskeyUtils.isValidRpIdForHost("www.example.com", "example.com"))
        assertFalse(PasskeyUtils.isValidRpIdForHost("google.com", "evil.com"))
        assertFalse(PasskeyUtils.isValidRpIdForHost("example.com", "notexample.com"))
        assertFalse(PasskeyUtils.isValidRpIdForHost("0.1", "127.0.0.1"))
        assertTrue(PasskeyUtils.isValidRpIdForHost("127.0.0.1", "127.0.0.1"))
    }
}
