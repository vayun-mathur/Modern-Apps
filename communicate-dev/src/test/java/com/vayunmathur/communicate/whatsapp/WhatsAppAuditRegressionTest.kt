package com.vayunmathur.communicate.whatsapp

import com.vayunmathur.communicate.data.signal.SignalProtocol
import com.vayunmathur.communicate.data.whatsapp.WhatsAppProtocol
import com.vayunmathur.communicate.data.whatsapp.backup.Crypt15Decryptor
import com.vayunmathur.communicate.data.whatsapp.decodeNode
import com.vayunmathur.communicate.data.whatsapp.decryptMedia
import com.vayunmathur.communicate.data.whatsapp.e2e.WhatsAppE2E
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression tests for WhatsApp & Signal codec/crypto input validation bugs found during audit.
 */
class WhatsAppAuditRegressionTest {

    @Test
    fun parsePreKeyIdRejectsNegativeLengthDelimitedVarintWithoutLooping() {
        // Version byte 0x33, field 2 wire type 2 (0x12), length = 0xFFFFFFFF (-1 as Int).
        val crafted = byteArrayOf(
            0x33,
            0x12,
            0xFF.toByte(),
            0xFF.toByte(),
            0xFF.toByte(),
            0xFF.toByte(),
            0x0F,
            0x00,
        )
        assertNull(WhatsAppE2E.parsePreKeyIdFromMessage(crafted))
    }

    @Test
    fun crypt15DecryptorRejectsNegativeHeaderAndNestedVarintLengths() {
        val key = ByteArray(32) { 1 }
        val cacheDir = File(System.getProperty("java.io.tmpdir"))
        // Outer header length = 0xFFFFFFFF (-1 as Int).
        val badOuter = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x0F, 0x00)
        assertFailsWith<Crypt15Decryptor.DecryptException> {
            Crypt15Decryptor.decryptToFile(badOuter, key, cacheDir)
        }
        // Valid outer header len = 7, inner field 1 wire type 2 (0x0A) with length = -2 (0xFFFFFFFE).
        val badInner = byteArrayOf(
            0x07,
            0x0A,
            0xFE.toByte(),
            0xFF.toByte(),
            0xFF.toByte(),
            0xFF.toByte(),
            0x0F,
            0x00,
        )
        assertFailsWith<Crypt15Decryptor.DecryptException> {
            Crypt15Decryptor.decryptToFile(badInner, key, cacheDir)
        }
    }

    @Test
    fun binaryDecoderRejectsNegativeBinary32Length() {
        // Uncompressed frame (0x00), LIST_8 (248) size 1, tag BINARY_32 (254) length -1 (0xFFFFFFFF).
        val crafted = byteArrayOf(
            0x00,
            248.toByte(),
            0x01,
            254.toByte(),
            0xFF.toByte(),
            0xFF.toByte(),
            0xFF.toByte(),
            0xFF.toByte(),
        )
        assertFailsWith<IllegalStateException> {
            WhatsAppProtocol.decodeNode(crafted)
        }
    }

    @Test
    fun decryptMediaRejectsPayloadShorterThanMacLength() {
        val key = ByteArray(32) { 7 }
        assertFailsWith<SecurityException> {
            WhatsAppProtocol.decryptMedia(byteArrayOf(1, 2, 3), key, WhatsAppProtocol.MEDIA_KEY_IMAGE)
        }
    }

    @Test
    fun signalBytesToAciStringPreservesPniPrefixFor17ByteServiceId() {
        val uuid = UUID.fromString("12345678-1234-5678-9abc-def012345678")
        val raw16 = ByteBuffer.allocate(16).putLong(uuid.mostSignificantBits).putLong(uuid.leastSignificantBits).array()
        val aci17 = byteArrayOf(0x00) + raw16
        val pni17 = byteArrayOf(0x01) + raw16

        assertEquals(uuid.toString(), SignalProtocol.bytesToAciString(raw16))
        assertEquals(uuid.toString(), SignalProtocol.bytesToAciString(aci17))
        assertEquals("PNI:$uuid", SignalProtocol.bytesToAciString(pni17))
        assertTrue(SignalProtocol.bytesToAciString(pni17).startsWith("PNI:"))
    }
}
