package com.vayunmathur.watch.domain.bootstrap

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * BoringSSL spake25519 (the SPAKE2 variant adbd speaks), transcribed from
 * BoringSSL's spake25519.cc: Alice (client) masks with M and unmasks with N,
 * Bob vice versa; the session key is SHA-512 over the length-prefixed
 * transcript (names, both messages, DH share, password hash). The password
 * scalar is adjusted by multiples of the group order until it is a multiple
 * of eight, matching BoringSSL's cofactor workaround bit-for-bit in effect.
 */
class Spake2 private constructor(
    private val isClient: Boolean,
    password: ByteArray,
    privateScalar: BigInteger,
) {
    private val passwordHash: ByteArray = MessageDigest.getInstance("SHA-512").digest(password)
    private val passwordScalar: BigInteger =
        adjustPasswordScalar(
            Ed25519.scReduce(MessageDigest.getInstance("SHA-512").digest(password)),
        )
    private val privateScalar: BigInteger = privateScalar

    /** Our 32-byte SPAKE2 message to send to the peer. */
    val message: ByteArray

    init {
        val ephemeral = Ed25519.multiply(Ed25519.BASE, privateScalar)
        val mask = Ed25519.multiply(if (isClient) POINT_M else POINT_N, passwordScalar)
        message = Ed25519.add(ephemeral, mask).encode()
    }

    /** Derives the 64-byte session key from the peer's message, or null if it is not a valid point. */
    fun processMessage(theirMessage: ByteArray): ByteArray? {
        val peerStar = Ed25519.decode(theirMessage) ?: return null
        val peerMask = Ed25519.multiply(if (isClient) POINT_N else POINT_M, passwordScalar)
        val peerEphemeral = Ed25519.subtract(peerStar, peerMask)
        val dhEncoded = Ed25519.multiply(peerEphemeral, privateScalar).encode()
        val sha = MessageDigest.getInstance("SHA-512")

        fun update(data: ByteArray) {
            val length = ByteArray(LONG_BYTES)
            var remaining = data.size.toLong()
            for (i in 0 until LONG_BYTES) {
                length[i] = remaining.toByte()
                remaining = remaining ushr 8
            }
            sha.update(length)
            sha.update(data)
        }
        val clientName = CLIENT_NAME
        val serverName = SERVER_NAME
        if (isClient) {
            update(clientName)
            update(serverName)
            update(message)
            update(theirMessage)
        } else {
            update(clientName)
            update(serverName)
            update(theirMessage)
            update(message)
        }
        update(dhEncoded)
        update(passwordHash)
        return sha.digest()
    }

    /** Roles, protocol names and the fixed M/N mask points. */
    companion object {
        private const val LONG_BYTES = 8
        private val CLIENT_NAME = "adb pair client".toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
        private val SERVER_NAME = "adb pair server".toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
        private val POINT_M =
            checkNotNull(
                Ed25519.decode(hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e")),
            )
        private val POINT_N =
            checkNotNull(
                Ed25519.decode(hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778")),
            )

        fun client(
            password: ByteArray,
            random: SecureRandom = SecureRandom(),
        ): Spake2 = Spake2(true, password, newPrivateScalar(random))

        fun server(
            password: ByteArray,
            random: SecureRandom = SecureRandom(),
        ): Spake2 = Spake2(false, password, newPrivateScalar(random))

        private fun newPrivateScalar(random: SecureRandom): BigInteger {
            val bytes = ByteArray(64)
            random.nextBytes(bytes)
            return Ed25519.scReduce(bytes) * BigInteger.valueOf(8)
        }

        private fun adjustPasswordScalar(reduced: BigInteger): BigInteger {
            val remainder = (reduced % BigInteger.valueOf(8)).toInt()
            if (remainder == 0) return reduced
            return reduced + Ed25519.L * BigInteger.valueOf((8 - remainder).toLong())
        }

        private fun hex(text: String): ByteArray =
            ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}

/**
 * The pairing cipher from AOSP pairing_auth: HKDF-SHA256 over the SPAKE2
 * session key (info "adb pairing_auth aes-128-gcm key", 16-byte key), then
 * AES-128-GCM with a 12-byte nonce whose first 8 bytes are a little-endian
 * sequence counter, counted independently per direction.
 */
class PairingCipher(
    sessionKey: ByteArray,
) {
    private val key: SecretKeySpec = SecretKeySpec(hkdf(sessionKey), "AES")
    private var encryptSequence = 0L
    private var decryptSequence = 0L

    fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce(encryptSequence++)))
        return cipher.doFinal(plaintext)
    }

    fun decrypt(ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce(decryptSequence++)))
        return cipher.doFinal(ciphertext)
    }

    private fun nonce(sequence: Long): ByteArray {
        val nonce = ByteArray(NONCE_BYTES)
        var remaining = sequence
        for (i in 0 until LONG_BYTES) {
            nonce[i] = remaining.toByte()
            remaining = remaining ushr 8
        }
        return nonce
    }

    /** HKDF parameters for the AES-128-GCM pairing key. */
    companion object {
        private const val TAG_BITS = 128
        private const val NONCE_BYTES = 12
        private const val LONG_BYTES = 8
        private const val KEY_BYTES = 16
        private val INFO = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.US_ASCII)

        private fun hkdf(ikm: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(ByteArray(HASH_BYTES), "HmacSHA256"))
            val prk = mac.doFinal(ikm)
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(INFO)
            mac.update(1)
            return mac.doFinal().copyOf(KEY_BYTES)
        }

        private const val HASH_BYTES = 32
    }
}
