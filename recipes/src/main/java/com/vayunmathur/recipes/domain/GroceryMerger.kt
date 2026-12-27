package com.vayunmathur.recipes.domain

import kotlin.math.abs

/**
 * Pure aggregator that scales ingredients across planned meals and merges duplicate items
 * sharing the same ingredient name and canonical unit (e.g. `"2 cups flour" + "1 cup flour" ->
 * "3 cups flour"`), while keeping distinct units (e.g. `"1 cup flour"` and `"200 g flour"`)
 * separate and readable.
 */
object GroceryMerger {
    private val UNICODE_FRACTIONS =
        mapOf(
            '\u00BC' to "1/4",
            '\u00BD' to "1/2",
            '\u00BE' to "3/4",
            '\u2153' to "1/3",
            '\u2154' to "2/3",
            '\u215B' to "1/8",
            '\u215C' to "3/8",
            '\u215D' to "5/8",
            '\u215E' to "7/8",
        )

    private const val NUMBER_TOKEN = """(?:\d+\s+\d+/\d+|\d+/\d+|\d+(?:\.\d+)?)"""
    private val LEADING_SCALAR_REGEX = Regex("""^\s*($NUMBER_TOKEN)\s+(.+)$""")
    private val RANGE_PREFIX_REGEX =
        Regex(
            """^\s*$NUMBER_TOKEN\s*(?:[-–—]|to)\s*$NUMBER_TOKEN(?:\s|$)""",
            RegexOption.IGNORE_CASE,
        )
    private val WHITESPACE_REGEX = Regex("""\s+""")

    private data class UnitSpec(
        val canonical: String,
        val singular: String,
        val plural: String,
    )

    private val UNIT_SPECS: List<UnitSpec> =
        listOf(
            UnitSpec("tsp", "tsp", "tsp"),
            UnitSpec("tbsp", "tbsp", "tbsp"),
            UnitSpec("cup", "cup", "cups"),
            UnitSpec("oz", "oz", "oz"),
            UnitSpec("lb", "lb", "lb"),
            UnitSpec("g", "g", "g"),
            UnitSpec("kg", "kg", "kg"),
            UnitSpec("ml", "ml", "ml"),
            UnitSpec("l", "l", "l"),
            UnitSpec("clove", "clove", "cloves"),
            UnitSpec("can", "can", "cans"),
            UnitSpec("slice", "slice", "slices"),
            UnitSpec("stalk", "stalk", "stalks"),
            UnitSpec("sprig", "sprig", "sprigs"),
            UnitSpec("bunch", "bunch", "bunches"),
            UnitSpec("pinch", "pinch", "pinches"),
            UnitSpec("dash", "dash", "dashes"),
            UnitSpec("head", "head", "heads"),
            UnitSpec("pack", "pack", "packs"),
            UnitSpec("dozen", "dozen", "dozen"),
        )

    private val UNIT_ALIASES: Map<String, UnitSpec> =
        buildMap {
            val byCanonical = UNIT_SPECS.associateBy { it.canonical }
            for (spec in UNIT_SPECS) {
                put(spec.canonical, spec)
                put(spec.singular, spec)
                put(spec.plural, spec)
            }
            put("teaspoon", byCanonical.getValue("tsp"))
            put("teaspoons", byCanonical.getValue("tsp"))
            put("tablespoon", byCanonical.getValue("tbsp"))
            put("tablespoons", byCanonical.getValue("tbsp"))
            put("ounce", byCanonical.getValue("oz"))
            put("ounces", byCanonical.getValue("oz"))
            put("lbs", byCanonical.getValue("lb"))
            put("pound", byCanonical.getValue("lb"))
            put("pounds", byCanonical.getValue("lb"))
            put("gram", byCanonical.getValue("g"))
            put("grams", byCanonical.getValue("g"))
            put("kilogram", byCanonical.getValue("kg"))
            put("kilograms", byCanonical.getValue("kg"))
            put("milliliter", byCanonical.getValue("ml"))
            put("milliliters", byCanonical.getValue("ml"))
            put("millilitre", byCanonical.getValue("ml"))
            put("millilitres", byCanonical.getValue("ml"))
            put("liter", byCanonical.getValue("l"))
            put("liters", byCanonical.getValue("l"))
            put("litre", byCanonical.getValue("l"))
            put("litres", byCanonical.getValue("l"))
            put("package", byCanonical.getValue("pack"))
            put("packages", byCanonical.getValue("pack"))
        }

    private data class MergeKey(
        val normalizedName: String,
        val canonicalUnit: String,
    )

    private data class Accumulator(
        var quantity: Double?,
        val unitSpec: UnitSpec?,
        val displayName: String,
        var pluralDisplayName: String?,
    )

    /** Scales and merges all ingredients across [meals] into a clean, deduplicated grocery list. */
    fun mergePlannedMeals(meals: List<PlannedMeal>): List<String> {
        val pairs =
            meals.mapNotNull { meal ->
                val recipe = meal.recipe ?: return@mapNotNull null
                recipe to MealPlanMath.sanitizeMultiplier(meal.servingsMultiplier)
            }
        return mergeRecipeIngredients(pairs)
    }

    /** Scales each `(recipe, servingsMultiplier)` pair and merges duplicate ingredient lines. */
    fun mergeRecipeIngredients(items: List<Pair<RecipeItem, Double>>): List<String> {
        val scaledLines =
            buildList {
                for ((recipe, multiplier) in items) {
                    addAll(IngredientScaler.scaleIngredients(recipe.ingredients, multiplier))
                }
            }
        return mergeLines(scaledLines)
    }

    /** Merges raw ingredient [lines] combining identical `(ingredient, unit)` pairs in first-seen order. */
    fun mergeLines(lines: List<String>): List<String> {
        val buckets = LinkedHashMap<MergeKey, Accumulator>()
        for (rawLine in lines) {
            val cleaned = collapseWhitespace(rawLine)
            if (cleaned.isEmpty()) continue
            val parsed = parseLine(cleaned)
            val existing = buckets[parsed.key]
            if (existing == null) {
                buckets[parsed.key] =
                    Accumulator(
                        quantity = parsed.quantity,
                        unitSpec = parsed.unitSpec,
                        displayName = parsed.displayName,
                        pluralDisplayName = parsed.pluralHint,
                    )
            } else {
                val prevQty = existing.quantity
                val addQty = parsed.quantity
                if (prevQty != null && addQty != null) {
                    existing.quantity = prevQty + addQty
                    if (existing.pluralDisplayName == null && parsed.pluralHint != null) {
                        existing.pluralDisplayName = parsed.pluralHint
                    }
                }
            }
        }
        return buckets.values.map(::formatBucket)
    }

    private data class ParsedIngredient(
        val key: MergeKey,
        val quantity: Double?,
        val unitSpec: UnitSpec?,
        val displayName: String,
        val pluralHint: String?,
    )

    private fun parseLine(cleaned: String): ParsedIngredient {
        val expanded = expandUnicodeFractions(cleaned)
        val match =
            if (RANGE_PREFIX_REGEX.containsMatchIn(expanded)) {
                null
            } else {
                LEADING_SCALAR_REGEX.matchEntire(expanded)
            }
        val validQty =
            match
                ?.let { IngredientScaler.parseNumber(it.groupValues[1]) }
                ?.takeIf { it.isFinite() && it > 0.0 }
        val rest = match?.let { it.groupValues[2].trim() }.orEmpty()
        if (validQty == null || rest.isEmpty()) {
            return unquantified(cleaned)
        }

        val parts = rest.split(WHITESPACE_REGEX, limit = 2)
        val maybeUnit = UNIT_ALIASES[parts[0].trimEnd('.').lowercase()]
        return if (maybeUnit != null && parts.size == 2 && parts[1].isNotBlank()) {
            val name = parts[1].trim()
            ParsedIngredient(
                key = MergeKey(normalizeIngredientName(name, stripPlural = false), maybeUnit.canonical),
                quantity = validQty,
                unitSpec = maybeUnit,
                displayName = name,
                pluralHint = null,
            )
        } else {
            val normalizedCountKey = normalizeIngredientName(rest, stripPlural = true)
            val pluralHint = rest.takeIf { it.lowercase().endsWith("s") && !it.lowercase().endsWith("ss") }
            ParsedIngredient(
                key = MergeKey(normalizedCountKey, ""),
                quantity = validQty,
                unitSpec = null,
                displayName = rest,
                pluralHint = pluralHint,
            )
        }
    }

    private fun unquantified(cleaned: String): ParsedIngredient =
        ParsedIngredient(
            key = MergeKey(cleaned.lowercase(), UNQUANTIFIED_UNIT),
            quantity = null,
            unitSpec = null,
            displayName = cleaned,
            pluralHint = null,
        )

    private fun formatBucket(acc: Accumulator): String {
        val qty = acc.quantity ?: return acc.displayName
        val qtyText = IngredientScaler.formatQuantity(qty)
        val isPlural = qty > 1.0 + PLURAL_EPSILON && abs(qty - 1.0) > PLURAL_EPSILON
        val unit = acc.unitSpec
        if (unit != null) {
            val unitLabel = if (isPlural) unit.plural else unit.singular
            return "$qtyText $unitLabel ${acc.displayName}"
        }
        val pluralName = acc.pluralDisplayName
        val itemName = if (isPlural && pluralName != null) pluralName else acc.displayName
        return "$qtyText $itemName"
    }

    private fun normalizeIngredientName(
        name: String,
        stripPlural: Boolean,
    ): String {
        val lowered = collapseWhitespace(name).lowercase()
        if (!stripPlural) return lowered
        // Only singularize simple trailing 's' on single-word or leading-word items without prep commas
        val commaIdx = lowered.indexOf(',')
        val head = if (commaIdx >= 0) lowered.substring(0, commaIdx).trim() else lowered
        val tail = if (commaIdx >= 0) lowered.substring(commaIdx) else ""
        val singularHead =
            when {
                head.length > 4 && head.endsWith("ies") -> head.dropLast(3) + "y"
                head.length > 3 && head.endsWith("oes") -> head.dropLast(2)
                head.length > 3 && head.endsWith("s") && !head.endsWith("ss") && !head.endsWith("us") ->
                    head.dropLast(1)
                else -> head
            }
        return singularHead + tail
    }

    private fun collapseWhitespace(raw: String): String = raw.trim().replace(WHITESPACE_REGEX, " ")

    private fun expandUnicodeFractions(input: String): String {
        val sb = StringBuilder(input.length + 4)
        for (i in input.indices) {
            val ch = input[i]
            val replacement = UNICODE_FRACTIONS[ch]
            if (replacement != null) {
                if (i > 0 && input[i - 1].isDigit()) sb.append(' ')
                sb.append(replacement)
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private const val UNQUANTIFIED_UNIT = "__raw__"
    private const val PLURAL_EPSILON = 1e-6
}
