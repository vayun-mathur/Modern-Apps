package com.vayunmathur.passwords.data

import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Field-level AES-256-GCM cryptography for vault secrets stored in Room.
 *
 * Non-secret autofill and passkey lookup metadata (`name`, `websites`, `rpId`, `credentialId`,
 * `userName`, timestamps, and sync IDs) remain readable in SQLite while the vault is locked so
 * autofill can decide whether a page has saved credentials before prompting for biometrics.
 * Secret columns are encrypted with per-column AAD bindings under a 32-byte DEK derived from the
 * biometric-unwrapped vault passphrase.
 */
object VaultCrypto {
    const val DEK_BYTES: Int = 32
    const val PREFIX_V1: String = "v1:"

    private const val IV_BYTES: Int = 12
    private const val TAG_BITS: Int = 128
    private const val TAG_BYTES: Int = 16
    private const val CIPHER_TRANSFORMATION: String = "AES/GCM/NoPadding"
    private const val KDF_DOMAIN_PREFIX: String = "modern-apps:passwords:vault-dek:v1:"

    // Binary prefix "MAV1": PKCS#8 DER private keys always begin with 0x30 (ASN.1 SEQUENCE),
    // never 0x4D, so encrypted blobs are unambiguously distinguishable from legacy plaintext keys.
    private val BYTES_PREFIX_V1: ByteArray = byteArrayOf(0x4D, 0x41, 0x56, 0x31)

    const val AAD_PASSWORD_USERNAME: String = "password:username"
    const val AAD_PASSWORD_EMAIL: String = "password:email"
    const val AAD_PASSWORD_PASSWORD: String = "password:password"
    const val AAD_PASSWORD_NOTE: String = "password:note"
    const val AAD_PASSWORD_TOTP_SECRET: String = "password:totpSecret"
    const val AAD_PASSKEY_PRIVATE_KEY: String = "passkey:privateKeyBytes"

    private val secureRandom = SecureRandom()

    /** Derives the 32-byte AES-256 DEK from the biometric-unwrapped vault [passphrase]. */
    fun deriveDek(passphrase: String): ByteArray {
        val input = (KDF_DOMAIN_PREFIX + passphrase).toByteArray(Charsets.UTF_8)
        return try {
            MessageDigest.getInstance("SHA-256").digest(input)
        } finally {
            input.fill(0)
        }
    }

    /** True when [stored] carries the v1 ciphertext envelope prefix. */
    fun isEncryptedString(stored: String): Boolean = stored.startsWith(PREFIX_V1)

    /** True when [stored] begins with the binary `MAV1` ciphertext header. */
    fun isEncryptedBytes(stored: ByteArray): Boolean =
        stored.size >= BYTES_PREFIX_V1.size &&
            stored[0] == BYTES_PREFIX_V1[0] &&
            stored[1] == BYTES_PREFIX_V1[1] &&
            stored[2] == BYTES_PREFIX_V1[2] &&
            stored[3] == BYTES_PREFIX_V1[3]

    /** Encrypts non-empty [plaintext] with AES-256-GCM bound to [aad]; empty stays empty. */
    fun encryptString(
        plaintext: String,
        dek: ByteArray,
        aad: String,
    ): String {
        requireDekSize(dek)
        if (plaintext.isEmpty()) return ""
        val iv = nextIv()
        val ciphertext = gcmEncrypt(plaintext.toByteArray(Charsets.UTF_8), dek, iv, aad)
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return PREFIX_V1 + Base64.getEncoder().encodeToString(combined)
    }

    /**
     * Decrypts [stored] with AES-256-GCM bound to [aad].
     *
     * Empty strings stay empty, and unprefixed strings pass through as legacy plaintext.
     * Prefixed values fail closed with [GeneralSecurityException] on malformed input,
     * truncation, wrong DEK, AAD mismatch, or tampering.
     */
    fun decryptString(
        stored: String,
        dek: ByteArray,
        aad: String,
    ): String {
        requireDekSize(dek)
        if (stored.isEmpty()) return ""
        if (!isEncryptedString(stored)) return stored
        val encoded = stored.substring(PREFIX_V1.length)
        val raw =
            try {
                Base64.getDecoder().decode(encoded)
            } catch (expected: IllegalArgumentException) {
                throw GeneralSecurityException("Malformed base64 vault ciphertext", expected)
            }
        if (raw.size < IV_BYTES + TAG_BYTES) {
            throw GeneralSecurityException("Truncated vault ciphertext")
        }
        val iv = raw.copyOfRange(0, IV_BYTES)
        val ct = raw.copyOfRange(IV_BYTES, raw.size)
        return String(gcmDecrypt(ct, dek, iv, aad), Charsets.UTF_8)
    }

    /** Nullable wrapper around [encryptString]. */
    fun encryptOptionalString(
        plaintext: String?,
        dek: ByteArray,
        aad: String,
    ): String? = plaintext?.let { encryptString(it, dek, aad) }

    /** Nullable wrapper around [decryptString]. */
    fun decryptOptionalString(
        stored: String?,
        dek: ByteArray,
        aad: String,
    ): String? = stored?.let { decryptString(it, dek, aad) }

    /** Encrypts non-empty [plaintext] bytes as `MAV1 || iv(12) || ciphertext+tag`. */
    fun encryptBytes(
        plaintext: ByteArray,
        dek: ByteArray,
        aad: String,
    ): ByteArray {
        requireDekSize(dek)
        if (plaintext.isEmpty()) return ByteArray(0)
        val iv = nextIv()
        val ciphertext = gcmEncrypt(plaintext, dek, iv, aad)
        val out = ByteArray(BYTES_PREFIX_V1.size + iv.size + ciphertext.size)
        System.arraycopy(BYTES_PREFIX_V1, 0, out, 0, BYTES_PREFIX_V1.size)
        System.arraycopy(iv, 0, out, BYTES_PREFIX_V1.size, iv.size)
        System.arraycopy(ciphertext, 0, out, BYTES_PREFIX_V1.size + iv.size, ciphertext.size)
        return out
    }

    /**
     * Decrypts [stored] bytes. Empty stays empty; legacy unprefixed bytes return as a copy.
     * Prefixed `MAV1` bytes fail closed with [GeneralSecurityException] on wrong key or tamper.
     */
    fun decryptBytes(
        stored: ByteArray,
        dek: ByteArray,
        aad: String,
    ): ByteArray {
        requireDekSize(dek)
        if (stored.isEmpty()) return ByteArray(0)
        if (!isEncryptedBytes(stored)) return stored.copyOf()
        val minSize = BYTES_PREFIX_V1.size + IV_BYTES + TAG_BYTES
        if (stored.size < minSize) {
            throw GeneralSecurityException("Truncated binary vault ciphertext")
        }
        val ivStart = BYTES_PREFIX_V1.size
        val ctStart = ivStart + IV_BYTES
        val iv = stored.copyOfRange(ivStart, ctStart)
        val ct = stored.copyOfRange(ctStart, stored.size)
        return gcmDecrypt(ct, dek, iv, aad)
    }

    /** Encrypts secret columns of [password], leaving autofill/sync metadata readable. */
    fun encryptPassword(
        password: Password,
        dek: ByteArray,
    ): Password =
        password.copy(
            username = encryptString(password.username, dek, AAD_PASSWORD_USERNAME),
            email = encryptString(password.email, dek, AAD_PASSWORD_EMAIL),
            password = encryptString(password.password, dek, AAD_PASSWORD_PASSWORD),
            note = encryptString(password.note, dek, AAD_PASSWORD_NOTE),
            totpSecret = encryptOptionalString(password.totpSecret, dek, AAD_PASSWORD_TOTP_SECRET),
        )

    /** Decrypts secret columns of [password]. */
    fun decryptPassword(
        password: Password,
        dek: ByteArray,
    ): Password =
        password.copy(
            username = decryptString(password.username, dek, AAD_PASSWORD_USERNAME),
            email = decryptString(password.email, dek, AAD_PASSWORD_EMAIL),
            password = decryptString(password.password, dek, AAD_PASSWORD_PASSWORD),
            note = decryptString(password.note, dek, AAD_PASSWORD_NOTE),
            totpSecret = decryptOptionalString(password.totpSecret, dek, AAD_PASSWORD_TOTP_SECRET),
        )

    /** True when any non-empty secret column of [password] is stored as legacy plaintext. */
    fun hasLegacyPlaintextPassword(password: Password): Boolean =
        isLegacyPlaintext(password.username) ||
            isLegacyPlaintext(password.email) ||
            isLegacyPlaintext(password.password) ||
            isLegacyPlaintext(password.note) ||
            isLegacyPlaintext(password.totpSecret)

    /** Encrypts the private key blob of [passkey], leaving RP-ID lookup metadata readable. */
    fun encryptPasskey(
        passkey: Passkey,
        dek: ByteArray,
    ): Passkey =
        passkey.copy(
            privateKeyBytes = encryptBytes(passkey.privateKeyBytes, dek, AAD_PASSKEY_PRIVATE_KEY),
        )

    /** Decrypts the private key blob of [passkey]. */
    fun decryptPasskey(
        passkey: Passkey,
        dek: ByteArray,
    ): Passkey =
        passkey.copy(
            privateKeyBytes = decryptBytes(passkey.privateKeyBytes, dek, AAD_PASSKEY_PRIVATE_KEY),
        )

    /** True when [passkey] holds non-empty unencrypted private key bytes. */
    fun hasLegacyPlaintextPasskey(passkey: Passkey): Boolean =
        passkey.privateKeyBytes.isNotEmpty() && !isEncryptedBytes(passkey.privateKeyBytes)

    private fun isLegacyPlaintext(value: String?): Boolean = !value.isNullOrEmpty() && !isEncryptedString(value)

    private fun requireDekSize(dek: ByteArray) {
        require(dek.size == DEK_BYTES) { "Vault DEK must be $DEK_BYTES bytes, got ${dek.size}" }
    }

    private fun nextIv(): ByteArray = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }

    private fun gcmEncrypt(
        plaintext: ByteArray,
        dek: ByteArray,
        iv: ByteArray,
        aad: String,
    ): ByteArray {
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(dek, "AES"), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(plaintext)
    }

    private fun gcmDecrypt(
        ciphertext: ByteArray,
        dek: ByteArray,
        iv: ByteArray,
        aad: String,
    ): ByteArray {
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(dek, "AES"), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(ciphertext)
    }
}
