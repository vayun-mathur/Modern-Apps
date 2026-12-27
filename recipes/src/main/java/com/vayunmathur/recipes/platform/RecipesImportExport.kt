package com.vayunmathur.recipes.platform

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.vayunmathur.recipes.domain.CooklangCodec
import com.vayunmathur.recipes.domain.JsonLdRecipeCodec
import com.vayunmathur.recipes.domain.PaprikaCodec
import com.vayunmathur.recipes.domain.RecipeExportFormat
import com.vayunmathur.recipes.domain.RecipeItem
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * ContentResolver I/O bridge for importing and exporting recipes across Cooklang (`.cook`),
 * Schema.org JSON-LD (`.json` / `.jsonld`), and Paprika (`.paprikarecipe` / `.paprikarecipes`).
 */
object RecipesImportExport {
    private const val MAX_IMPORT_BYTES = 32 * 1024 * 1024
    private const val BUFFER_BYTES = 8192
    private const val GZIP_MAGIC_0 = 0x1F.toByte()
    private const val GZIP_MAGIC_1 = 0x8B.toByte()
    private const val ZIP_MAGIC_0 = 0x50.toByte()
    private const val ZIP_MAGIC_1 = 0x4B.toByte()

    /** Reads [uri] and auto-detects Paprika, Schema.org JSON-LD, or Cooklang format. */
    fun importFromUri(
        context: Context,
        uri: Uri,
    ): List<RecipeItem> {
        val bytes = readBoundedBytes(context, uri)
        if (bytes.isEmpty()) return emptyList()
        val displayName = resolveDisplayName(context, uri)
        val loweredName = displayName.lowercase()
        val fallbackTitle = displayName.substringBeforeLast('.').ifBlank { "Imported Recipe" }

        return when {
            isPaprikaInput(bytes, loweredName) -> PaprikaCodec.parseBytes(bytes)
            loweredName.endsWith(".cook") -> parseCooklangBytes(bytes, fallbackTitle)
            else -> parseTextAutoDetect(bytes, loweredName, fallbackTitle)
        }
    }

    private fun isPaprikaInput(
        bytes: ByteArray,
        loweredName: String,
    ): Boolean =
        isBinaryArchive(bytes) ||
            loweredName.endsWith(".paprikarecipe") ||
            loweredName.endsWith(".paprikarecipes")

    private fun parseCooklangBytes(
        bytes: ByteArray,
        fallbackTitle: String,
    ): List<RecipeItem> {
        val text = bytes.toString(Charsets.UTF_8).trim()
        return if (text.isEmpty()) emptyList() else listOfNotNull(CooklangCodec.parse(text, fallbackTitle))
    }

    private fun parseTextAutoDetect(
        bytes: ByteArray,
        loweredName: String,
        fallbackTitle: String,
    ): List<RecipeItem> {
        val text = bytes.toString(Charsets.UTF_8).trim()
        if (text.isEmpty()) return emptyList()
        if (looksLikeJson(text, loweredName)) {
            val jsonLd = JsonLdRecipeCodec.parseAll(text)
            if (jsonLd.isNotEmpty()) return jsonLd
            val paprikaJson = PaprikaCodec.parseBytes(bytes)
            if (paprikaJson.isNotEmpty()) return paprikaJson
        }
        return listOfNotNull(CooklangCodec.parse(text, fallbackTitle))
    }

    private fun looksLikeJson(
        text: String,
        loweredName: String,
    ): Boolean {
        val hasJsonPrefix = text.startsWith("{") || text.startsWith("[")
        val hasJsonExt = loweredName.endsWith(".json") || loweredName.endsWith(".jsonld")
        return hasJsonPrefix || hasJsonExt
    }

    /** Serializes [recipe] into [format] and writes the bytes to [uri]. */
    fun exportToUri(
        context: Context,
        uri: Uri,
        recipe: RecipeItem,
        format: RecipeExportFormat,
    ) {
        val bytes =
            when (format) {
                RecipeExportFormat.COOKLANG -> CooklangCodec.serialize(recipe).toByteArray(Charsets.UTF_8)
                RecipeExportFormat.JSON_LD -> JsonLdRecipeCodec.serialize(recipe).toByteArray(Charsets.UTF_8)
                RecipeExportFormat.PAPRIKA_SINGLE -> PaprikaCodec.exportSingle(recipe)
                RecipeExportFormat.PAPRIKA_ARCHIVE -> PaprikaCodec.exportArchive(listOf(recipe))
            }
        val stream =
            context.contentResolver.openOutputStream(uri)
                ?: throw IOException("Could not open export destination")
        stream.use { out ->
            out.write(bytes)
            out.flush()
        }
    }

    /** Builds a clean suggested filename for SAF `CreateDocument` export. */
    fun suggestedFileName(
        recipe: RecipeItem,
        format: RecipeExportFormat,
    ): String {
        val slug =
            recipe.title
                .trim()
                .replace(Regex("""[^A-Za-z0-9._ -]+"""), "_")
                .trim('.', ' ', '_')
                .take(64)
                .ifEmpty { "recipe" }
        return "$slug.${format.extension}"
    }

    private fun readBoundedBytes(
        context: Context,
        uri: Uri,
    ): ByteArray {
        val stream =
            context.contentResolver.openInputStream(uri)
                ?: throw IOException("Could not open selected file")
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(BUFFER_BYTES)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > MAX_IMPORT_BYTES) {
                    throw IOException("File exceeds maximum import size (32 MB)")
                }
                out.write(buf, 0, read)
            }
            return out.toByteArray()
        }
    }

    private fun resolveDisplayName(
        context: Context,
        uri: Uri,
    ): String {
        runCatching {
            context.contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(0)
                        if (!name.isNullOrBlank()) return name
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    }

    private fun isBinaryArchive(bytes: ByteArray): Boolean =
        bytes.size >= 2 &&
            (
                (bytes[0] == GZIP_MAGIC_0 && bytes[1] == GZIP_MAGIC_1) ||
                    (bytes[0] == ZIP_MAGIC_0 && bytes[1] == ZIP_MAGIC_1)
            )
}
