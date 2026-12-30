package com.vayunmathur.library.room

import com.vayunmathur.library.log.Log
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private const val RAW_KEY_TAG = "SqlCipherRawKey"
internal const val SQLCIPHER_KDF_ITERATIONS = 256_000
internal const val SQLCIPHER_KEY_BYTES = 32
internal const val SQLCIPHER_SALT_BYTES = 16
private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA512"
private const val HMAC_SHA512_ALGORITHM = "HmacSHA512"
private const val ASCII_LIMIT = 0x80
private const val BITS_PER_BYTE = 8
private const val BYTE_MASK = 0xFF
private const val NIBBLE_BITS = 4
private const val NIBBLE_MASK = 0x0F
private const val PBKDF2_BLOCK_INDEX_BYTES = 4
private const val PBKDF2_BLOCK_INDEX_LSB = 3
private val HEX_CHARS = "0123456789abcdef".toCharArray()
private val RAW_SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.UTF_8)

/** Outcome of inspecting a database file's 16-byte header for a SQLCipher KDF salt. */
internal sealed interface HeaderSaltResult {
    /** Database does not exist yet or is 0 bytes: a fresh database file. */
    data object NewDatabase : HeaderSaltResult

    /** Existing encrypted SQLCipher file whose first 16 bytes carry [salt]. */
    class ExistingSalt(
        val salt: ByteArray,
    ) : HeaderSaltResult

    /** File is plaintext SQLite, truncated (<16 bytes), a directory, or unreadable. */
    data object Unusable : HeaderSaltResult
}

internal fun ByteArray.toLowerHex(): String {
    val out = CharArray(size * 2)
    for (i in indices) {
        val v = this[i].toInt() and BYTE_MASK
        out[i * 2] = HEX_CHARS[v ushr NIBBLE_BITS]
        out[i * 2 + 1] = HEX_CHARS[v and NIBBLE_MASK]
    }
    return String(out)
}

/**
 * Derives the 32-byte SQLCipher v4 raw encryption key for [password] and [salt]
 * using PBKDF2-HMAC-SHA512 (256,000 iterations by default).
 *
 * ASCII passphrases (including every Base64 passphrase minted by `DatabaseHelper`)
 * use JCA's `PBKDF2WithHmacSHA512` (native BoringSSL on Android); non-ASCII UTF-8
 * passphrases use an explicit UTF-8 byte-exact RFC 2898 loop over `HmacSHA512`
 * so the derived bytes always match SQLCipher's UTF-8 key derivation.
 */
internal fun deriveSqlCipherV4Key(
    password: String,
    salt: ByteArray,
    iterations: Int = SQLCIPHER_KDF_ITERATIONS,
): ByteArray {
    require(salt.size == SQLCIPHER_SALT_BYTES) { "Expected $SQLCIPHER_SALT_BYTES-byte salt" }
    require(iterations > 0) { "Iteration count must be positive" }
    if (password.all { it.code < ASCII_LIMIT }) {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, SQLCIPHER_KEY_BYTES * BITS_PER_BYTE)
        return try {
            SecretKeyFactory.getInstance(PBKDF2_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
    return derivePbkdf2HmacSha512Utf8(password.toByteArray(Charsets.UTF_8), salt, iterations)
}

/**
 * Byte-exact RFC 2898 PBKDF2-HMAC-SHA512 over arbitrary binary [passwordBytes].
 * Used both for non-ASCII UTF-8 passphrases and for SQLCipher v4's 2-iteration
 * HMAC subkey derivation over the 32-byte binary AES key.
 */
internal fun derivePbkdf2HmacSha512Utf8(
    passwordBytes: ByteArray,
    salt: ByteArray,
    iterations: Int,
): ByteArray {
    require(passwordBytes.isNotEmpty()) { "PBKDF2-HMAC-SHA512 requires a non-empty key" }
    require(salt.size == SQLCIPHER_SALT_BYTES) { "Expected $SQLCIPHER_SALT_BYTES-byte salt" }
    require(iterations > 0) { "Iteration count must be positive" }

    val mac = Mac.getInstance(HMAC_SHA512_ALGORITHM)
    mac.init(SecretKeySpec(passwordBytes, HMAC_SHA512_ALGORITHM))

    val saltAndBlock = ByteArray(salt.size + PBKDF2_BLOCK_INDEX_BYTES)
    System.arraycopy(salt, 0, saltAndBlock, 0, salt.size)
    saltAndBlock[salt.size + PBKDF2_BLOCK_INDEX_LSB] = 1

    var u = mac.doFinal(saltAndBlock)
    val result = u.copyOf(SQLCIPHER_KEY_BYTES)
    for (round in 1 until iterations) {
        u = mac.doFinal(u)
        for (i in 0 until SQLCIPHER_KEY_BYTES) {
            result[i] = (result[i].toInt() xor u[i].toInt()).toByte()
        }
    }
    return result
}

internal fun readSqlCipherHeaderSalt(dbFile: File): HeaderSaltResult {
    if (dbFile.isDirectory) return HeaderSaltResult.Unusable
    if (!dbFile.exists()) return HeaderSaltResult.NewDatabase
    val length = dbFile.length()
    if (length == 0L) return HeaderSaltResult.NewDatabase
    if (length < SQLCIPHER_SALT_BYTES) return HeaderSaltResult.Unusable
    return try {
        FileInputStream(dbFile).use { fis ->
            val header = ByteArray(SQLCIPHER_SALT_BYTES)
            var readTotal = 0
            while (readTotal < SQLCIPHER_SALT_BYTES) {
                val n = fis.read(header, readTotal, SQLCIPHER_SALT_BYTES - readTotal)
                if (n < 0) return HeaderSaltResult.Unusable
                readTotal += n
            }
            if (header.contentEquals(RAW_SQLITE_MAGIC)) {
                HeaderSaltResult.Unusable
            } else {
                HeaderSaltResult.ExistingSalt(header)
            }
        }
    } catch (expected: IOException) {
        Log.status(RAW_KEY_TAG, "Failed to read database header salt", expected)
        HeaderSaltResult.Unusable
    }
}
