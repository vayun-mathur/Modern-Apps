
package com.vayunmathur.wallet.data

import android.content.Context
import android.net.Uri
import com.vayunmathur.wallet.domain.ParsedPass
import com.vayunmathur.wallet.domain.PassTrust
import com.vayunmathur.wallet.domain.PkPassParser
import java.io.File
import java.util.zip.ZipInputStream

/** Outcome of importing one .pkpass file. */
sealed interface ImportResult {
    data class Success(
        val pass: Pass,
    ) : ImportResult

    data class Failure(
        val message: String,
    ) : ImportResult
}

/**
 * Data-layer file handling for .pkpass bundles: reads the source bytes,
 * unzips them into a file map (parsing itself lives in the pure domain
 * parser), copies the original bundle into app-private `files/passes/`,
 * and stores the parsed row through [WalletRepository].
 */
class PkPassFiles(
    private val context: Context,
    private val repository: WalletRepository,
) {
    fun passFile(pass: Pass): File = File(passesDir(), pass.fileName)

    suspend fun importFromUri(uri: Uri): ImportResult {
        val bytes =
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull() ?: return ImportResult.Failure("Could not read that file.")
        return importBytes(bytes)
    }

    suspend fun importBytes(bytes: ByteArray): ImportResult {
        if (bytes.isEmpty()) return ImportResult.Failure("That file is empty.")
        val files = unzip(bytes) ?: return ImportResult.Failure("That file is not a valid .pkpass bundle.")
        val parsed =
            PkPassParser.parse(files)
                ?: return ImportResult.Failure("That .pkpass has no readable pass.json.")
        val fileName = sanitizedFileName(parsed)
        val target = File(passesDir(), fileName)
        runCatching { target.writeBytes(bytes) }
            .onFailure { return ImportResult.Failure("Could not store that pass.") }
        val pass = parsed.toEntity(fileName, System.currentTimeMillis())
        repository.upsertPass(pass)
        return ImportResult.Success(pass)
    }

    suspend fun deletePass(pass: Pass) {
        repository.deletePass(pass.id)
        runCatching { passFile(pass).delete() }
    }

    private fun passesDir(): File = File(context.filesDir, "passes").apply { mkdirs() }

    private fun sanitizedFileName(parsed: ParsedPass): String {
        val safe =
            parsed.serialNumber
                .map { ch ->
                    if (ch.isLetterOrDigit() || ch == '-' || ch == '_') ch else '_'
                }.joinToString("")
        return "${safe.ifBlank { "pass" }}.pkpass"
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

    companion object {
        private const val MAX_ENTRIES = 64
        private const val MAX_ENTRY_BYTES = 8 * 1024 * 1024

        /** Unzips [bytes] into a filename-to-bytes map, or null when not a zip. */
        fun unzip(bytes: ByteArray): Map<String, ByteArray>? {
            val files = mutableMapOf<String, ByteArray>()
            runCatching {
                ZipInputStream(bytes.inputStream()).use { zip ->
                    repeat(MAX_ENTRIES) {
                        val entry = zip.nextEntry ?: return@repeat
                        if (!entry.isDirectory) {
                            val data = zip.readBytes()
                            if (data.size <= MAX_ENTRY_BYTES) {
                                files[entry.name.substringAfterLast('/')] = data
                            }
                        }
                        zip.closeEntry()
                    }
                }
            }.onFailure { return null }
            return files.takeIf { it.isNotEmpty() }
        }
    }
}
