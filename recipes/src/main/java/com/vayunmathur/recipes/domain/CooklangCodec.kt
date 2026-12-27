package com.vayunmathur.recipes.domain

/**
 * Pure Cooklang (`.cook`) parser and serializer.
 *
 * Supports:
 * - YAML frontmatter (`---\ntitle: ...\n---`) and legacy `>> key: value` metadata directives
 * - Ingredients: `@ingredient{qty%unit}`, `@multi word{qty%unit}`, `@salt{}`, `@salt`
 * - Cookware: `#skillet{}`, `#large pot{}`, `#bowl`
 * - Timers: `~{25%minutes}`, `~bake{15%min}`
 * - Line (`-- ...`) and block (`[- ... -]`) comments
 */
object CooklangCodec {
    private val BLOCK_COMMENT_REGEX = Regex("""\[-[\s\S]*?-\]""")
    private val LINE_COMMENT_REGEX = Regex("""(?m)--[^\n]*$""")
    private val METADATA_LINE_REGEX = Regex("""^>>\s*([^:]+?)\s*:\s*(.*)$""")
    private val INGREDIENT_BRACED_REGEX = Regex("""@([^@#~\n\{\}]+?)\{([^\{\}\n]*)\}""")
    private val INGREDIENT_BARE_REGEX = Regex("""@([^\s@#~\{\}\.,;:!?()]+)""")
    private val COOKWARE_BRACED_REGEX = Regex("""#([^@#~\n\{\}]+?)\{([^\{\}\n]*)\}""")
    private val COOKWARE_BARE_REGEX = Regex("""#([^\s@#~\{\}\.,;:!?()]+)""")
    private val TIMER_REGEX = Regex("""~([^@#~\n\{\}]*?)\{([^\{\}\n]+)\}""")
    private val NUMBER_EXTRACT_REGEX = Regex("""\d+(?:\.\d+)?""")
    private val STEP_TIMER_REGEX =
        Regex(
            """(?i)\b(\d+(?:\.\d+)?)\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?)\b""",
        )

    /** Parses Cooklang source text into a [RecipeItem], or `null` if blank/unusable. */
    fun parse(
        text: String,
        fallbackTitle: String = "Imported Recipe",
    ): RecipeItem? {
        if (text.isBlank()) return null
        val (metadata, rawBodyLines) = extractMetadataAndBody(text)
        val cleanedBodyLines = stripComments(rawBodyLines.joinToString("\n")).split('\n')
        val ingredients = mutableListOf<String>()
        val cookware = mutableListOf<String>()
        val steps = parseSteps(cleanedBodyLines, ingredients, cookware)
        val title = metadata["title"]?.takeIf { it.isNotBlank() } ?: fallbackTitle.trim().ifEmpty { "Imported Recipe" }
        if (ingredients.isEmpty() && steps.isEmpty() && metadata["title"].isNullOrBlank()) return null

        val prep = IsoDurationParser.parseToMinutes(metadata["prep time"] ?: metadata["prep_time"])
        val cook = IsoDurationParser.parseToMinutes(metadata["cook time"] ?: metadata["cook_time"])
        val total =
            IsoDurationParser.parseToMinutes(
                metadata["time required"] ?: metadata["total time"] ?: metadata["total_time"],
            )
        val servings = parseServings(metadata["servings"] ?: metadata["yield"])
        val tags = parseTags(metadata["tags"], cookware)

        return RecipeItem(
            key = RecipeItem.userKey(0L),
            sourceKind = RecipeSourceKind.USER,
            rawId = 0L,
            title = title,
            description = metadata["description"].orEmpty(),
            source = metadata["source"] ?: metadata["author"].orEmpty(),
            cuisine = metadata["cuisine"].orEmpty(),
            category = metadata["course"] ?: metadata["category"].orEmpty(),
            tags = tags,
            prepMinutes = prep,
            cookMinutes = cook,
            totalMinutes = if (total > 0) total else prep + cook,
            servings = servings,
            ingredients = ingredients.distinct(),
            steps = steps,
            nutrition = parseNutrition(metadata),
        )
    }

    /** Serializes a [RecipeItem] into portable Cooklang (`.cook`) format with YAML frontmatter. */
    fun serialize(recipe: RecipeItem): String =
        buildString {
            appendLine("---")
            appendLine("title: ${yamlEscape(recipe.title)}")
            if (recipe.description.isNotBlank()) appendLine("description: ${yamlEscape(recipe.description)}")
            if (recipe.source.isNotBlank()) appendLine("source: ${yamlEscape(recipe.source)}")
            if (recipe.cuisine.isNotBlank()) appendLine("cuisine: ${yamlEscape(recipe.cuisine)}")
            if (recipe.category.isNotBlank()) appendLine("course: ${yamlEscape(recipe.category)}")
            if (recipe.tags.isNotEmpty()) appendLine("tags: ${recipe.tags.joinToString(", ")}")
            if (recipe.prepMinutes > 0) appendLine("prep time: ${recipe.prepMinutes} minutes")
            if (recipe.cookMinutes > 0) appendLine("cook time: ${recipe.cookMinutes} minutes")
            if (recipe.effectiveTotalMinutes > 0) appendLine("time required: ${recipe.effectiveTotalMinutes} minutes")
            appendLine("servings: ${IngredientScaler.formatQuantity(recipe.servings)}")
            appendNutritionHeader(recipe.nutrition)
            appendLine("---")
            appendLine()

            if (recipe.ingredients.isNotEmpty()) {
                val inlineIngredients = recipe.ingredients.joinToString(", ") { formatCooklangIngredient(it) }
                appendLine("Prepare $inlineIngredients.")
                appendLine()
            }

            for (step in recipe.steps) {
                val trimmed = step.trim()
                if (trimmed.isNotEmpty()) {
                    appendLine(annotateStepTimers(trimmed))
                    appendLine()
                }
            }
        }.trimEnd() + "\n"

    private fun StringBuilder.appendNutritionHeader(n: RecipeNutrition) {
        n.caloriesKcal?.let { appendLine("calories: ${it.toInt()} kcal") }
        n.proteinGrams?.let { appendLine("protein: ${trimDecimal(it)} g") }
        n.carbsGrams?.let { appendLine("carbs: ${trimDecimal(it)} g") }
        n.fatGrams?.let { appendLine("fat: ${trimDecimal(it)} g") }
        n.fiberGrams?.let { appendLine("fiber: ${trimDecimal(it)} g") }
        n.sugarGrams?.let { appendLine("sugar: ${trimDecimal(it)} g") }
        n.sodiumMg?.let { appendLine("sodium: ${it.toInt()} mg") }
    }

    private fun stripComments(input: String): String {
        val noBlock = BLOCK_COMMENT_REGEX.replace(input, "")
        return LINE_COMMENT_REGEX.replace(noBlock, "")
    }

    private fun extractMetadataAndBody(text: String): Pair<Map<String, String>, List<String>> {
        val meta = linkedMapOf<String, String>()
        val lines = text.replace("\r\n", "\n").split('\n')
        var startIdx = 0

        if (lines.firstOrNull()?.trim() == "---") {
            val endIdx = lines.drop(1).indexOfFirst { it.trim() == "---" }
            if (endIdx >= 0) {
                for (i in 1..endIdx) {
                    parseYamlMetaLine(lines[i], meta)
                }
                startIdx = endIdx + 2
            }
        }

        val bodyLines = mutableListOf<String>()
        for (i in startIdx until lines.size) {
            val line = lines[i]
            val directive = METADATA_LINE_REGEX.matchEntire(line.trim())
            if (directive != null) {
                meta[directive.groupValues[1].trim().lowercase()] = directive.groupValues[2].trim()
            } else {
                bodyLines += line
            }
        }
        return meta to bodyLines
    }

    private fun parseYamlMetaLine(
        line: String,
        out: MutableMap<String, String>,
    ) {
        val colon = line.indexOf(':')
        if (colon <= 0) return
        val key = line.substring(0, colon).trim().lowercase()
        val value =
            line
                .substring(colon + 1)
                .trim()
                .removeSurrounding("\"")
                .removeSurrounding("'")
        if (key.isNotEmpty() && value.isNotEmpty()) {
            out[key] = value
        }
    }

    private fun parseSteps(
        bodyLines: List<String>,
        ingredients: MutableList<String>,
        cookware: MutableList<String>,
    ): List<String> {
        val paragraphs = splitParagraphs(bodyLines)
        return paragraphs.mapNotNull { raw ->
            val rendered = renderStepLine(raw, ingredients, cookware).trim()
            rendered.takeIf { it.isNotEmpty() }
        }
    }

    private fun splitParagraphs(lines: List<String>): List<String> {
        val paragraphs = mutableListOf<String>()
        val current = StringBuilder()
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                if (current.isNotEmpty()) {
                    paragraphs += current.toString().trim()
                    current.clear()
                }
            } else {
                if (current.isNotEmpty()) current.append(' ')
                current.append(trimmed)
            }
        }
        if (current.isNotEmpty()) paragraphs += current.toString().trim()
        return paragraphs
    }

    private fun renderStepLine(
        raw: String,
        ingredients: MutableList<String>,
        cookware: MutableList<String>,
    ): String {
        var text =
            INGREDIENT_BRACED_REGEX.replace(raw) { match ->
                val name = match.groupValues[1].trim()
                val qtyUnit = match.groupValues[2].trim()
                ingredients += formatExtractedIngredient(name, qtyUnit)
                name
            }
        text =
            INGREDIENT_BARE_REGEX.replace(text) { match ->
                val name = match.groupValues[1].trim()
                ingredients += name
                name
            }
        text =
            COOKWARE_BRACED_REGEX.replace(text) { match ->
                val name = match.groupValues[1].trim()
                cookware += name
                name
            }
        text =
            COOKWARE_BARE_REGEX.replace(text) { match ->
                val name = match.groupValues[1].trim()
                cookware += name
                name
            }
        text =
            TIMER_REGEX.replace(text) { match ->
                val timerSpec = match.groupValues[2].trim()
                val parts = timerSpec.split('%', limit = 2)
                val qty = parts[0].trim()
                val unit = parts.getOrNull(1)?.trim().orEmpty()
                if (unit.isNotEmpty()) "$qty $unit" else qty
            }
        return text
    }

    private fun formatExtractedIngredient(
        name: String,
        qtyUnit: String,
    ): String {
        if (qtyUnit.isEmpty()) return name
        val parts = qtyUnit.split('%', limit = 2)
        val qty = parts[0].trim()
        val unit = parts.getOrNull(1)?.trim().orEmpty()
        return listOf(qty, unit, name).filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun formatCooklangIngredient(line: String): String {
        val split = IngredientScaler.splitLeadingQuantity(line) ?: return "@${line.trim()}{}"
        val (qty, unit, name) = split
        if (name.isEmpty()) return "@${line.trim()}{}"
        val spec = if (unit.isNotEmpty()) "$qty%$unit" else qty
        return "@$name{$spec}"
    }

    private fun annotateStepTimers(step: String): String =
        STEP_TIMER_REGEX.replace(step) { match ->
            "~{${match.groupValues[1]}%${match.groupValues[2]}}"
        }

    private fun parseServings(raw: String?): Double {
        if (raw.isNullOrBlank()) return 1.0
        val found = NUMBER_EXTRACT_REGEX.find(raw)?.value?.toDoubleOrNull() ?: return 1.0
        return if (found > 0.0) found else 1.0
    }

    private fun parseTags(
        rawTags: String?,
        cookware: List<String>,
    ): List<String> {
        val parsed =
            rawTags
                ?.removeSurrounding("[", "]")
                ?.split(',')
                ?.map { it.trim().lowercase() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
        if (parsed.isNotEmpty()) return parsed.distinct()
        return cookware.map { it.lowercase() }.distinct().take(4)
    }

    private fun parseNutrition(meta: Map<String, String>): RecipeNutrition =
        RecipeNutrition(
            caloriesKcal = extractDouble(meta["calories"] ?: meta["calories_kcal"]),
            proteinGrams = extractDouble(meta["protein"] ?: meta["protein_g"]),
            carbsGrams = extractDouble(meta["carbs"] ?: meta["carbohydrates"] ?: meta["carbs_g"]),
            fatGrams = extractDouble(meta["fat"] ?: meta["fat_g"]),
            fiberGrams = extractDouble(meta["fiber"] ?: meta["fiber_g"]),
            sugarGrams = extractDouble(meta["sugar"] ?: meta["sugar_g"]),
            sodiumMg = extractDouble(meta["sodium"] ?: meta["sodium_mg"]),
        )

    private fun extractDouble(raw: String?): Double? =
        raw?.let { NUMBER_EXTRACT_REGEX.find(it)?.value?.toDoubleOrNull() }

    private fun yamlEscape(value: String): String {
        val clean = value.replace("\n", " ").trim()
        return if (':' in clean || '#' in clean || clean.startsWith("\"")) {
            "\"${clean.replace("\"", "\\\"")}\""
        } else {
            clean
        }
    }

    private fun trimDecimal(value: Double): String {
        val rounded = kotlin.math.round(value * 10.0) / 10.0
        return rounded.toString().trimEnd('0').trimEnd('.')
    }
}
