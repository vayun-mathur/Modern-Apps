package com.vayunmathur.watch.domain.bootstrap

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Verifies a downloaded APK before it is offered to the watch: SHA-256 must
 * match the signed F-Droid index entry, and the APK Signature Scheme v2
 * signing certificate must hash to the pinned Modern-Apps release
 * fingerprint. Pure file parsing (no Android types) so it is JVM-testable.
 */
object ApkSigningVerifier {
    /** SHA-256 of the release certificate (README certificate, colon form removed). */
    const val RELEASE_FINGERPRINT =
        "176FCB2525573E5BE8E1CB3A496DD97B137E81CA5B887A1D32CB894B4E5717B4"

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    fun signingCertificateSha256(file: File): String? {
        val cert = firstV2Certificate(file) ?: return null
        return MessageDigest.getInstance("SHA-256").digest(cert).toHex()
    }

    fun verify(
        file: File,
        expectedSha256: String,
    ): Boolean {
        if (!sha256(file).equals(expectedSha256, ignoreCase = true)) return false
        return signingCertificateSha256(file)?.equals(RELEASE_FINGERPRINT, ignoreCase = true) == true
    }

    /** Extracts the first signer's first certificate DER from the v2 block, or null if absent/malformed. */
    fun firstV2Certificate(file: File): ByteArray? =
        runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val centralDirOffset = findCentralDirOffset(raf) ?: return null
                // Signing block ends immediately before the central directory:
                // [pairs][block size u64]["APK Sig Block 42"], preceded by its size u64.
                val footerStart = centralDirOffset - 24
                if (footerStart < 32) return null
                val footer = ByteArray(24)
                raf.seek(footerStart)
                raf.readFully(footer)
                if (String(footer, 8, 16, Charsets.US_ASCII) != "APK Sig Block 42") return null
                // Block layout: [u64 size][pairs][u64 size][magic]; the size
                // counts everything after the leading size field itself.
                val blockSize = getU64(footer, 0)
                val blockStart = centralDirOffset - blockSize - 8
                if (blockStart < 0 || blockSize + 8 > Int.MAX_VALUE) return null
                val block = ByteArray(blockSize.toInt() + 8)
                raf.seek(blockStart)
                raf.readFully(block)
                if (getU64(block, 0) != blockSize) return null
                if (getU64(block, block.size - 24) != blockSize) return null
                parseV2Certificate(block, block.size - 24)
            }
        }.getOrNull()

    private fun parseV2Certificate(
        block: ByteArray,
        pairsEnd: Int,
    ): ByteArray? {
        var offset = 8 // leading block-size u64
        while (offset + 12 <= pairsEnd) {
            val pairLength = getU64(block, offset)
            if (pairLength < 4 || offset + 8 + pairLength > pairsEnd) return null
            val id = getU32(block, offset + 8)
            if (id == 0x7109871aL) {
                val valueStart = offset + 12
                return parseSignerCertificate(block, valueStart, (pairLength - 4).toInt())
            }
            offset += 8 + pairLength.toInt()
        }
        return null
    }

    private fun parseSignerCertificate(
        block: ByteArray,
        start: Int,
        length: Int,
    ): ByteArray? {
        // v2 value: [u32 signers-seq len][signer...]; signer: [u32 len]
        // [u32 signed-data len][digests seq][certificates seq][...] with every
        // sequence and entry length-prefixed the same way.
        var cursor = start
        val limit = start + length

        fun nextLength(): Int? {
            val value = lengthPrefixedLength(block, cursor, limit - cursor) ?: return null
            cursor += 4
            return value
        }
        // Signers sequence, first signer, and its signed-data headers.
        if (nextLength() == null || nextLength() == null || nextLength() == null) return null
        val digestsLength = nextLength() ?: return null
        cursor += digestsLength
        val certsLength = nextLength() ?: return null
        val certsEnd = cursor + certsLength
        val certLength = nextLength() ?: return null
        if (cursor + certLength > certsEnd || cursor + certLength > block.size) return null
        return block.copyOfRange(cursor, cursor + certLength)
    }

    private fun lengthPrefixedLength(
        block: ByteArray,
        offset: Int,
        available: Int,
    ): Int? {
        if (available < 4 || offset + 4 > block.size) return null
        val value = getU32(block, offset)
        if (value < 0 || value > available - 4) return null
        return value.toInt()
    }

    private fun findCentralDirOffset(raf: RandomAccessFile): Long? {
        val tailSize = minOf(raf.length(), 65_557L).toInt()
        val tail = ByteArray(tailSize)
        raf.seek(raf.length() - tailSize)
        raf.readFully(tail)
        for (i in tailSize - 22 downTo 0) {
            if (getU32(tail, i) == 0x06054b50L) {
                return getU32(tail, i + 16)
            }
        }
        return null
    }

    private fun getU32(
        buffer: ByteArray,
        offset: Int,
    ): Long =
        (buffer[offset].toLong() and 0xff) or
            ((buffer[offset + 1].toLong() and 0xff) shl 8) or
            ((buffer[offset + 2].toLong() and 0xff) shl 16) or
            ((buffer[offset + 3].toLong() and 0xff) shl 24)

    private fun getU64(
        buffer: ByteArray,
        offset: Int,
    ): Long = getU32(buffer, offset) or (getU32(buffer, offset + 4) shl 32)

    private fun ByteArray.toHex(): String = joinToString("") { "%02X".format(it) }
}
