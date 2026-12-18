package com.vayunmathur.watch.domain.bootstrap

import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFails

class AdbPairingTest {
    @Test
    fun `pairing exchange round trips peer info in both directions`() {
        val clientToServer = PipedOutputStream()
        val serverIn = PipedInputStream(clientToServer, 64 * 1024)
        val serverToClient = PipedOutputStream()
        val clientIn = PipedInputStream(serverToClient, 64 * 1024)
        val password = "123456".toByteArray() + ByteArray(64) { 7 }
        val clientIdentity = AdbIdentity.generate()
        val serverIdentity = AdbIdentity.generate()
        var serverSeen: ByteArray? = null

        val server =
            thread {
                // Server half of the same exchange, mirrored from AOSP roles.
                val spake = Spake2.server(password)
                writePacketForTest(serverToClient, 0, spake.message)
                val (type, payload) = readPacketForTest(serverIn)
                check(type == 0)
                val key = checkNotNull(spake.processMessage(payload))
                val cipher = PairingCipher(key)
                val (infoType, infoPayload) = readPacketForTest(serverIn)
                check(infoType == 1)
                serverSeen = cipher.decrypt(infoPayload)
                writePacketForTest(serverToClient, 1, cipher.encrypt(AdbPairing.peerInfo(serverIdentity)))
            }

        val theirInfo =
            AdbPairing.exchange(
                clientIn,
                clientToServer,
                password,
                AdbPairing.peerInfo(clientIdentity),
            )
        server.join(10_000)
        assertContentEquals(AdbPairing.peerInfo(serverIdentity), theirInfo)
        assertContentEquals(AdbPairing.peerInfo(clientIdentity), serverSeen)
    }

    @Test
    fun `pairing exchange fails on the wrong code`() {
        val clientToServer = PipedOutputStream()
        val serverIn = PipedInputStream(clientToServer, 64 * 1024)
        val serverToClient = PipedOutputStream()
        val clientIn = PipedInputStream(serverToClient, 64 * 1024)
        val server =
            thread {
                runCatching {
                    val spake = Spake2.server("654321".toByteArray() + ByteArray(64) { 7 })
                    writePacketForTest(serverToClient, 0, spake.message)
                    val (_, payload) = readPacketForTest(serverIn)
                    val key = checkNotNull(spake.processMessage(payload))
                    val cipher = PairingCipher(key)
                    writePacketForTest(
                        serverToClient,
                        1,
                        cipher.encrypt(AdbPairing.peerInfo(AdbIdentity.generate())),
                    )
                    readPacketForTest(serverIn)
                }
            }
        assertFails {
            AdbPairing.exchange(
                clientIn,
                clientToServer,
                "123456".toByteArray() + ByteArray(64) { 7 },
                AdbPairing.peerInfo(AdbIdentity.generate()),
            )
        }
        server.join(10_000)
    }

    private fun writePacketForTest(
        out: PipedOutputStream,
        type: Int,
        payload: ByteArray,
    ) {
        val header = ByteArray(6)
        header[0] = 1
        header[1] = type.toByte()
        header[2] = (payload.size ushr 24).toByte()
        header[3] = (payload.size ushr 16).toByte()
        header[4] = (payload.size ushr 8).toByte()
        header[5] = payload.size.toByte()
        out.write(header)
        out.write(payload)
        out.flush()
    }

    private fun readPacketForTest(input: PipedInputStream): Pair<Int, ByteArray> {
        fun exactly(count: Int): ByteArray {
            val buffer = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = input.read(buffer, offset, count - offset)
                check(read >= 0)
                offset += read
            }
            return buffer
        }
        val header = exactly(6)
        val length =
            ((header[2].toInt() and 0xff) shl 24) or
                ((header[3].toInt() and 0xff) shl 16) or
                ((header[4].toInt() and 0xff) shl 8) or
                (header[5].toInt() and 0xff)
        return header[1].toInt() to exactly(length)
    }
}
