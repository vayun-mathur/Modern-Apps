package com.vayunmathur.library.room

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Thrown when a SQLCipher v4 database fails validation, authentication, or migration. */
class SqlCipherMigrationException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Pure-Kotlin SQLCipher v4 page + WAL decryptor (AES-256-CBC, PBKDF2-HMAC-SHA512
 * 256,000 iterations, per-page HMAC-SHA512, 4096-byte pages, 80-byte reserve).
 *
 * Fail-closed: every page's HMAC-SHA512 is verified before decryption and before
 * any output is accepted. Original database and sidecar files are never modified.
 */
internal object SqlCipherV4Decryptor {
    const val PAGE_SIZE = 4096
    const val SALT_LEN = 16
    const val IV_LEN = 16
    const val HMAC_LEN = 64
    const val RESERVE_LEN = IV_LEN + HMAC_LEN
    const val WAL_HEADER_LEN = 32
    private const val IV_OFFSET = PAGE_SIZE - RESERVE_LEN
    private const val HMAC_OFFSET = PAGE_SIZE - HMAC_LEN
    private const val HMAC_SALT_MASK = 0x3A
    private const val HMAC_KDF_ITERATIONS = 2

    private const val WAL_FRAME_HEADER_LEN = 24
    private const val WAL_FRAME_LEN = WAL_FRAME_HEADER_LEN + PAGE_SIZE
    private const val WAL_HDR_CKSUM_LEN = 24
    private const val WAL_FRAME_CKSUM_PREFIX_LEN = 8
    private const val WAL_MAGIC_LE = 0x377f0682
    private const val WAL_MAGIC_BE = 0x377f0683
    private const val WAL_FORMAT_VERSION = 3007000
    private const val WAL_FORMAT_OFFSET = 4
    private const val WAL_PAGE_SIZE_OFFSET = 8
    private const val WAL_SALT1_OFFSET = 16
    private const val WAL_SALT2_OFFSET = 20
    private const val WAL_HDR_CKSUM1_OFFSET = 24
    private const val WAL_HDR_CKSUM2_OFFSET = 28
    private const val FRAME_DB_SIZE_OFFSET = 4
    private const val FRAME_SALT1_OFFSET = 8
    private const val FRAME_SALT2_OFFSET = 12
    private const val FRAME_CKSUM1_OFFSET = 16
    private const val FRAME_CKSUM2_OFFSET = 20
    private const val WORD_BYTES = 4
    private const val BYTE_3_OFFSET = 3

    private const val HEADER_PAGE_SIZE_HI = 0x10.toByte()
    private const val HEADER_PAGE_SIZE_LO = 0x00.toByte()
    private const val HEADER_RESERVED_OFFSET = 4
    private const val BYTE_MASK = 0xFF
    private const val SHIFT_8 = 8
    private const val SHIFT_16 = 16
    private const val SHIFT_24 = 24
    private const val WAL_CHECKSUM_STEP = 8

    val SQLITE_MAGIC: ByteArray = "SQLite format 3\u0000".toByteArray(Charsets.UTF_8)
    private val HOT_JOURNAL_MAGIC: ByteArray =
        byteArrayOf(
            0xD9.toByte(),
            0xD5.toByte(),
            0x05.toByte(),
            0xF9.toByte(),
            0x20.toByte(),
            0xA1.toByte(),
            0x63.toByte(),
            0xD7.toByte(),
        )

    private const val AES_CBC_NO_PADDING = "AES/CBC/NoPadding"
    private const val AES_ALGORITHM = "AES"
    private const val HMAC_SHA512 = "HmacSHA512"

    /** Committed state parsed from a SQLite `-wal` sidecar file. */
    internal class CommittedWal(
        val frames: Map<Int, ByteArray>,
        val finalDbPages: Int?,
    )

    private class WalHeader(
        val bigEndianChecksums: Boolean,
        val salt1: Int,
        val salt2: Int,
        val cksum1: Int,
        val cksum2: Int,
    )

    private inline fun requireMigration(
        condition: Boolean,
        message: () -> String,
    ) {
        if (!condition) throw SqlCipherMigrationException(message())
    }

    fun isPlaintextSqlite(file: File): Boolean {
        if (!file.exists() || file.isDirectory || file.length() < SALT_LEN) return false
        return try {
            val header = ByteArray(SALT_LEN)
            FileInputStream(file).use { fis -> readExact(fis, header) } && header.contentEquals(SQLITE_MAGIC)
        } catch (_: IOException) {
            false
        }
    }

    fun hasHotRollbackJournal(dbFile: File): Boolean {
        val journal = File("${dbFile.path}-journal")
        if (!journal.exists() || journal.isDirectory || journal.length() < HOT_JOURNAL_MAGIC.size) return false
        return try {
            val magic = ByteArray(HOT_JOURNAL_MAGIC.size)
            FileInputStream(journal).use { fis -> readExact(fis, magic) } && magic.contentEquals(HOT_JOURNAL_MAGIC)
        } catch (_: IOException) {
            true
        }
    }

    fun readSaltForMigration(
        dbFile: File,
        walFile: File? = File("${dbFile.path}-wal"),
    ): ByteArray {
        if (dbFile.exists() && dbFile.length() >= SALT_LEN) {
            val header = ByteArray(SALT_LEN)
            val ok = FileInputStream(dbFile).use { fis -> readExact(fis, header) }
            requireMigration(ok) { "Failed to read 16-byte salt from ${dbFile.name}" }
            requireMigration(!header.contentEquals(SQLITE_MAGIC)) { "${dbFile.name} is already plaintext SQLite" }
            return header
        }
        val walPage1 =
            if (walFile != null && walFile.exists() && walFile.length() >= WAL_HEADER_LEN) {
                parseCommittedWalFrames(walFile).frames[1]
            } else {
                null
            }
        requireMigration(walPage1 != null && walPage1.size == PAGE_SIZE) {
            "Database file ${dbFile.name} has no readable SQLCipher salt"
        }
        return checkNotNull(walPage1).copyOfRange(0, SALT_LEN)
    }

    /**
     * Decrypts SQLCipher v4 [dbFile] (overlaying any committed frames from [walFile])
     * into [outputFile], fsyncing [outputFile] before returning.
     */
    fun decryptDatabaseToFile(
        dbFile: File,
        outputFile: File,
        password: String?,
        cachedRawKey: ByteArray? = null,
        walFile: File? = File("${dbFile.path}-wal"),
    ) {
        val dbLen = validateInputDbFile(dbFile)
        val committedWal =
            if (walFile != null && walFile.exists() && walFile.length() >= WAL_HEADER_LEN) {
                parseCommittedWalFrames(walFile)
            } else {
                CommittedWal(emptyMap(), null)
            }

        val basePages = (dbLen / PAGE_SIZE).toInt()
        val finalPages = committedWal.finalDbPages ?: basePages
        requireMigration(finalPages > 0) { "Encrypted database has zero pages: ${dbFile.name}" }

        val salt = readSaltForMigration(dbFile, walFile)
        val firstPageEnc = readEffectivePage(dbFile, basePages, committedWal.frames, 1)
        val (encKey, hmacKey) = resolveKeys(salt, firstPageEnc, password, cachedRawKey)
        try {
            decryptAllPages(dbFile, basePages, finalPages, committedWal.frames, encKey, hmacKey, outputFile)
        } finally {
            encKey.fill(0)
            hmacKey.fill(0)
        }
    }

    private fun validateInputDbFile(dbFile: File): Long {
        requireMigration(dbFile.exists() && !dbFile.isDirectory) {
            "Database file does not exist: ${dbFile.name}"
        }
        requireMigration(!hasHotRollbackJournal(dbFile)) {
            "Hot rollback journal present for ${dbFile.name}; refusing migration"
        }
        val dbLen = dbFile.length()
        requireMigration(dbLen % PAGE_SIZE == 0L) {
            "Database length $dbLen is not a multiple of $PAGE_SIZE bytes"
        }
        return dbLen
    }

    internal fun parseCommittedWalFrames(walFile: File): CommittedWal {
        val bytes = walFile.readBytes()
        val header = parseWalHeader(bytes) ?: return CommittedWal(emptyMap(), null)
        return walkWalFrames(bytes, header)
    }

    private fun parseWalHeader(bytes: ByteArray): WalHeader? {
        if (bytes.size < WAL_HEADER_LEN) return null
        val bigEndianChecksums =
            when (readBe32(bytes, 0)) {
                WAL_MAGIC_LE -> false
                WAL_MAGIC_BE -> true
                else -> return null
            }
        val format = readBe32(bytes, WAL_FORMAT_OFFSET)
        val pageSize = readBe32(bytes, WAL_PAGE_SIZE_OFFSET)
        if (format != WAL_FORMAT_VERSION || pageSize != PAGE_SIZE) return null

        val hdrCksum1 = readBe32(bytes, WAL_HDR_CKSUM1_OFFSET)
        val hdrCksum2 = readBe32(bytes, WAL_HDR_CKSUM2_OFFSET)
        val (calc1, calc2) = walChecksum(bytes, 0, WAL_HDR_CKSUM_LEN, 0, 0, bigEndianChecksums)
        if (calc1 != hdrCksum1 || calc2 != hdrCksum2) return null

        return WalHeader(
            bigEndianChecksums = bigEndianChecksums,
            salt1 = readBe32(bytes, WAL_SALT1_OFFSET),
            salt2 = readBe32(bytes, WAL_SALT2_OFFSET),
            cksum1 = hdrCksum1,
            cksum2 = hdrCksum2,
        )
    }

    private fun walkWalFrames(
        bytes: ByteArray,
        header: WalHeader,
    ): CommittedWal {
        val committed = LinkedHashMap<Int, ByteArray>()
        val pending = LinkedHashMap<Int, ByteArray>()
        var finalDbPages: Int? = null
        var c0 = header.cksum1
        var c1 = header.cksum2
        var offset = WAL_HEADER_LEN
        var valid = true

        while (valid && offset + WAL_FRAME_LEN <= bytes.size) {
            val pageNo = readBe32(bytes, offset)
            val dbSizeAfterCommit = readBe32(bytes, offset + FRAME_DB_SIZE_OFFSET)
            val saltMatch =
                pageNo > 0 &&
                    readBe32(bytes, offset + FRAME_SALT1_OFFSET) == header.salt1 &&
                    readBe32(bytes, offset + FRAME_SALT2_OFFSET) == header.salt2
            val pageOffset = offset + WAL_FRAME_HEADER_LEN
            val (next0, next1) =
                if (saltMatch) {
                    val (m0, m1) =
                        walChecksum(bytes, offset, WAL_FRAME_CKSUM_PREFIX_LEN, c0, c1, header.bigEndianChecksums)
                    walChecksum(bytes, pageOffset, PAGE_SIZE, m0, m1, header.bigEndianChecksums)
                } else {
                    0 to 0
                }
            valid =
                saltMatch &&
                next0 == readBe32(bytes, offset + FRAME_CKSUM1_OFFSET) &&
                next1 == readBe32(bytes, offset + FRAME_CKSUM2_OFFSET)
            if (valid) {
                c0 = next0
                c1 = next1
                pending[pageNo] = bytes.copyOfRange(pageOffset, pageOffset + PAGE_SIZE)
                if (dbSizeAfterCommit > 0) {
                    committed.putAll(pending)
                    pending.clear()
                    finalDbPages = dbSizeAfterCommit
                    committed.keys.retainAll { it <= dbSizeAfterCommit }
                }
                offset += WAL_FRAME_LEN
            }
        }
        return CommittedWal(committed, finalDbPages)
    }

    private fun resolveKeys(
        salt: ByteArray,
        firstPageEnc: ByteArray,
        password: String?,
        cachedRawKey: ByteArray?,
    ): Pair<ByteArray, ByteArray> {
        val hmacSalt = ByteArray(SALT_LEN) { i -> (salt[i].toInt() xor HMAC_SALT_MASK).toByte() }

        if (cachedRawKey != null && cachedRawKey.size == SQLCIPHER_KEY_BYTES) {
            val candidateEnc = cachedRawKey.copyOf()
            val candidateHmac = derivePbkdf2HmacSha512Utf8(candidateEnc, hmacSalt, HMAC_KDF_ITERATIONS)
            if (verifyPageHmac(firstPageEnc, 1, candidateHmac)) {
                return candidateEnc to candidateHmac
            }
            candidateEnc.fill(0)
            candidateHmac.fill(0)
        }

        requireMigration(password != null) {
            "Cached raw key failed HMAC and no passphrase was supplied"
        }
        val encKey = deriveSqlCipherV4Key(checkNotNull(password), salt, SQLCIPHER_KDF_ITERATIONS)
        val hmacKey = derivePbkdf2HmacSha512Utf8(encKey, hmacSalt, HMAC_KDF_ITERATIONS)
        if (!verifyPageHmac(firstPageEnc, 1, hmacKey)) {
            encKey.fill(0)
            hmacKey.fill(0)
            throw SqlCipherMigrationException("SQLCipher HMAC verification failed on page 1 (wrong key or corrupt DB)")
        }
        return encKey to hmacKey
    }

    private fun decryptAllPages(
        dbFile: File,
        basePages: Int,
        finalPages: Int,
        walFrames: Map<Int, ByteArray>,
        encKey: ByteArray,
        hmacKey: ByteArray,
        outputFile: File,
    ) {
        val mac = Mac.getInstance(HMAC_SHA512).apply { init(SecretKeySpec(hmacKey, HMAC_SHA512)) }
        val cipher = Cipher.getInstance(AES_CBC_NO_PADDING)
        val aesKeySpec = SecretKeySpec(encKey, AES_ALGORITHM)
        val pageBuf = ByteArray(PAGE_SIZE)
        val zeroReserve = ByteArray(RESERVE_LEN)

        RandomAccessFile(dbFile, "r").use { raf ->
            FileOutputStream(outputFile).use { fos ->
                for (pageNo in 1..finalPages) {
                    val encPage = loadEncryptedPage(raf, basePages, walFrames, pageNo, pageBuf)
                    val decrypted = verifyAndDecryptPage(encPage, pageNo, mac, cipher, aesKeySpec)
                    writeDecryptedPage(fos, pageNo, decrypted, zeroReserve)
                }
                fos.flush()
                fos.fd.sync()
            }
        }
    }

    private fun loadEncryptedPage(
        raf: RandomAccessFile,
        basePages: Int,
        walFrames: Map<Int, ByteArray>,
        pageNo: Int,
        pageBuf: ByteArray,
    ): ByteArray {
        walFrames[pageNo]?.let { return it }
        requireMigration(pageNo <= basePages) {
            "Missing page $pageNo (basePages=$basePages)"
        }
        raf.seek((pageNo - 1L) * PAGE_SIZE)
        raf.readFully(pageBuf)
        return pageBuf
    }

    private fun writeDecryptedPage(
        fos: FileOutputStream,
        pageNo: Int,
        decrypted: ByteArray,
        zeroReserve: ByteArray,
    ) {
        if (pageNo == 1) {
            validateDecryptedPage1Header(decrypted)
            fos.write(SQLITE_MAGIC)
        }
        fos.write(decrypted)
        fos.write(zeroReserve)
    }

    private fun verifyAndDecryptPage(
        encPage: ByteArray,
        pageNo: Int,
        mac: Mac,
        cipher: Cipher,
        aesKeySpec: SecretKeySpec,
    ): ByteArray {
        val bodyStart = if (pageNo == 1) SALT_LEN else 0
        val computedHmac = computePageHmac(encPage, bodyStart, pageNo, mac)
        val storedHmac = encPage.copyOfRange(HMAC_OFFSET, PAGE_SIZE)
        requireMigration(MessageDigest.isEqual(computedHmac, storedHmac)) {
            "SQLCipher HMAC verification failed on page $pageNo"
        }
        cipher.init(Cipher.DECRYPT_MODE, aesKeySpec, IvParameterSpec(encPage, IV_OFFSET, IV_LEN))
        return cipher.doFinal(encPage, bodyStart, IV_OFFSET - bodyStart)
    }

    private fun validateDecryptedPage1Header(decrypted: ByteArray) {
        val validPageSize =
            decrypted.size > HEADER_RESERVED_OFFSET &&
                decrypted[0] == HEADER_PAGE_SIZE_HI &&
                decrypted[1] == HEADER_PAGE_SIZE_LO
        requireMigration(validPageSize) {
            "Decrypted page 1 does not carry valid SQLite 4096-byte page size"
        }
        val reserved = decrypted[HEADER_RESERVED_OFFSET].toInt() and BYTE_MASK
        requireMigration(reserved == RESERVE_LEN) {
            "Decrypted page 1 has unexpected reserved-bytes count $reserved (expected $RESERVE_LEN)"
        }
    }

    private fun verifyPageHmac(
        encPage: ByteArray,
        pageNo: Int,
        hmacKey: ByteArray,
    ): Boolean {
        val mac = Mac.getInstance(HMAC_SHA512).apply { init(SecretKeySpec(hmacKey, HMAC_SHA512)) }
        val bodyStart = if (pageNo == 1) SALT_LEN else 0
        val computed = computePageHmac(encPage, bodyStart, pageNo, mac)
        val stored = encPage.copyOfRange(HMAC_OFFSET, PAGE_SIZE)
        return MessageDigest.isEqual(computed, stored)
    }

    private fun computePageHmac(
        encPage: ByteArray,
        bodyStart: Int,
        pageNo: Int,
        mac: Mac,
    ): ByteArray {
        mac.update(encPage, bodyStart, HMAC_OFFSET - bodyStart)
        val pageNoLe =
            byteArrayOf(
                (pageNo and BYTE_MASK).toByte(),
                ((pageNo ushr SHIFT_8) and BYTE_MASK).toByte(),
                ((pageNo ushr SHIFT_16) and BYTE_MASK).toByte(),
                ((pageNo ushr SHIFT_24) and BYTE_MASK).toByte(),
            )
        mac.update(pageNoLe)
        return mac.doFinal()
    }

    private fun readEffectivePage(
        dbFile: File,
        basePages: Int,
        walFrames: Map<Int, ByteArray>,
        pageNo: Int,
    ): ByteArray {
        walFrames[pageNo]?.let { return it }
        requireMigration(pageNo <= basePages) { "Page $pageNo missing from ${dbFile.name}" }
        val page = ByteArray(PAGE_SIZE)
        RandomAccessFile(dbFile, "r").use { raf ->
            raf.seek((pageNo - 1L) * PAGE_SIZE)
            raf.readFully(page)
        }
        return page
    }

    private fun walChecksum(
        data: ByteArray,
        offset: Int,
        length: Int,
        init0: Int,
        init1: Int,
        bigEndian: Boolean,
    ): Pair<Int, Int> {
        var s0 = init0
        var s1 = init1
        var pos = offset
        val end = offset + length
        while (pos < end) {
            val x0 = if (bigEndian) readBe32(data, pos) else readLe32(data, pos)
            val x1 = if (bigEndian) readBe32(data, pos + WORD_BYTES) else readLe32(data, pos + WORD_BYTES)
            s0 += x0 + s1
            s1 += x1 + s0
            pos += WAL_CHECKSUM_STEP
        }
        return s0 to s1
    }

    private fun readBe32(
        data: ByteArray,
        off: Int,
    ): Int =
        ((data[off].toInt() and BYTE_MASK) shl SHIFT_24) or
            ((data[off + 1].toInt() and BYTE_MASK) shl SHIFT_16) or
            ((data[off + 2].toInt() and BYTE_MASK) shl SHIFT_8) or
            (data[off + BYTE_3_OFFSET].toInt() and BYTE_MASK)

    private fun readLe32(
        data: ByteArray,
        off: Int,
    ): Int =
        (data[off].toInt() and BYTE_MASK) or
            ((data[off + 1].toInt() and BYTE_MASK) shl SHIFT_8) or
            ((data[off + 2].toInt() and BYTE_MASK) shl SHIFT_16) or
            ((data[off + BYTE_3_OFFSET].toInt() and BYTE_MASK) shl SHIFT_24)

    private fun readExact(
        fis: FileInputStream,
        dest: ByteArray,
    ): Boolean {
        var total = 0
        while (total < dest.size) {
            val n = fis.read(dest, total, dest.size - total)
            if (n < 0) return false
            total += n
        }
        return true
    }
}
