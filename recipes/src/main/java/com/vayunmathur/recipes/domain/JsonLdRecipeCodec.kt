package com.vayunmathur.recipes.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Pure Schema.org Recipe JSON-LD (`.json` / `.jsonld`) parser and serializer.
 *
 * Parses single `Recipe` objects, top-level arrays, and `@graph` bundles, handling
 * `recipeIngredient`, `recipeInstructions` (strings, `HowToStep`, `HowToSection`),
 * `nutrition` (`NutritionInformation`), `prepTime`/`cookTime`/`totalTime` ISO-8601
 * durations, and `aggregateRating`.
 */
object JsonLdRecipeCodec {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            prettyPrint = true
        }

    private val NUMBER_REGEX = Regex("""\d+(?:\.\d+)?""")

    /** Parses all Schema.org `Recipe` objects found in [rawJson]. Never throws on bad JSON. */
    fun parseAll(rawJson: String): List<RecipeItem> {
        if (rawJson.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return emptyList()
        val recipeObjects = mutableListOf<JsonObject>()
        collectRecipeObjects(root, recipeObjects)
        return recipeObjects.mapNotNull { decodeRecipeObject(it) }
    }

    /** Serializes a single [RecipeItem] as pretty-printed Schema.org Recipe JSON-LD. */
    fun serialize(recipe: RecipeItem): String =
        json.encodeToString(JsonObject.serializer(), encodeRecipeObject(recipe)) + "\n"

    private fun collectRecipeObjects(
        element: JsonElement,
        out: MutableList<JsonObject>,
    ) {
        when (element) {
            is JsonArray -> element.forEach { collectRecipeObjects(it, out) }
            is JsonObject -> {
                if (isRecipeType(element["@type"])) {
                    out += element
                }
                element["@graph"]?.let { collectRecipeObjects(it, out) }
            }
            else -> Unit
        }
    }

    private fun isRecipeType(typeEl: JsonElement?): Boolean =
        when (typeEl) {
            is JsonPrimitive -> typeEl.contentOrNull?.endsWith("Recipe", ignoreCase = true) == true
            is JsonArray -> typeEl.any { isRecipeType(it) }
            else -> false
        }

    private fun decodeRecipeObject(obj: JsonObject): RecipeItem? {
        val title = readString(obj["name"])?.takeIf { it.isNotBlank() } ?: return null
        val prep = IsoDurationParser.parseToMinutes(readString(obj["prepTime"]))
        val cook = IsoDurationParser.parseToMinutes(readString(obj["cookTime"]))
        val total = IsoDurationParser.parseToMinutes(readString(obj["totalTime"]))
        val ingredients =
            readStringList(obj["recipeIngredient"])
                .ifEmpty { readStringList(obj["ingredients"]) }
        val steps = decodeInstructions(obj["recipeInstructions"])

        return RecipeItem(
            key = RecipeItem.userKey(0L),
            sourceKind = RecipeSourceKind.USER,
            rawId = 0L,
            title = title,
            description = readString(obj["description"]).orEmpty(),
            source = decodeSource(obj),
            cuisine = readFirstString(obj["recipeCuisine"]).orEmpty(),
            category = readFirstString(obj["recipeCategory"]).orEmpty(),
            tags = decodeKeywords(obj["keywords"]),
            prepMinutes = prep,
            cookMinutes = cook,
            totalMinutes = if (total > 0) total else prep + cook,
            servings = decodeServings(obj["recipeYield"]),
            ingredients = ingredients,
            steps = steps,
            nutrition = decodeNutrition(obj["nutrition"] as? JsonObject),
            catalogRating = decodeRating(obj["aggregateRating"] as? JsonObject),
            reviewCount = decodeReviewCount(obj["aggregateRating"] as? JsonObject),
        )
    }

    private fun encodeRecipeObject(recipe: RecipeItem): JsonObject =
        buildJsonObject {
            put("@context", "https://schema.org")
            put("@type", "Recipe")
            put("name", recipe.title)
            if (recipe.description.isNotBlank()) put("description", recipe.description)
            if (recipe.source.isNotBlank()) {
                put(
                    "author",
                    buildJsonObject {
                        put("@type", "Person")
                        put("name", recipe.source)
                    },
                )
            }
            if (recipe.cuisine.isNotBlank()) put("recipeCuisine", recipe.cuisine)
            if (recipe.category.isNotBlank()) put("recipeCategory", recipe.category)
            if (recipe.tags.isNotEmpty()) put("keywords", recipe.tags.joinToString(", "))
            IsoDurationParser.formatFromMinutes(recipe.prepMinutes)?.let { put("prepTime", it) }
            IsoDurationParser.formatFromMinutes(recipe.cookMinutes)?.let { put("cookTime", it) }
            IsoDurationParser.formatFromMinutes(recipe.effectiveTotalMinutes)?.let { put("totalTime", it) }
            put("recipeYield", "${IngredientScaler.formatQuantity(recipe.servings)} servings")
            put(
                "recipeIngredient",
                buildJsonArray {
                    recipe.ingredients.forEach { add(JsonPrimitive(it)) }
                },
            )
            put(
                "recipeInstructions",
                buildJsonArray {
                    recipe.steps.forEach { step ->
                        add(
                            buildJsonObject {
                                put("@type", "HowToStep")
                                put("text", step)
                            },
                        )
                    }
                },
            )
            if (recipe.nutrition.hasAnyValue) {
                put("nutrition", encodeNutrition(recipe.nutrition))
            }
        }

    private fun encodeNutrition(n: RecipeNutrition): JsonObject =
        buildJsonObject {
            put("@type", "NutritionInformation")
            n.caloriesKcal?.let { put("calories", "${it.toInt()} calories") }
            n.proteinGrams?.let { put("proteinContent", "${trimDecimal(it)} g") }
            n.carbsGrams?.let { put("carbohydrateContent", "${trimDecimal(it)} g") }
            n.fatGrams?.let { put("fatContent", "${trimDecimal(it)} g") }
            n.fiberGrams?.let { put("fiberContent", "${trimDecimal(it)} g") }
            n.sugarGrams?.let { put("sugarContent", "${trimDecimal(it)} g") }
            n.sodiumMg?.let { put("sodiumContent", "${it.toInt()} mg") }
        }

    private fun decodeInstructions(element: JsonElement?): List<String> {
        val out = mutableListOf<String>()
        collectInstructions(element, out)
        return out
    }

    private fun collectInstructions(
        element: JsonElement?,
        out: MutableList<String>,
    ) {
        when (element) {
            is JsonPrimitive -> {
                val raw = element.contentOrNull.orEmpty()
                raw
                    .split('\n')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .forEach { out += it }
            }
            is JsonArray -> element.forEach { collectInstructions(it, out) }
            is JsonObject -> {
                val nested = element["itemListElement"]
                if (nested != null) {
                    collectInstructions(nested, out)
                } else {
                    val text = readString(element["text"]) ?: readString(element["name"])
                    if (!text.isNullOrBlank()) out += text.trim()
                }
            }
            null -> Unit
        }
    }

    private fun decodeNutrition(obj: JsonObject?): RecipeNutrition {
        if (obj == null) return RecipeNutrition()
        return RecipeNutrition(
            caloriesKcal = extractNumber(obj["calories"]),
            proteinGrams = extractNumber(obj["proteinContent"]),
            carbsGrams = extractNumber(obj["carbohydrateContent"]),
            fatGrams = extractNumber(obj["fatContent"]),
            fiberGrams = extractNumber(obj["fiberContent"]),
            sugarGrams = extractNumber(obj["sugarContent"]),
            sodiumMg = extractNumber(obj["sodiumContent"]),
        )
    }

    private fun decodeSource(obj: JsonObject): String {
        val author = obj["author"]
        val authorName =
            when (author) {
                is JsonPrimitive -> author.contentOrNull
                is JsonObject -> readString(author["name"])
                is JsonArray ->
                    author.firstOrNull()?.let { first ->
                        when (first) {
                            is JsonPrimitive -> first.contentOrNull
                            is JsonObject -> readString(first["name"])
                            else -> null
                        }
                    }
                else -> null
            }
        return authorName?.takeIf { it.isNotBlank() }
            ?: readString(obj["url"]).orEmpty()
    }

    private fun decodeKeywords(el: JsonElement?): List<String> =
        when (el) {
            is JsonPrimitive ->
                el.contentOrNull
                    .orEmpty()
                    .split(',')
                    .map { it.trim().lowercase() }
                    .filter { it.isNotEmpty() }
            is JsonArray ->
                el
                    .mapNotNull { readString(it)?.lowercase() }
                    .filter { it.isNotEmpty() }
            else -> emptyList()
        }.distinct()

    private fun decodeServings(el: JsonElement?): Double {
        val raw = readFirstString(el) ?: return 1.0
        val parsed = NUMBER_REGEX.find(raw)?.value?.toDoubleOrNull() ?: return 1.0
        return if (parsed > 0.0) parsed else 1.0
    }

    private fun decodeRating(obj: JsonObject?): Double? = obj?.let { extractNumber(it["ratingValue"]) }

    private fun decodeReviewCount(obj: JsonObject?): Int =
        obj
            ?.let {
                extractNumber(it["ratingCount"]) ?: extractNumber(it["reviewCount"])
            }?.toInt()
            ?.coerceAtLeast(0) ?: 0

    private fun extractNumber(el: JsonElement?): Double? {
        val text = readString(el) ?: return null
        return NUMBER_REGEX.find(text)?.value?.toDoubleOrNull()
    }

    private fun readString(el: JsonElement?): String? = (el as? JsonPrimitive)?.contentOrNull?.trim()

    private fun readFirstString(el: JsonElement?): String? =
        when (el) {
            is JsonPrimitive -> el.contentOrNull?.trim()
            is JsonArray -> el.firstNotNullOfOrNull { readString(it)?.takeIf { s -> s.isNotEmpty() } }
            else -> null
        }

    private fun readStringList(el: JsonElement?): List<String> =
        when (el) {
            is JsonArray -> el.mapNotNull { readString(it)?.takeIf { s -> s.isNotEmpty() } }
            is JsonPrimitive ->
                el.contentOrNull
                    .orEmpty()
                    .split('\n')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            else -> emptyList()
        }

    private fun trimDecimal(value: Double): String {
        val rounded = kotlin.math.round(value * 10.0) / 10.0
        return rounded.toString().trimEnd('0').trimEnd('.')
    }
}
