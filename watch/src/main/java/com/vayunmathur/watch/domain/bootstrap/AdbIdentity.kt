package com.vayunmathur.watch.domain.bootstrap

import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.Cipher

/**
 * The phone's ADB identity for bootstrap: one RSA-2048 keypair, generated on
 * first use and kept in app-private storage by the caller. The public half is
 * encoded in Android's adb format (little-endian RSAPublicKey struct, base64)
 * because that is the only form adbd accepts in an AUTH RSAPUBLICKEY reply
 * and wireless pairing PeerInfo.
 */
class AdbIdentity(
    val keyPair: KeyPair,
) {
    private val publicKey get() = keyPair.public as RSAPublicKey
    private val privateKey get() = keyPair.private as RSAPrivateKey

    /**
     * Signs an adbd AUTH_TOKEN (already a 20-byte raw SHA-1 digest, not data to
     * hash again) with PKCS#1 v1.5 SHA-1 DigestInfo padding, matching AOSP
     * `adb_auth_sign` / `libadb-android` `AndroidPubkey.adbAuthSign`.
     */
    fun signToken(token: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, privateKey)
        cipher.update(RSA_SHA1_PKCS1_PADDING)
        return cipher.doFinal(token)
    }

    /** `base64(struct) + " name@host"` payload for AUTH RSAPUBLICKEY and pairing PeerInfo. */
    fun encodedPublicKey(name: String = "modernapps@watch"): ByteArray {
        val modulus = publicKey.modulus
        val words = WORDS_2048
        val modulusWords = toLittleEndianWords(modulus, words)
        // n0inv = -(modulus^-1) mod 2^32 (Montgomery inverse of the low word),
        // not the two's-complement negation: adbd validates this field when it
        // decodes the stored key to authorize the TLS client certificate.
        val n0inv =
            modulusWords[0]
                .toBigInteger()
                .modInverse(TWO_32)
                .negate()
                .mod(TWO_32)
        val rr = BigInteger.ONE.shiftLeft(2 * 32 * words).mod(modulus)
        val struct = ByteArray(8 + words * 4 + words * 4 + 4)
        putU32(struct, 0, words.toLong())
        putU32(struct, 4, n0inv.toLong())
        writeWords(struct, 8, modulusWords)
        writeWords(struct, 8 + words * 4, toLittleEndianWords(rr, words))
        putU32(struct, 8 + words * 8, publicKey.publicExponent.toLong())
        val encoded = Base64.getEncoder().encodeToString(struct)
        return "$encoded $name".toByteArray(Charsets.US_ASCII)
    }

    /** Key-generation and struct-encoding constants. */
    companion object {
        private const val WORDS_2048 = 64
        private val TWO_32 = BigInteger.ONE.shiftLeft(32)

        /** 256-byte RSA-2048 PKCS#1 v1.5 prefix for a 20-byte SHA-1 DigestInfo (236 bytes + 20-byte token). */
        private val RSA_SHA1_PKCS1_PADDING: ByteArray =
            byteArrayOf(0x00, 0x01) +
                ByteArray(218) { 0xff.toByte() } +
                byteArrayOf(
                    0x00,
                    0x30,
                    0x21,
                    0x30,
                    0x09,
                    0x06,
                    0x05,
                    0x2b,
                    0x0e,
                    0x03,
                    0x02,
                    0x1a,
                    0x05,
                    0x00,
                    0x04,
                    0x14,
                )

        fun generate(): AdbIdentity =
            AdbIdentity(KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair())

        private fun toLittleEndianWords(
            value: BigInteger,
            words: Int,
        ): List<Long> {
            val bytes = value.toByteArray()
            val result = MutableList(words) { 0L }
            for (i in 0 until words) {
                var word = 0L
                for (j in 0 until 4) {
                    val index = bytes.size - 1 - (i * 4 + j)
                    val byte = if (index >= 0) bytes[index].toInt() and 0xff else 0
                    word = word or (byte.toLong() shl (8 * j))
                }
                result[i] = word
            }
            return result
        }

        private fun writeWords(
            target: ByteArray,
            offset: Int,
            words: List<Long>,
        ) {
            words.forEachIndexed { index, word -> putU32(target, offset + index * 4, word) }
        }

        private fun putU32(
            buffer: ByteArray,
            offset: Int,
            value: Long,
        ) {
            buffer[offset] = value.toByte()
            buffer[offset + 1] = (value ushr 8).toByte()
            buffer[offset + 2] = (value ushr 16).toByte()
            buffer[offset + 3] = (value ushr 24).toByte()
        }
    }
}
