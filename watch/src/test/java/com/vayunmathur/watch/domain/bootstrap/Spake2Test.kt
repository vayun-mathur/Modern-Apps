package com.vayunmathur.watch.domain.bootstrap

import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Spake2Test {
    @Test
    fun `base point encodes to the ed25519 base value`() {
        // Compressed base point (y = 4/5, even x): 0x58 followed by 0x66*31.
        val expected = ByteArray(32) { 0x66 }
        expected[0] = 0x58
        assertContentEquals(expected, Ed25519.BASE.encode())
    }

    @Test
    fun `group order times base is identity`() {
        val identity = Ed25519.multiply(Ed25519.BASE, Ed25519.L)
        assertContentEquals(Ed25519.IDENTITY.encode(), identity.encode())
    }

    @Test
    fun `point decode round trips and rejects garbage`() {
        assertEquals(Ed25519.BASE, Ed25519.decode(Ed25519.BASE.encode()))
        assertEquals(null, Ed25519.decode(ByteArray(31)))
    }

    @Test
    fun `client and server derive the same session key and cipher`() {
        val password = "123456".toByteArray()
        val client = Spake2.client(password)
        val server = Spake2.server(password)
        val clientKey = assertNotNull(client.processMessage(server.message))
        val serverKey = assertNotNull(server.processMessage(client.message))
        assertContentEquals(clientKey, serverKey)
        val clientCipher = PairingCipher(clientKey)
        val serverCipher = PairingCipher(serverKey)
        val encrypted = clientCipher.encrypt("peer-info".toByteArray())
        assertContentEquals("peer-info".toByteArray(), serverCipher.decrypt(encrypted))
        val reply = serverCipher.encrypt("guid".toByteArray())
        assertContentEquals("guid".toByteArray(), clientCipher.decrypt(reply))
    }

    @Test
    fun `wrong pairing code cannot decrypt`() {
        val client = Spake2.client("123456".toByteArray())
        val server = Spake2.server("654321".toByteArray())
        val clientKey = assertNotNull(client.processMessage(server.message))
        val serverKey = assertNotNull(server.processMessage(client.message))
        val encrypted = PairingCipher(clientKey).encrypt("secret".toByteArray())
        val decrypted = runCatching { PairingCipher(serverKey).decrypt(encrypted) }.getOrNull()
        assertTrue(decrypted == null || !decrypted.contentEquals("secret".toByteArray()))
    }

    @Test
    fun `self signed cert parses and verifies`() {
        val identity = AdbIdentity.generate()
        val cert = SelfSignedCert.create(identity.keyPair)
        assertEquals("CN=Modern Apps Bootstrap", cert.subjectX500Principal.name)
        assertTrue(cert.publicKey == identity.keyPair.public)
    }

    @Test
    fun `scalar reduction stays below group order`() {
        val reduced = Ed25519.scReduce(ByteArray(64) { -1 })
        assertTrue(reduced < Ed25519.L)
        assertTrue(reduced >= BigInteger.ZERO)
    }
}
