package com.vayunmathur.watch.domain.bootstrap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.crypto.Cipher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdbProtocolTest {
    @Test
    fun `message framing round trips header checksum and payload`() {
        val original = AdbProtocol.Message(AdbProtocol.CNXN, AdbProtocol.VERSION_MIN, 4096, "host::".toByteArray())
        val bytes = ByteArrayOutputStream()
        original.writeTo(bytes)
        val parsed = AdbProtocol.Message.readFrom(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(AdbProtocol.CNXN, parsed.command)
        assertEquals(AdbProtocol.VERSION_MIN, parsed.arg0)
        assertEquals(4096, parsed.arg1)
        assertEquals("host::", parsed.payload.decodeToString())
    }

    @Test
    fun `protocol command constants match four-character ASCII tags`() {
        fun tag(text: String): Int =
            (text[0].code and 0xff) or
                ((text[1].code and 0xff) shl 8) or
                ((text[2].code and 0xff) shl 16) or
                ((text[3].code and 0xff) shl 24)
        assertEquals(tag("SYNC"), AdbProtocol.SYNC)
        assertEquals(tag("CNXN"), AdbProtocol.CNXN)
        assertEquals(tag("OPEN"), AdbProtocol.OPEN)
        assertEquals(tag("OKAY"), AdbProtocol.OKAY)
        assertEquals(tag("CLSE"), AdbProtocol.CLSE)
        assertEquals(tag("WRTE"), AdbProtocol.WRTE)
        assertEquals(tag("AUTH"), AdbProtocol.AUTH)
        assertEquals(tag("STLS"), AdbProtocol.STLS)
    }

    @Test
    fun `v0x01000001 readFrom accepts zero checksum when skipChecksum is enabled`() {
        val bytes = ByteArrayOutputStream()
        AdbProtocol.Message(AdbProtocol.WRTE, 1, 2, "hello".toByteArray()).writeTo(bytes)
        val raw = bytes.toByteArray()
        // Zero out the data_check field (bytes 16..19), as Android 9+ adbd does.
        for (i in 16..19) raw[i] = 0
        val parsed = AdbProtocol.Message.readFrom(ByteArrayInputStream(raw), skipChecksum = true)
        assertEquals("hello", parsed.payload.decodeToString())
    }

    @Test
    fun `checksum sums unsigned bytes`() {
        assertEquals(0, AdbProtocol.checksum(ByteArray(0)))
        assertEquals(255 + 1, AdbProtocol.checksum(byteArrayOf(-1, 1)))
    }

    @Test
    fun `identity encodes an android public key and signs raw auth tokens`() {
        val identity = AdbIdentity.generate()
        val encoded = identity.encodedPublicKey().decodeToString()
        assertTrue(encoded.endsWith(" modernapps@watch"))
        val struct = Base64.getDecoder().decode(encoded.substringBefore(' '))
        // 2048-bit struct: 8 header + 64 modulus words + 64 rr words + exponent.
        assertEquals(8 + 64 * 4 + 64 * 4 + 4, struct.size)

        // n0inv (second word) must satisfy modulus_low * n0inv = -1 (mod 2^32).
        fun u32(offset: Int): Long =
            (struct[offset].toLong() and 0xff) or
                ((struct[offset + 1].toLong() and 0xff) shl 8) or
                ((struct[offset + 2].toLong() and 0xff) shl 16) or
                ((struct[offset + 3].toLong() and 0xff) shl 24)
        val modulusLow = u32(8)
        val n0inv = u32(4)
        assertEquals(0xffffffffL, (modulusLow * n0inv) and 0xffffffffL)
        // signToken signs the raw 20-byte SHA-1 token with PKCS#1 v1.5 DigestInfo padding (no double hash).
        val token = ByteArray(20) { it.toByte() }
        val signed = identity.signToken(token)
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, identity.keyPair.public)
        val recovered = cipher.doFinal(signed)
        assertEquals(token.toList(), recovered.takeLast(token.size))
    }
}
