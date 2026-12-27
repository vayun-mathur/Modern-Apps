package com.vayunmathur.wallet.data

import android.content.Context
import android.net.Uri
import com.vayunmathur.library.log.Log
import com.vayunmathur.wallet.domain.ParsedPass
import com.vayunmathur.wallet.domain.PassTrust
import com.vayunmathur.wallet.domain.PkPassParser
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Outcome of importing one .pkpass file. */
sealed interface ImportResult {
    /** The pass was parsed, stored on disk, and saved in Room. */
    data class Success(
        val pass: Pass,
    ) : ImportResult

    /** The import did not succeed; [message] is user-facing. */
    data class Failure(
        val message: String,
    ) : ImportResult
}

/**
 * Data-layer file handling for .pkpass bundles: reads the source bytes with a
 * strict size cap, unzips them safely with ZIP-slip and ZIP-bomb guards
 * (parsing itself lives in the pure domain parser), copies the original bundle
 * atomically into app-private `files/passes/`, and stores the parsed row
 * through [WalletRepository].
 */
class PkPassFiles(
    private val context: Context,
    private val repository: WalletRepository,
) {
    /** Stored `.pkpass` file inside app-private `files/passes/`. */
    fun passFile(pass: Pass): File = File(passesDirFile(), File(pass.fileName).name)

    /** Reads [uri] up to [MAX_ARCHIVE_BYTES] and imports it as a pass. */
    suspend fun importFromUri(uri: Uri): ImportResult {
        val bytes =
            try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    readBoundedBytes(stream, MAX_ARCHIVE_BYTES)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.status(TAG, "failed reading pass URI", e)
                return ImportResult.Failure("Could not read that file.")
            } catch (e: SecurityException) {
                Log.status(TAG, "permission denied reading pass URI", e)
                return ImportResult.Failure("Could not read that file.")
            } catch (e: IllegalArgumentException) {
                Log.status(TAG, "invalid pass URI", e)
                return ImportResult.Failure("Could not read that file.")
            }
        if (bytes == null) return ImportResult.Failure("Could not read that file.")
        if (bytes.size > MAX_ARCHIVE_BYTES) return ImportResult.Failure("That file is too large.")
        return importBytes(bytes)
    }

    /** Validates, parses, persists on disk, and saves [bytes] in Room. */
    suspend fun importBytes(bytes: ByteArray): ImportResult {
        if (bytes.isEmpty()) return ImportResult.Failure("That file is empty.")
        if (bytes.size > MAX_ARCHIVE_BYTES) return ImportResult.Failure("That file is too large.")
        val files = unzip(bytes) ?: return ImportResult.Failure("That file is not a valid .pkpass bundle.")
        val parsed =
            PkPassParser.parse(files)
                ?: return ImportResult.Failure("That .pkpass has no readable pass.json.")
        val fileName = sanitizedFileName(parsed)
        val dir = passesDir()
        val target = File(dir, fileName)
        if (!writeBytesAtomic(dir, target, bytes)) {
            return ImportResult.Failure("Could not store that pass.")
        }
        val pass = parsed.toEntity(fileName, System.currentTimeMillis())
        repository.upsertPass(pass)
        return ImportResult.Success(pass)
    }

    /** Deletes [pass] from Room and removes its stored `.pkpass` bundle when present. */
    suspend fun deletePass(pass: Pass) {
        repository.deletePass(pass.id)
        if (pass.fileName.isBlank()) return
        try {
            val file = passFile(pass)
            if (file.isFile && !file.delete()) {
                Log.status(TAG, "could not delete pass file ${file.name}")
            }
        } catch (e: SecurityException) {
            Log.status(TAG, "security denial deleting pass file", e)
        }
    }

    /** Copies the stored `.pkpass` file for a duplicated pass, returning the new filename or empty. */
    fun duplicateFile(
        original: Pass,
        newSerial: String,
    ): String {
        if (original.fileName.isBlank()) return ""
        val src = passFile(original)
        if (!src.isFile) return ""
        val safeSerial =
            newSerial
                .map {
                    if (it.isLetterOrDigit() ||
                        it == '-' ||
                        it == '_'
                    ) {
                        it
                    } else {
                        '_'
                    }
                }.joinToString("")
        val newName = "${safeSerial.take(MAX_PREFIX_CHARS)}.pkpass"
        val dir = passesDir()
        val dst = File(dir, newName)
        return if (writeBytesAtomic(dir, dst, src.readBytes())) newName else ""
    }

    private fun passesDirFile(): File = File(context.filesDir, "passes")

    private fun passesDir(): File = passesDirFile().apply { mkdirs() }

    private fun writeBytesAtomic(
        dir: File,
        target: File,
        bytes: ByteArray,
    ): Boolean {
        val temp = File(dir, ".${target.name}.tmp")
        return try {
            temp.writeBytes(bytes)
            if (!temp.renameTo(target)) {
                target.writeBytes(bytes)
                temp.delete()
            }
            true
        } catch (e: IOException) {
            Log.status(TAG, "failed storing pass bundle ${target.name}", e)
            temp.delete()
            false
        }
    }

    private fun ParsedPass.toEntity(
        fileName: String,
        importedAt: Long,
    ): Pass {
        val (format, message) = repository.encodeBarcode(barcode)
        return Pass(
            id = "$passTypeIdentifier:$serialNumber",
            serialNumber = serialNumber,
            passTypeIdentifier = passTypeIdentifier,
            kind = kind.name,
            organizationName = organizationName,
            description = description,
            logoText = logoText,
            fileName = fileName,
            importedAt = importedAt,
            trust = if (trust == PassTrust.VERIFIED_MANIFEST) "VERIFIED_MANIFEST" else "UNSIGNED_OR_INVALID",
            relevantDate = relevantDate,
            expirationDate = expirationDate,
            backgroundColor = backgroundColor,
            foregroundColor = foregroundColor,
            primaryFieldsJson = repository.encodeFields(primaryFields),
            secondaryFieldsJson = repository.encodeFields(secondaryFields),
            auxiliaryFieldsJson = repository.encodeFields(auxiliaryFields),
            backFieldsJson = repository.encodeFields(backFields),
            barcodeFormat = format,
            barcodeMessage = message,
        )
    }

    /** Archive caps, safe filename helper, and pure zip extraction for `.pkpass` bundles. */
    companion object {
        private const val TAG = "PkPassFiles"
        private const val COPY_BUFFER_BYTES = 8 * 1024
        private const val MAX_PREFIX_CHARS = 48
        private const val HASH_HEX_CHARS = 16

        /** Maximum accepted `.pkpass` archive size in bytes (16 MiB). */
        const val MAX_ARCHIVE_BYTES = 16 * 1024 * 1024

        /** Maximum zip entries permitted in one `.pkpass` archive. */
        const val MAX_ENTRIES = 64

        /** Maximum decompressed size of a single zip entry (8 MiB). */
        const val MAX_ENTRY_BYTES = 8 * 1024 * 1024

        /** Maximum total decompressed bytes across all entries in one archive (24 MiB). */
        const val MAX_TOTAL_UNCOMPRESSED_BYTES = 24 * 1024 * 1024

        /** Builds a safe, bounded, collision-resistant filename for [parsed]. */
        internal fun sanitizedFileName(parsed: ParsedPass): String {
            val safe =
                parsed.serialNumber
                    .map { ch ->
                        if (ch.isLetterOrDigit() || ch == '-' || ch == '_') ch else '_'
                    }.joinToString("")
                    .take(MAX_PREFIX_CHARS)
                    .ifBlank { "pass" }
            val digest =
                MessageDigest
                    .getInstance("SHA-256")
                    .digest("${parsed.passTypeIdentifier}:${parsed.serialNumber}".encodeToByteArray())
                    .joinToString("") { "%02x".format(it) }
                    .take(HASH_HEX_CHARS)
            return "${safe}_$digest.pkpass"
        }

        /**
         * Reads at most `maxBytes + 1` bytes from [input]; a returned array with
         * `size > maxBytes` indicates the stream exceeded the cap without OOMing.
         */
        internal fun readBoundedBytes(
            input: InputStream,
            maxBytes: Int,
        ): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            var total = 0
            while (total <= maxBytes) {
                val read = input.read(buffer)
                if (read <= 0) break
                val allowed = (maxBytes + 1 - total).coerceAtLeast(0)
                val toWrite = minOf(read, allowed)
                if (toWrite > 0) {
                    out.write(buffer, 0, toWrite)
                    total += toWrite
                }
            }
            return out.toByteArray()
        }

        /**
         * Validates a zip entry name against ZIP-slip / path traversal and returns
         * a normalized relative path, or null when the entry path is unsafe.
         */
        internal fun sanitizeEntryPath(rawName: String): String? {
            if (rawName.isBlank()) return null
            if (rawName.startsWith("/") || rawName.contains('\\') || rawName.contains('\u0000')) {
                return null
            }
            val segments = rawName.split('/')
            if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
            return rawName
        }

        /**
         * Unzips [bytes] into a relative-path-to-bytes map, returning null when
         * [bytes] is not a valid zip, contains unsafe traversal paths, or exceeds
         * entry-count or decompressed-size caps.
         */
        fun unzip(bytes: ByteArray): Map<String, ByteArray>? {
            val files = mutableMapOf<String, ByteArray>()
            var totalUncompressed = 0L
            var entryCount = 0
            val ok =
                runCatching {
                    ZipInputStream(bytes.inputStream()).use { zip ->
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            entryCount++
                            if (entryCount > MAX_ENTRIES) return@runCatching false
                            if (!entry.isDirectory) {
                                val safePath = sanitizeEntryPath(entry.name) ?: return@runCatching false
                                val remaining =
                                    (MAX_TOTAL_UNCOMPRESSED_BYTES - totalUncompressed)
                                        .coerceAtMost(
                                            MAX_ENTRY_BYTES.toLong(),
                                        ).toInt()
                                val data = readBoundedBytes(zip, remaining)
                                if (data.size > remaining) return@runCatching false
                                totalUncompressed += data.size
                                files[safePath] = data
                            }
                            zip.closeEntry()
                        }
                        true
                    }
                }.getOrDefault(false)
            return files.takeIf { ok && it.isNotEmpty() }
        }
    }
}
