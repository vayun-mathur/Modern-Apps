package com.vayunmathur.recipes.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Pure Paprika `.paprikarecipe` (gzipped JSON) and `.paprikarecipes` (ZIP archive of
 * gzipped `.paprikarecipe` JSON entries) parser and exporter with strict ZIP-slip and
 * zip-bomb protection.
 */
object PaprikaCodec {
    private const val MAX_ARCHIVE_ENTRIES = 5_000
    private const val MAX_ENTRY_BYTES = 2 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 64 * 1024 * 1024
    private const val GZIP_MAGIC_0 = 0x1F.toByte()
    private const val GZIP_MAGIC_1 = 0x8B.toByte()
    private const val ZIP_MAGIC_0 = 0x50.toByte()
    private const val ZIP_MAGIC_1 = 0x4B.toByte()
    private const val BUFFER_SIZE = 8192

    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            encodeDefaults = true
        }

    private val CALORIES_REGEX = Regex("""(?i)(?:calories|energy)\s*:?\s*(\d+(?:\.\d+)?)""")
    private val PROTEIN_REGEX = Regex("""(?i)protein\s*:?\s*(\d+(?:\.\d+)?)""")
    private val CARBS_REGEX = Regex("""(?i)(?:carbs?|carbohydrates?)\s*:?\s*(\d+(?:\.\d+)?)""")
    private val FAT_REGEX = Regex("""(?i)(?:total\s+)?fat\s*:?\s*(\d+(?:\.\d+)?)""")
    private val FIBER_REGEX = Regex("""(?i)(?:dietary\s+)?fiber\s*:?\s*(\d+(?:\.\d+)?)""")
    private val SUGAR_REGEX = Regex("""(?i)sugars?\s*:?\s*(\d+(?:\.\d+)?)""")
    private val SODIUM_REGEX = Regex("""(?i)sodium\s*:?\s*(\d+(?:\.\d+)?)""")
    private val NUMBER_REGEX = Regex("""\d+(?:\.\d+)?""")
    private val UNSAFE_FILENAME_REGEX = Regex("""[^A-Za-z0-9._ -]+""")

    @Serializable
    private data class PaprikaDto(
        val uid: String = "",
        val name: String = "",
        val description: String = "",
        val source: String = "",
        @SerialName("source_url")
        val sourceUrl: String = "",
        val categories: List<String> = emptyList(),
        @SerialName("prep_time")
        val prepTime: String = "",
        @SerialName("cook_time")
        val cookTime: String = "",
        @SerialName("total_time")
        val totalTime: String = "",
        val servings: String = "",
        val ingredients: String = "",
        val directions: String = "",
        @SerialName("nutritional_info")
        val nutritionalInfo: String = "",
        val notes: String = "",
        val rating: Int = 0,
    )

    /**
     * Parses either a single `.paprikarecipe` (gzipped or plain JSON) or a `.paprikarecipes`
     * ZIP archive from raw bytes. Rejects unsafe ZIP paths and oversized entries cleanly.
     */
    fun parseBytes(bytes: ByteArray): List<RecipeItem> {
        if (bytes.isEmpty()) return emptyList()
        return when {
            isZip(bytes) -> parseArchive(bytes)
            isGzip(bytes) -> listOfNotNull(parseSingleGzipped(bytes))
            else -> listOfNotNull(parseSingleJson(bytes.toString(Charsets.UTF_8)))
        }
    }

    /** Exports a single [RecipeItem] as a standard gzipped `.paprikarecipe` byte array. */
    fun exportSingle(recipe: RecipeItem): ByteArray {
        val jsonText = json.encodeToString(PaprikaDto.serializer(), toDto(recipe))
        return gzipBytes(jsonText.toByteArray(Charsets.UTF_8))
    }

    /** Exports one or more [RecipeItem]s as a `.paprikarecipes` ZIP archive of gzipped entries. */
    fun exportArchive(recipes: List<RecipeItem>): ByteArray {
        val out = ByteArrayOutputStream()
        val usedNames = mutableSetOf<String>()
        ZipOutputStream(out).use { zip ->
            for (recipe in recipes) {
                val baseName = sanitizeEntryFileName(recipe.title)
                var candidate = "$baseName.paprikarecipe"
                var suffix = 2
                while (!usedNames.add(candidate.lowercase())) {
                    candidate = "$baseName-$suffix.paprikarecipe"
                    suffix++
                }
                zip.putNextEntry(ZipEntry(candidate))
                zip.write(exportSingle(recipe))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /**
     * Validates a ZIP entry name against ZIP-slip traversal attacks. Rejects empty names,
     * leading slashes, backslashes, null bytes, drive prefixes, and `..` path segments.
     */
    internal fun isSafeZipEntryName(name: String): Boolean {
        if (name.isBlank() || name.startsWith("/") || name.startsWith("\\")) return false
        if ('\\' in name || '\u0000' in name || ':' in name) return false
        val segments = name.split('/')
        return segments.none { it == ".." || it == "." }
    }

    private fun parseArchive(bytes: ByteArray): List<RecipeItem> {
        val recipes = mutableListOf<RecipeItem>()
        var entryCount = 0
        var totalBytes = 0L

        runCatching {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        entryCount++
                        if (entryCount > MAX_ARCHIVE_ENTRIES) break
                        if (!isSafeZipEntryName(entry.name)) {
                            throw SecurityException("Unsafe ZIP entry path rejected: ${entry.name}")
                        }
                        val remaining = (MAX_TOTAL_BYTES - totalBytes).coerceAtMost(MAX_ENTRY_BYTES.toLong()).toInt()
                        if (remaining <= 0) break
                        val entryBytes = readBounded(zip, remaining) ?: break
                        totalBytes += entryBytes.size
                        val decoded =
                            if (isGzip(entryBytes)) {
                                parseSingleGzipped(entryBytes)
                            } else {
                                parseSingleJson(entryBytes.toString(Charsets.UTF_8))
                            }
                        if (decoded != null) recipes += decoded
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
        return recipes
    }

    private fun parseSingleGzipped(bytes: ByteArray): RecipeItem? {
        val uncompressed =
            runCatching {
                GZIPInputStream(ByteArrayInputStream(bytes)).use { gz ->
                    readBounded(gz, MAX_ENTRY_BYTES)
                }
            }.getOrNull() ?: return null
        return parseSingleJson(uncompressed.toString(Charsets.UTF_8))
    }

    private fun parseSingleJson(rawJson: String): RecipeItem? {
        val dto =
            runCatching { json.decodeFromString(PaprikaDto.serializer(), rawJson) }.getOrNull()
                ?: return null
        val title = dto.name.trim()
        if (title.isEmpty()) return null

        val prep = IsoDurationParser.parseToMinutes(dto.prepTime)
        val cook = IsoDurationParser.parseToMinutes(dto.cookTime)
        val total = IsoDurationParser.parseToMinutes(dto.totalTime)
        val servings =
            NUMBER_REGEX
                .find(dto.servings)
                ?.value
                ?.toDoubleOrNull()
                ?.takeIf { it > 0.0 } ?: 1.0
        val ingredients =
            dto.ingredients
                .split('\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        val steps =
            dto.directions
                .split('\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() }

        return RecipeItem(
            key = RecipeItem.userKey(0L),
            sourceKind = RecipeSourceKind.USER,
            rawId = 0L,
            title = title,
            description = dto.description.trim(),
            source = dto.source.trim().ifEmpty { dto.sourceUrl.trim() },
            category =
                dto.categories
                    .firstOrNull()
                    ?.trim()
                    .orEmpty(),
            tags =
                dto.categories
                    .map { it.trim().lowercase() }
                    .filter { it.isNotEmpty() }
                    .distinct(),
            prepMinutes = prep,
            cookMinutes = cook,
            totalMinutes = if (total > 0) total else prep + cook,
            servings = servings,
            ingredients = ingredients,
            steps = steps,
            nutrition = parseNutritionText(dto.nutritionalInfo),
            userRating = dto.rating.takeIf { it in 1..5 },
            userNotes = dto.notes.trim(),
        )
    }

    private fun toDto(recipe: RecipeItem): PaprikaDto =
        PaprikaDto(
            uid = recipe.key,
            name = recipe.title,
            description = recipe.description,
            source = recipe.source,
            categories =
                (listOf(recipe.category) + recipe.tags)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct(),
            prepTime = if (recipe.prepMinutes > 0) "${recipe.prepMinutes} min" else "",
            cookTime = if (recipe.cookMinutes > 0) "${recipe.cookMinutes} min" else "",
            totalTime = if (recipe.effectiveTotalMinutes > 0) "${recipe.effectiveTotalMinutes} min" else "",
            servings = IngredientScaler.formatQuantity(recipe.servings),
            ingredients = recipe.ingredients.joinToString("\n"),
            directions = recipe.steps.joinToString("\n\n"),
            nutritionalInfo = formatNutritionText(recipe.nutrition),
            notes = recipe.userNotes,
            rating = recipe.userRating ?: 0,
        )

    private fun parseNutritionText(text: String): RecipeNutrition {
        if (text.isBlank()) return RecipeNutrition()
        return RecipeNutrition(
            caloriesKcal =
                CALORIES_REGEX
                    .find(text)
                    ?.groupValues
                    ?.get(1)
                    ?.toDoubleOrNull(),
            proteinGrams =
                PROTEIN_REGEX
                    .find(text)
                    ?.groupValues
                    ?.get(1)
                    ?.toDoubleOrNull(),
            carbsGrams =
                CARBS_REGEX
                    .find(text)
                    ?.groupValues
                    ?.get(1)
                    ?.toDoubleOrNull(),
            fatGrams =
                FAT_REGEX
                    .find(text)
                    ?.groupValues
                    ?.get(1)
                    ?.toDoubleOrNull(),
            fiberGrams =
                FIBER_REGEX
                    .find(text)
                    ?.groupValues
                    ?.get(1)
                    ?.toDoubleOrNull(),
            sugarGrams =
                SUGAR_REGEX
                    .find(text)
                    ?.groupValues
                    ?.get(1)
                    ?.toDoubleOrNull(),
            sodiumMg =
                SODIUM_REGEX
                    .find(text)
                    ?.groupValues
                    ?.get(1)
                    ?.toDoubleOrNull(),
        )
    }

    private fun formatNutritionText(n: RecipeNutrition): String =
        buildList {
            n.caloriesKcal?.let { add("Calories: ${it.toInt()} kcal") }
            n.proteinGrams?.let { add("Protein: ${trimDecimal(it)} g") }
            n.carbsGrams?.let { add("Carbohydrates: ${trimDecimal(it)} g") }
            n.fatGrams?.let { add("Fat: ${trimDecimal(it)} g") }
            n.fiberGrams?.let { add("Fiber: ${trimDecimal(it)} g") }
            n.sugarGrams?.let { add("Sugar: ${trimDecimal(it)} g") }
            n.sodiumMg?.let { add("Sodium: ${it.toInt()} mg") }
        }.joinToString("\n")

    private fun sanitizeEntryFileName(title: String): String {
        val cleaned = UNSAFE_FILENAME_REGEX.replace(title.trim(), "_").trim('.', ' ', '_')
        return cleaned.take(64).ifEmpty { "recipe" }
    }

    private fun gzipBytes(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(input) }
        return out.toByteArray()
    }

    private fun readBounded(
        input: InputStream,
        maxBytes: Int,
    ): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun isGzip(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[0] == GZIP_MAGIC_0 && bytes[1] == GZIP_MAGIC_1

    private fun isZip(bytes: ByteArray): Boolean = bytes.size >= 2 && bytes[0] == ZIP_MAGIC_0 && bytes[1] == ZIP_MAGIC_1

    private fun trimDecimal(value: Double): String {
        val rounded = kotlin.math.round(value * 10.0) / 10.0
        return rounded.toString().trimEnd('0').trimEnd('.')
    }
}
