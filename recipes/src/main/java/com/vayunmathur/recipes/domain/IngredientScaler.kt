package com.vayunmathur.recipes.domain

import kotlin.math.abs
import kotlin.math.round

/**
 * Pure parser and formatter for dynamically scaling ingredient quantities and recipe
 * nutrition macros when the user changes serving counts.
 *
 * Handles integers (`2 cups`), decimals (`1.5 tbsp`), fractions (`1/2 tsp`), mixed fractions
 * (`1 1/2 cups`), Unicode vulgar fractions (`½ cup`, `1½ cups`), and ranges (`2-3 cloves`).
 */
object IngredientScaler {
    private val UNICODE_FRACTIONS =
        mapOf(
            '\u00BC' to "1/4",
            '\u00BD' to "1/2",
            '\u00BE' to "3/4",
            '\u2150' to "1/7",
            '\u2151' to "1/9",
            '\u2152' to "1/10",
            '\u2153' to "1/3",
            '\u2154' to "2/3",
            '\u2155' to "1/5",
            '\u2156' to "2/5",
            '\u2157' to "3/5",
            '\u2158' to "4/5",
            '\u2159' to "1/6",
            '\u215A' to "5/6",
            '\u215B' to "1/8",
            '\u215C' to "3/8",
            '\u215D' to "5/8",
            '\u215E' to "7/8",
        )

    private val PRETTY_FRACTIONS =
        listOf(
            0.125 to "1/8",
            0.25 to "1/4",
            1.0 / 3.0 to "1/3",
            0.375 to "3/8",
            0.5 to "1/2",
            0.625 to "5/8",
            2.0 / 3.0 to "2/3",
            0.75 to "3/4",
            0.875 to "7/8",
        )

    private const val FRACTION_TOLERANCE = 0.025
    private const val NUMBER_TOKEN = """(?:\d+\s+\d+/\d+|\d+/\d+|\d+(?:\.\d+)?)"""
    private val LEADING_QUANTITY_REGEX =
        Regex(
            """^\s*($NUMBER_TOKEN)(?:\s*([-–—]|to)\s*($NUMBER_TOKEN))?(?=\s|$)(.*)$""",
            RegexOption.IGNORE_CASE,
        )

    /** Scales every leading numeric quantity in [ingredients] by [factor]. */
    fun scaleIngredients(
        ingredients: List<String>,
        factor: Double,
    ): List<String> {
        if (!factor.isFinite() || factor <= 0.0 || abs(factor - 1.0) < 1e-6) return ingredients
        return ingredients.map { scaleLine(it, factor) }
    }

    /** Scales a single ingredient line by [factor], returning it unchanged if no leading quantity exists. */
    fun scaleLine(
        line: String,
        factor: Double,
    ): String {
        if (!factor.isFinite() || factor <= 0.0 || abs(factor - 1.0) < 1e-6) return line
        val normalized = expandUnicodeFractions(line)
        val match = LEADING_QUANTITY_REGEX.matchEntire(normalized) ?: return line
        val firstRaw = match.groupValues[1]
        val separator = match.groupValues[2]
        val secondRaw = match.groupValues[3]
        val rest = match.groupValues[4]

        val firstVal = parseNumber(firstRaw) ?: return line
        val scaledFirst = formatQuantity(firstVal * factor)
        if (secondRaw.isNotEmpty()) {
            val secondVal = parseNumber(secondRaw) ?: return line
            val scaledSecond = formatQuantity(secondVal * factor)
            val joiner = if (separator.equals("to", ignoreCase = true)) " to " else "-"
            return "$scaledFirst$joiner$scaledSecond$rest"
        }
        return "$scaledFirst$rest"
    }

    /** Parses an integer, decimal, simple fraction, or mixed fraction string into a [Double]. */
    fun parseNumber(raw: String): Double? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val spaceIdx = trimmed.indexOf(' ')
        if (spaceIdx > 0) {
            val whole = trimmed.substring(0, spaceIdx).trim().toDoubleOrNull() ?: return null
            val frac = parseFraction(trimmed.substring(spaceIdx + 1).trim()) ?: return null
            return whole + frac
        }
        return if ('/' in trimmed) parseFraction(trimmed) else trimmed.toDoubleOrNull()
    }

    /** Formats a positive quantity into a clean human-readable number or mixed fraction. */
    fun formatQuantity(value: Double): String {
        if (!value.isFinite() || value <= 0.0) return "0"
        val whole = value.toInt()
        val frac = value - whole
        if (frac < FRACTION_TOLERANCE) {
            return if (whole > 0) whole.toString() else formatDecimal(value)
        }
        if (1.0 - frac < FRACTION_TOLERANCE) {
            return (whole + 1).toString()
        }
        val pretty = PRETTY_FRACTIONS.firstOrNull { abs(frac - it.first) < FRACTION_TOLERANCE }
        if (pretty != null) {
            return if (whole > 0) "$whole ${pretty.second}" else pretty.second
        }
        return formatDecimal(value)
    }

    /** Extracts a leading numeric quantity and unit for Cooklang serialization if present. */
    fun splitLeadingQuantity(line: String): Triple<String, String, String>? {
        val normalized = expandUnicodeFractions(line).trim()
        val match = LEADING_QUANTITY_REGEX.matchEntire(normalized) ?: return null
        val qty = match.groupValues[1].trim()
        val rest = match.groupValues[4].trim()
        if (rest.isEmpty()) return Triple(qty, "", "")
        val parts = rest.split(Regex("""\s+"""), limit = 2)
        val firstWord = parts[0]
        return if (parts.size == 2 && firstWord.lowercase() in KNOWN_UNITS) {
            Triple(qty, firstWord, parts[1])
        } else {
            Triple(qty, "", rest)
        }
    }

    private fun parseFraction(raw: String): Double? {
        val slash = raw.indexOf('/')
        if (slash <= 0 || slash == raw.lastIndex) return null
        val num = raw.substring(0, slash).trim().toDoubleOrNull() ?: return null
        val den = raw.substring(slash + 1).trim().toDoubleOrNull() ?: return null
        if (den == 0.0) return null
        return num / den
    }

    private fun formatDecimal(value: Double): String {
        val rounded = round(value * 100.0) / 100.0
        val text = rounded.toString()
        return text.trimEnd('0').trimEnd('.')
    }

    private fun expandUnicodeFractions(input: String): String {
        val sb = StringBuilder(input.length + 4)
        for (i in input.indices) {
            val ch = input[i]
            val replacement = UNICODE_FRACTIONS[ch]
            if (replacement != null) {
                if (i > 0 && input[i - 1].isDigit()) {
                    sb.append(' ')
                }
                sb.append(replacement)
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private val KNOWN_UNITS =
        setOf(
            "tsp",
            "teaspoon",
            "teaspoons",
            "tbsp",
            "tablespoon",
            "tablespoons",
            "cup",
            "cups",
            "oz",
            "ounce",
            "ounces",
            "lb",
            "lbs",
            "pound",
            "pounds",
            "g",
            "gram",
            "grams",
            "kg",
            "kilogram",
            "kilograms",
            "ml",
            "milliliter",
            "milliliters",
            "l",
            "liter",
            "liters",
            "pinch",
            "dash",
            "clove",
            "cloves",
            "slice",
            "slices",
            "can",
            "cans",
            "bunch",
            "sprig",
            "sprigs",
            "stalk",
            "stalks",
        )
}
