package com.vayunmathur.library.rageshake

import com.vayunmathur.e2ee.Pqc
import java.security.MessageDigest
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Post-quantum public-key encryption for Rageshake reports using FIPS 203
 * ML-KEM-768 key encapsulation, SHA-256 single-step KDF, and AES-256-GCM
 * (via `:library:e2ee-p2p`'s [Pqc]).
 *
 * Wire format of `payload.enc`:
 * `[8B ASCII "MARSPQC1"][4B BE encapLen][ML-KEM-768 encap][12B IV][AES-256-GCM ciphertext || 16B tag]`
 *
 * Only the recipient's X.509 SPKI public key DER is embedded here; the matching
 * private key stays off-device so reports remain confidential in transit and at rest.
 */
object RageshakeEncryption {
    /** Wire identifier recorded in outer `manifest.json`. */
    const val SCHEME_NAME = "ml-kem-768-sha256-aes256gcm"

    /** First 16 lowercase hex chars of SHA-256(recipient ML-KEM-768 SPKI DER). */
    const val RECIPIENT_KEY_ID = "7cd26739f5f8a7e7"

    /** 8-byte ASCII magic header prepended to `payload.enc`. */
    const val MAGIC_STRING = "MARSPQC1"

    private val MAGIC_BYTES: ByteArray = MAGIC_STRING.toByteArray(Charsets.US_ASCII)

    /** Base64-encoded X.509 SPKI DER of the recipient's ML-KEM-768 public key (1206 bytes). */
    internal val RECIPIENT_PUBLIC_KEY_DER_B64: String =
        "MIIEsjALBglghkgBZQMEBAIDggShANx8DfchPHvEM1o6QvL7Yes6FCiBsxcFT66hICFEzrOHF7U6W0r5nk9SlFu1lYLnkPcV" +
            "qzUUa92Tpcy0ZdHXs/FRgnGiQXW1BDe8V0SCTAGmJOWgXyxnI7E1DLyBSJV1kTSzbQvmpGfcZ37xtdojQsrZDBbLYx88" +
            "JTvnH7GZrOhoLZM7rgX6gBAQhNVwkWyEkoeyGhQwAiVWOw05QvIoChJFWTAjlikVEBo2OSWcuGLUOdDIs1qmvKySYsqq" +
            "RVYaEIm0TYvcTEYJz1hxvH7Rnfg8k/25XBMyba13LrtCVpe6ic6ciq7TRjiGJegIlIjHf9ijj7NWuOnroP74pVtXXWup" +
            "rKjzN44DtnSlUSnhmzznVTn4l8qYgISXNiPEEobchMMrW+takx33eiRgzqy6gonYFASiMcs8dBqhzokkawQ7r3sGewTY" +
            "DxnWkkB3mfsbshwAEzglQ/GpQi1YO3niDv7kbrIAad4QFXuDmj+cLRGJh7NjrY6HcasIPlZrd8O6fZzMSEZWos0pjQfz" +
            "EEdaZ67EYennv2wXrvHbXFI7MFkliufbc31Kibypby4wxo8hOKawwbMChOGiBc6aFU1bu1HoBj42g/90D9MmiHJ8LrfQi" +
            "CVnhdzDaFQDl/9WnY4xsUARc2xSf5Xli8ycXlTxDOIBGSRWdWsbT9kmNBjIbu54panHGjFDPzDgSUfTf0SRKxgwf3Jcph" +
            "NFIyDmhQi7qg55mAb7j32HzbO0fUVmBGWrjbwTenu2HgEFXDOklQllxUNwCQVCRfUId8/KG+czvdqMScQ4ujCCLaR0bf" +
            "HqLiNMfalLdC9Yb5X2XKG6pVyABJI0ukKXhx4ywwckftZhLiOLtzNzgcvII1EAMCFqPBNmuqZoVSySiKKKKfKJScLJhe" +
            "5iZug2uxU8x6gcepSBgOygTCNqBZh5tKAkeEynvoCqT2ZGdjw3nzJ6xoC6n567SOZ7BxUjsWKpNlPnQ3RXCTvqe7ihG5" +
            "KBaMf4rxprlMhZdlqSboTjIR3cOK+MMzw1szdraPHcbR1lKaklOg1RMfXxFTB4aFXaqh5cvf12nAjVQvuzD6pVZ+V2Kh" +
            "y7WHxIDK11QL+6nbbkr4ikq7X3FsrbqOtXQj72Ah7Es8LFetvUycByo0O8Q7+crZ5qbkaFMPKajnGqQQUlSWygnURlMM" +
            "wQUNJIkpCDf9MlLKNTIoVTDQeoEPx1T3hDKndIVx9gffNywL4SAvPRdnSpkaJqn9VBKINxdBiWgFuQsQkZPuyVLYE7ip" +
            "R8JCncc4q4ST1kWqpAY4P6Ax6IbqGEfkCircUnnaa1iY1QVdGWRpsgZ8JGnS9oXNlnegA3BS6QkyK1vaDhCMM5iT7zd8k" +
            "RQesZUlTnb1gCC66LqNEsog/2WN5qTxEnjcu8wlj6m7v5P1UgOO7XaTkEniRknveYE/kYJr4ROcgUa5BjZb9Sn8S2Q+I" +
            "cofGRmbnWLYPyn8OSQsvqoQEhcPpRfeQkG8e4G8KAzwJkgF+yudpFtW/7NwH7mFFiOLF3tfw8LCcRu0MVL6CiLpj5poU" +
            "OUV2xfJuW+JqeZY2Q8g8ehNQloqYVsVWw1TZZ"

    private const val KEY_ID_BYTES = 8
    private const val HEX_MASK = 0xFF

    /** Decode the embedded default recipient ML-KEM-768 SPKI public key DER. */
    @OptIn(ExperimentalEncodingApi::class)
    fun defaultRecipientPublicKeyDer(): ByteArray = Base64.decode(RECIPIENT_PUBLIC_KEY_DER_B64)

    /** Compute the 16-char lowercase hex key ID (`SHA-256(publicKeyDer)[0..8]`). */
    fun keyId(publicKeyDer: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKeyDer)
        return buildString(KEY_ID_BYTES * 2) {
            for (i in 0 until KEY_ID_BYTES) {
                val b = digest[i].toInt() and HEX_MASK
                append(HEX_CHARS[b ushr 4])
                append(HEX_CHARS[b and 0x0F])
            }
        }
    }

    /**
     * Encrypt [innerZipBytes] to [recipientPubDer] using ML-KEM-768 + AES-256-GCM.
     * Throws on invalid input or unavailable native PQC library (never falls back to plaintext).
     */
    fun encryptPayload(
        innerZipBytes: ByteArray,
        recipientPubDer: ByteArray = defaultRecipientPublicKeyDer(),
    ): ByteArray {
        require(innerZipBytes.isNotEmpty()) { "inner report zip is empty" }
        require(recipientPubDer.isNotEmpty()) { "recipient public key is empty" }
        val ciphertext = Pqc.encryptTo(Pqc.bundle(recipientPubDer, ByteArray(0)), innerZipBytes)
        val out = ByteArray(MAGIC_BYTES.size + ciphertext.size)
        MAGIC_BYTES.copyInto(out, 0)
        ciphertext.copyInto(out, MAGIC_BYTES.size)
        return out
    }

    /**
     * Decrypt a `MARSPQC1` [encryptedBlob] using [recipientPrivDer] (PKCS#8 ML-KEM-768 DER).
     * Throws on bad magic, wrong key, or failed AES-256-GCM tag verification.
     */
    fun decryptPayload(
        encryptedBlob: ByteArray,
        recipientPrivDer: ByteArray,
    ): ByteArray {
        require(encryptedBlob.size > MAGIC_BYTES.size) {
            "encrypted payload too short: ${encryptedBlob.size}"
        }
        for (i in MAGIC_BYTES.indices) {
            require(encryptedBlob[i] == MAGIC_BYTES[i]) { "missing $MAGIC_STRING magic header" }
        }
        require(recipientPrivDer.isNotEmpty()) { "recipient private key is empty" }
        val body = encryptedBlob.copyOfRange(MAGIC_BYTES.size, encryptedBlob.size)
        return Pqc.decrypt(recipientPrivDer, body)
    }

    private const val HEX_CHARS = "0123456789abcdef"
}
