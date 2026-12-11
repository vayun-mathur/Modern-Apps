package com.vayunmathur.communicate.data.whatsapp.backup

import com.vayunmathur.library.log.Log
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Decrypts a local `msgstore.db.crypt15` using the account's 32-byte backup key (entered as 64 hex
 * chars): parse header → HKDF-SHA256 derive the AES key → AES-256-GCM decrypt → gunzip → plain
 * SQLite `msgstore.db` written to [cacheDir].
 *
 * crypt15 layout (per the community `wa-crypt-tools` reference):
 *   [varint headerLen][protobuf BackupPrefix header][AES-256-GCM ciphertext(+16B tag)]
 * where the header's nested `C15_IV` field carries the 16-byte GCM IV. The GCM key is
 *   HKDF-SHA256(ikm = backupKey, salt = 32 zero bytes, info = "backup encryption", L = 32).
 *
 * ⚠️ The exact HKDF `info`/salt and header field numbers are reconstructed from the community tool
 * and MUST be validated against a real backup on-device; a wrong key/derivation surfaces as a GCM
 * auth-tag failure ([javax.crypto.AEADBadTagException]).
 */
object Crypt15Decryptor {

    private const val HKDF_INFO = "backup encryption"
    private const val BACKUP_KEY_SIZE = 32
    private const val GCM_TAG_BITS = 128
    private const val IV_SIZE = 16
    private const val WIRE_TYPE_MASK = 0x7L
    private const val WIRE_VARINT = 0
    private const val WIRE_LENGTH_DELIMITED = 2
    private const val WIRE_FIXED64 = 1
    private const val WIRE_FIXED32 = 5
    private const val FIXED32_SIZE = 4
    private const val FIXED64_SIZE = 8
    private const val BYTE_MASK = 0xFF
    private const val VARINT_MASK = 0x7F
    private const val VARINT_CONT = 0x80
    private const val VARINT_BITS = 7
    private const val MAX_PROTO_DEPTH = 32

    /** Thrown when a crypt15 WhatsApp backup cannot be decrypted. */
    class DecryptException(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** @return the decrypted plaintext SQLite file in [cacheDir]. */
    fun decryptToFile(crypt15: ByteArray, backupKey: ByteArray, cacheDir: File): File {
        if (backupKey.size != BACKUP_KEY_SIZE) {
            throw DecryptException("backup key must be 32 bytes, got ${backupKey.size}")
        }

        val (iv, cipherStart) = parseHeader(crypt15)
        var lastErr: Throwable? = null
        for ((label, aesKey) in candidateKeys(backupKey)) {
            val out = tryDecryptCandidate(crypt15, cipherStart, iv, aesKey, cacheDir, label)
            if (out.isSuccess) return out.getOrThrow()
            lastErr = out.exceptionOrNull()
        }
        throw DecryptException(
            "decrypt failed for all key derivations (wrong 64-hex key, or crypt15 header/format drift?)",
            lastErr,
        )
    }

    private fun candidateKeys(backupKey: ByteArray): List<Pair<String, ByteArray>> = listOf(
        "hkdf(info=\"backup encryption\\x01\")" to
            hkdfSha256(
                backupKey,
                ByteArray(BACKUP_KEY_SIZE),
                "backup encryption\u0001".toByteArray(Charsets.ISO_8859_1),
                BACKUP_KEY_SIZE,
            ),
        "hkdf(info=\"backup encryption\")" to
            hkdfSha256(
                backupKey,
                ByteArray(BACKUP_KEY_SIZE),
                HKDF_INFO.toByteArray(Charsets.UTF_8),
                BACKUP_KEY_SIZE,
            ),
        "expand-only hmac(key,\"backup encryption\\x01\")" to
            hmacSha256(backupKey, "backup encryption\u0001".toByteArray(Charsets.ISO_8859_1))
                .copyOf(BACKUP_KEY_SIZE),
        "raw root key" to backupKey,
    )

    private fun tryDecryptCandidate(
        crypt15: ByteArray,
        cipherStart: Int,
        iv: ByteArray,
        aesKey: ByteArray,
        cacheDir: File,
        label: String,
    ): Result<File> = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        val plaintextGz = cipher.doFinal(crypt15, cipherStart, crypt15.size - cipherStart)
        val out = File.createTempFile("msgstore_", ".db", cacheDir)
        writeGunzipped(plaintextGz, out)
        Log.status("Crypt15", "decrypted via: $label")
        out
    }

    private fun writeGunzipped(plaintextGz: ByteArray, out: File) {
        try {
            GZIPInputStream(ByteArrayInputStream(plaintextGz)).use { gz ->
                out.outputStream().use { gz.copyTo(it) }
            }
        } catch (expected: Throwable) {
            runCatching { out.delete() }
            throw expected
        }
    }

    /**
     * Locate the 16-byte GCM IV inside the leading protobuf header and return (iv, ciphertextOffset).
     * The file starts with a varint length for the header protobuf; within it we scan for the nested
     * length-delimited 16-byte field that is the IV. This is defensive against minor field-number
     * drift across backup versions.
     */
    private fun parseHeader(data: ByteArray): Pair<ByteArray, Int> {
        val parsed = readVarint(data, 0)
        val headerLen = parsed?.first
        val pos = parsed?.second ?: 0
        val error = when {
            parsed == null -> "truncated header length"
            headerLen == null || headerLen < 0L || headerLen > (data.size - pos).toLong() ->
                "header length exceeds file"
            else -> null
        }
        if (error != null) throw DecryptException(error)
        val headerEnd = pos + (headerLen ?: 0L).toInt()
        val iv = findSixteenByteField(data, pos, headerEnd)
            ?: throw DecryptException("could not locate 16-byte IV in header")
        return iv to headerEnd
    }

    /** Scan a protobuf region for the first length-delimited (wire type 2) field of exactly 16 bytes. */
    private fun findSixteenByteField(data: ByteArray, start: Int, end: Int, depth: Int = 0): ByteArray? {
        if (depth >= MAX_PROTO_DEPTH) return null
        var p = start
        var found: ByteArray? = null
        while (p in start until end && found == null) {
            val tagRead = readVarint(data, p, end) ?: break
            val (nextPos, match) = advanceProtoField(
                data,
                tagRead.second,
                end,
                (tagRead.first and WIRE_TYPE_MASK).toInt(),
                depth,
            )
            found = match
            p = nextPos
        }
        return found
    }

    /** Advance past one protobuf field; returns `(nextPos, matchedIv)` with `nextPos = -1` on error. */
    private fun advanceProtoField(
        data: ByteArray,
        pos: Int,
        end: Int,
        wireType: Int,
        depth: Int,
    ): Pair<Int, ByteArray?> = when (wireType) {
        WIRE_VARINT -> (readVarint(data, pos, end)?.second ?: -1) to null
        WIRE_LENGTH_DELIMITED -> readLengthDelimitedField(data, pos, end, depth)
        WIRE_FIXED32 -> (if (end - pos >= FIXED32_SIZE) pos + FIXED32_SIZE else -1) to null
        WIRE_FIXED64 -> (if (end - pos >= FIXED64_SIZE) pos + FIXED64_SIZE else -1) to null
        else -> -1 to null
    }

    private fun readLengthDelimitedField(
        data: ByteArray,
        pos: Int,
        end: Int,
        depth: Int,
    ): Pair<Int, ByteArray?> {
        val (len, afterLen) = readVarint(data, pos, end) ?: return -1 to null
        if (len < 0L || len > (end - afterLen).toLong()) return -1 to null
        val size = len.toInt()
        val match = when {
            size == IV_SIZE -> data.copyOfRange(afterLen, afterLen + IV_SIZE)
            size > 0 -> findSixteenByteField(data, afterLen, afterLen + size, depth + 1)
            else -> null
        }
        return (afterLen + size) to match
    }

    private fun readVarint(data: ByteArray, start: Int, limit: Int = data.size): Pair<Long, Int>? {
        var result = 0L
        var shift = 0
        var p = start
        while (p < limit && shift < Long.SIZE_BITS) {
            val b = data[p].toInt() and BYTE_MASK
            result = result or ((b and VARINT_MASK).toLong() shl shift)
            p++
            if (b and VARINT_CONT == 0) return result to p
            shift += VARINT_BITS
        }
        return null
    }

    private fun hmacSha256(key: ByteArray, msg: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(msg)
    }

    /** HKDF-SHA256 (RFC 5869) extract+expand. */
    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        // extract
        mac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(BACKUP_KEY_SIZE) else salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        // expand
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArray(length)
        var t = ByteArray(0)
        var generated = 0
        var counter = 1
        while (generated < length) {
            mac.reset()
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val toCopy = minOf(t.size, length - generated)
            System.arraycopy(t, 0, out, generated, toCopy)
            generated += toCopy
            counter++
        }
        return out
    }
}
