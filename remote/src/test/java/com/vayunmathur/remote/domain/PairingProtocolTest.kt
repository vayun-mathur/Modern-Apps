package com.vayunmathur.remote.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.MessageDigest
import java.util.Locale

class PairingProtocolTest {
    @Test
    fun `normalize and validate pairing codes`() {
        assertEquals("A1B2C3", PairingProtocol.normalizeCode(" a1-b2 c3 "))
        assertTrue(PairingProtocol.isValidCodeFormat("09afEF"))
        assertFalse(PairingProtocol.isValidCodeFormat("12345"))
        assertFalse(PairingProtocol.isValidCodeFormat("12345G"))
    }

    @Test
    fun `computeSecret matches Polo SHA-256 unsigned-bytes specification`() {
        // High-bit-set moduli force BigInteger.toByteArray() to prepend a 0x00 sign byte.
        val clientModHex = "ff112233445566778899aabbccddeeff"
        val serverModHex = "ee00112233445566778899aabbccddee"
        val clientMod = BigInteger(clientModHex, 16)
        val clientExp = BigInteger.valueOf(65537)
        val serverMod = BigInteger(serverModHex, 16)
        val serverExp = BigInteger.valueOf(65537)
        val nonce = byteArrayOf(0x3A, 0x7F)

        val expectedDigest = sha256OfHex(clientModHex, "010001", serverModHex, "010001", "3a7f")
        val validCode = formatCode(expectedDigest[0].toInt() and 0xFF, nonce)
        val ok = PairingProtocol.computeSecret(clientMod, clientExp, serverMod, serverExp, validCode)
        assertTrue(ok is PairingProtocol.SecretResult.Valid)
        assertArrayEquals(expectedDigest, (ok as PairingProtocol.SecretResult.Valid).secret)

        val badCode = formatCode((expectedDigest[0].toInt() xor 0xFF) and 0xFF, nonce)
        assertEquals(
            PairingProtocol.SecretResult.CheckByteMismatch,
            PairingProtocol.computeSecret(clientMod, clientExp, serverMod, serverExp, badCode),
        )
        assertEquals(
            PairingProtocol.SecretResult.InvalidFormat,
            PairingProtocol.computeSecret(clientMod, clientExp, serverMod, serverExp, "ZZZZZZ"),
        )
    }

    @Test
    fun `pairing messages encode and decode cleanly`() {
        val messages =
            listOf(
                PairingProtocol.Message(
                    payload = PairingProtocol.Payload.PairingRequest("com.vayunmathur.remote", "Pixel 9"),
                ),
                PairingProtocol.Message(
                    payload = PairingProtocol.Payload.PairingRequestAck("Living Room TV"),
                ),
                PairingProtocol.Message(
                    payload =
                        PairingProtocol.Payload.PairingOption(
                            inputEncodings = listOf(PairingProtocol.Encoding(3, 6)),
                            preferredRole = 1,
                        ),
                ),
                PairingProtocol.Message(
                    payload =
                        PairingProtocol.Payload.PairingConfiguration(
                            encoding = PairingProtocol.Encoding(3, 6),
                            clientRole = 1,
                        ),
                ),
                PairingProtocol.Message(payload = PairingProtocol.Payload.PairingConfigurationAck),
                PairingProtocol.Message(
                    payload = PairingProtocol.Payload.PairingSecret(ByteArray(32) { it.toByte() }),
                ),
                PairingProtocol.Message(
                    status = PairingProtocol.STATUS_BAD_SECRET,
                    payload = PairingProtocol.Payload.PairingSecretAck(ByteArray(32) { (31 - it).toByte() }),
                ),
            )

        messages.forEach { original ->
            assertEquals(original, PairingProtocol.decode(PairingProtocol.encode(original)))
        }
    }

    private fun sha256OfHex(vararg parts: String): ByteArray =
        MessageDigest.getInstance("SHA-256").run {
            parts.forEach { hex ->
                update(ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() })
            }
            digest()
        }

    private fun formatCode(
        checkByte: Int,
        nonce: ByteArray,
    ): String = "%02X%02X%02X".format(Locale.US, checkByte, nonce[0].toInt() and 0xFF, nonce[1].toInt() and 0xFF)
}
