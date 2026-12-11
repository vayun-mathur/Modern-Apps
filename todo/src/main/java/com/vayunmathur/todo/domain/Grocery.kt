package com.vayunmathur.todo.domain

/**
 * Pure grocery-item parsing for the Grocery smart view.
 *
 * Membership in the view is decided by [TodoQuery] (the `grocery` tag or a
 * grocery-named list); this object only reads quantity/unit information out of
 * a task title so the row can show a clean display title plus a quantity chip,
 * and so a share/export line can keep the quantity.
 *
 * Recognised forms (matching is case-insensitive, quantities may be decimal):
 * - leading multiplier: `"2x Milk"`, `"2 x Milk"`, `"x2 Milk"`
 * - trailing multiplier: `"Milk x2"`, `"Milk x 2"`
 * - leading amount with unit: `"1 kg Rice"`, `"1.5 l Milk"`, `"2 dozen Eggs"`
 * - trailing amount with unit: `"Rice 1 kg"`
 * - leading bare amount: `"3 Milk"` (shown as `×3`)
 *
 * The unit set is deliberately small: `kg`, `g`, `l`, `ml`, `dozen`, `pack`.
 * Anything else — including a quantity with no following title (`"x2"`,
 * `"2x"`, `"3"`), a unit with no title, or an unrecognised unit — passes
 * through unchanged with a null [Parsed.quantityLabel].
 */
object Grocery {
    /** Tag that marks a task as a grocery item (matched case-insensitively). */
    const val TAG = "grocery"

    /** List names (lowercase, trimmed) that mark every task in them as groceries. */
    val LIST_NAMES: Set<String> = setOf("grocery", "groceries", "shopping")

    /** One parsed title: the title without its quantity, and the chip/share label. */
    data class Parsed(
        val displayTitle: String,
        /** e.g. `×2`, `1 kg`, `1.5 l`; null when no quantity was recognised. */
        val quantityLabel: String? = null,
    )

    private const val NUMBER = """\d+(?:\.\d+)?"""
    private const val UNIT = """kg|g|l|ml|dozen|pack"""

    private val leadingUnit = Regex("""^($NUMBER)\s*($UNIT)\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val trailingUnit = Regex("""^(.+?)\s+($NUMBER)\s*($UNIT)$""", RegexOption.IGNORE_CASE)
    private val leadingX = Regex("""^(?:($NUMBER)\s*x|x\s*($NUMBER))\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val trailingX = Regex("""^(.+?)\s+x\s*($NUMBER)$""", RegexOption.IGNORE_CASE)
    private val leadingBare = Regex("""^($NUMBER)\s+(.+)$""")

    /** Parses [title]; unparseable titles return the trimmed title with no label. */
    fun parse(title: String): Parsed {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return Parsed(trimmed)
        return parseLeadingUnit(trimmed) ?: parseTrailingUnit(trimmed) ?: parseLeadingX(trimmed)
            ?: parseTrailingX(trimmed) ?: parseLeadingBare(trimmed) ?: Parsed(trimmed)
    }

    private fun parseLeadingUnit(trimmed: String): Parsed? = leadingUnit.matchEntire(trimmed)?.let { m ->
        val rest = m.groupValues[3].trim()
        if (rest.isEmpty()) {
            null
        } else {
            Parsed(rest, "${formatQuantity(m.groupValues[1])} ${m.groupValues[2].lowercase()}")
        }
    }

    private fun parseTrailingUnit(trimmed: String): Parsed? = trailingUnit.matchEntire(trimmed)?.let { m ->
        val rest = m.groupValues[1].trim()
        if (rest.isEmpty()) {
            null
        } else {
            Parsed(rest, "${formatQuantity(m.groupValues[2])} ${m.groupValues[3].lowercase()}")
        }
    }

    private fun parseLeadingX(trimmed: String): Parsed? = leadingX.matchEntire(trimmed)?.let { m ->
        val number = m.groupValues[1].ifEmpty { m.groupValues[2] }
        val rest = m.groupValues[3].trim()
        if (rest.isEmpty() || number.isEmpty()) null else Parsed(rest, "×${formatQuantity(number)}")
    }

    private fun parseTrailingX(trimmed: String): Parsed? = trailingX.matchEntire(trimmed)?.let { m ->
        val rest = m.groupValues[1].trim()
        if (rest.isEmpty()) null else Parsed(rest, "×${formatQuantity(m.groupValues[2])}")
    }

    private fun parseLeadingBare(trimmed: String): Parsed? = leadingBare.matchEntire(trimmed)?.let { m ->
        val rest = m.groupValues[2].trim()
        // A bare leading number followed by a lone unit word is a quantity
        // with no item (e.g. "1 kg") — leave it untouched.
        if (rest.isEmpty() || rest.lowercase() in UNIT_ALTERNATIVES) {
            null
        } else {
            Parsed(rest, "×${formatQuantity(m.groupValues[1])}")
        }
    }

    /** Plain-text line for sharing one item, keeping its quantity when present. */
    fun shareLine(title: String): String {
        val parsed = parse(title)
        val label = parsed.quantityLabel ?: return parsed.displayTitle
        // Unit labels read naturally before the item; multipliers after it.
        return if (label.startsWith("×")) "${parsed.displayTitle} $label" else "$label ${parsed.displayTitle}"
    }

    /** Open grocery titles as plain text, one item per line with quantity. */
    fun shareText(titles: List<String>): String = titles.joinToString("\n") { shareLine(it) }

    private val UNIT_ALTERNATIVES: Set<String> = setOf("kg", "g", "l", "ml", "dozen", "pack")

    /** `2.0` → `2`, `1.50` → `1.5`, `1.5` → `1.5`. */
    private fun formatQuantity(raw: String): String {
        if ('.' !in raw) return raw.trimStart('0').ifEmpty { "0" }
        val trimmed = raw.trimEnd('0').trimEnd('.')
        return trimmed.trimStart('0').ifEmpty { "0" }.let { if (it.startsWith(".")) "0$it" else it }
    }
}
