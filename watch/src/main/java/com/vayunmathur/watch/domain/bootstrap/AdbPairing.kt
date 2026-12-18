package com.vayunmathur.watch.domain.bootstrap

import java.io.InputStream
import java.io.OutputStream

/**
 * The ADB wireless pairing exchange (AOSP pairing_connection), run inside the
 * pairing TLS session: SPAKE2 messages first, then AES-GCM-encrypted PeerInfo
 * structs in both directions. The password is the pairing code bytes followed
 * by the 64-byte TLS exported key material, exactly as adbd constructs it.
 */
object AdbPairing {
    const val PEER_INFO_BYTES = 8192
    private const val HEADER_BYTES = 6
    private const val VERSION = 1
    private const val TYPE_SPAKE2 = 0
    private const val TYPE_PEER_INFO = 1
    private const val MAX_PAYLOAD = PEER_INFO_BYTES * 2
    private const val TYPE_RSA_PUB_KEY = 0

    /** Builds our 8192-byte PeerInfo: type byte + Android-format public key, zero-padded. */
    fun peerInfo(identity: AdbIdentity): ByteArray {
        val info = ByteArray(PEER_INFO_BYTES)
        info[0] = TYPE_RSA_PUB_KEY.toByte()
        val key = identity.encodedPublicKey()
        require(key.size < PEER_INFO_BYTES - 1) { "encoded ADB public key too large" }
        key.copyInto(info, 1)
        return info
    }

    /**
     * Runs the client side of the exchange over an established pairing TLS
     * stream and returns the device's PeerInfo bytes. Throws on any protocol
     * mismatch or decryption failure (wrong pairing code).
     */
    fun exchange(
        input: InputStream,
        output: OutputStream,
        password: ByteArray,
        ourPeerInfo: ByteArray,
    ): ByteArray {
        require(ourPeerInfo.size == PEER_INFO_BYTES)
        val spake = Spake2.client(password)
        writePacket(output, TYPE_SPAKE2, spake.message)
        val (type, payload) = readPacket(input)
        check(type == TYPE_SPAKE2) { "expected SPAKE2 message, got packet type $type" }
        val sessionKey =
            spake.processMessage(payload)
                ?: error("watch sent an invalid SPAKE2 message")
        val cipher = PairingCipher(sessionKey)
        writePacket(output, TYPE_PEER_INFO, cipher.encrypt(ourPeerInfo))
        val (infoType, infoPayload) = readPacket(input)
        check(infoType == TYPE_PEER_INFO) { "expected peer info, got packet type $infoType" }
        val decrypted = cipher.decrypt(infoPayload)
        check(decrypted.size == PEER_INFO_BYTES) { "unexpected peer info size ${decrypted.size}" }
        return decrypted
    }

    private fun writePacket(
        output: OutputStream,
        type: Int,
        payload: ByteArray,
    ) {
        val header = ByteArray(HEADER_BYTES)
        header[0] = VERSION.toByte()
        header[1] = type.toByte()
        header[2] = (payload.size ushr 24).toByte()
        header[3] = (payload.size ushr 16).toByte()
        header[4] = (payload.size ushr 8).toByte()
        header[5] = payload.size.toByte()
        output.write(header)
        output.write(payload)
        output.flush()
    }

    private fun readPacket(input: InputStream): Pair<Int, ByteArray> {
        val header = readExactly(input, HEADER_BYTES)
        check(header[0].toInt() == VERSION) { "pairing packet version mismatch" }
        val type = header[1].toInt()
        val length =
            ((header[2].toInt() and 0xff) shl 24) or
                ((header[3].toInt() and 0xff) shl 16) or
                ((header[4].toInt() and 0xff) shl 8) or
                (header[5].toInt() and 0xff)
        check(length in 1..MAX_PAYLOAD) { "pairing packet length out of range: $length" }
        return type to readExactly(input, length)
    }

    private fun readExactly(
        input: InputStream,
        count: Int,
    ): ByteArray {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buffer, offset, count - offset)
            check(read >= 0) { "pairing stream closed" }
            offset += read
        }
        return buffer
    }
}
