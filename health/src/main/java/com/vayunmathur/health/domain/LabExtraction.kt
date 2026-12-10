package com.vayunmathur.health.domain

import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** One lab test extracted from one PDF page by OpenAssistant. Pure data. */
data class ExtractedLabResult(
    val name: String,
    val value: Double?,
    val valueText: String?,
    val unit: String?,
    val referenceLow: Double?,
    val referenceHigh: Double?,
    val date: LocalDate?,
    val panel: String?,
    val page: Int,
)

/** Extraction schema, prompt and provider-side clamping for lab PDF import. */
object LabExtraction {
    const val MAX_NAME = 120
    const val MAX_UNIT = 32
    const val MAX_TEXT = 80

    const val SCHEMA: String =
        """{"type":"object","properties":{"results":{"type":"array","items":{"type":"object","properties":{"name":{"type":"string"},"value":{},"unit":{"type":["string","null"]},"referenceLow":{"type":["number","null"]},"referenceHigh":{"type":["number","null"]},"date":{"type":["string","null"]},"panel":{"type":["string","null"]}},"required":["name"]}}},"required":["results"]}"""

    fun prompt(page: Int): String =
        "Extract ALL lab test results visible on page $page of this lab report. " +
            "For each test return name, value (number when numeric, otherwise the exact wording), " +
            "unit, referenceLow, referenceHigh, date (yyyy-MM-dd if shown), and panel/group heading if shown. " +
            "Do not invent values that are not visible."

    fun dedupeKey(r: ExtractedLabResult): String =
        listOf(
            normalizeName(r.name),
            r.date?.toString() ?: "",
            r.value?.toString() ?: r.valueText?.trim()?.lowercase().orEmpty(),
        ).joinToString("|")

    fun normalizeName(name: String): String =
        name.trim().lowercase().replace(Regex("\\s+"), " ")

    /**
     * Parses a lab numeric string without confusing US thousands commas ("1,200", "250,000",
     * "1,234.5") for European decimal commas ("5,4", "12,35"), and rejects non-finite values.
     */
    private val THOUSANDS_PATTERN = Regex("^[+-]?\\d{1,3}(,\\d{3})+(\\.\\d+)?$")
    private val DECIMAL_COMMA_PATTERN = Regex("^[+-]?\\d+,\\d{1,2}$")

    fun parseLabDouble(raw: String): Double? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val normalized = when {
            THOUSANDS_PATTERN.matches(trimmed) -> trimmed.replace(",", "")
            DECIMAL_COMMA_PATTERN.matches(trimmed) -> trimmed.replace(',', '.')
            else -> trimmed
        }
        return normalized.toDoubleOrNull()?.takeIf { it.isFinite() }
    }
}

/** Non-throwing parser: malformed model output yields no results plus a rejected count. */
object LabExtractionParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Output(val results: List<ExtractedLabResult>, val rejectedRows: Int)

    fun parse(raw: String, page: Int): Output {
        val root: JsonElement = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return Output(emptyList(), 1)
        val rows: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["results"] as? JsonArray) ?: return Output(emptyList(), 1)
            else -> return Output(emptyList(), 1)
        }
        var rejected = 0
        val parsed = rows.mapNotNull { el ->
            val row = el as? JsonObject ?: run { rejected++; return@mapNotNull null }
            val name = (row["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (name.isBlank()) { rejected++; return@mapNotNull null }
            val rawValue = row["value"]
            val numeric = (rawValue as? JsonPrimitive)?.let { p ->
                if (!p.isString) {
                    p.doubleOrNull?.takeIf { it.isFinite() }
                } else {
                    p.contentOrNull?.let(LabExtraction::parseLabDouble)
                }
            }
            val valueText = if (numeric == null) {
                (rawValue as? JsonPrimitive)?.contentOrNull?.trim()?.take(LabExtraction.MAX_TEXT)?.ifBlank { null }
            } else null
            var low = (row["referenceLow"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
            var high = (row["referenceHigh"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
            if (low != null && high != null && low > high) { low = null; high = null }
            ExtractedLabResult(
                name = name.take(LabExtraction.MAX_NAME),
                value = numeric,
                valueText = valueText,
                unit = (row["unit"] as? JsonPrimitive)?.contentOrNull?.trim()?.take(LabExtraction.MAX_UNIT)?.ifBlank { null },
                referenceLow = low, referenceHigh = high,
                date = (row["date"] as? JsonPrimitive)?.contentOrNull?.trim()?.let {
                    runCatching { LocalDate.parse(it) }.getOrNull()
                },
                panel = (row["panel"] as? JsonPrimitive)?.contentOrNull?.trim()?.take(LabExtraction.MAX_TEXT)?.ifBlank { null },
                page = page,
            )
        }
        return Output(parsed, rejected)
    }
}
