package com.vayunmathur.recipes.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Origin of a [RecipeItem] in the unified catalog. */
enum class RecipeSourceKind {
    /** Built-in curated starter catalog bundled in code. */
    STARTER,

    /** Read-only offline `.marecipes` SQLite + FTS5 archive. */
    ARCHIVE,

    /** User-created or imported recipe persisted in Room 3. */
    USER,
}

/** Browse filter chips shown on the recipe list screen. */
enum class RecipeFilter {
    ALL,
    FAVORITES,
    MY_RECIPES,
    QUICK,
    HIGH_PROTEIN,
    VEGETARIAN,
}

/** Portable export formats supported by MA Recipes. */
enum class RecipeExportFormat(
    val extension: String,
    val mimeType: String,
) {
    COOKLANG("cook", "text/plain"),
    JSON_LD("jsonld", "application/ld+json"),
    PAPRIKA_SINGLE("paprikarecipe", "application/gzip"),
    PAPRIKA_ARCHIVE("paprikarecipes", "application/zip"),
}

/** Per-serving nutrition macros for a recipe (null fields mean unavailable). */
@Serializable
data class RecipeNutrition(
    val caloriesKcal: Double? = null,
    val proteinGrams: Double? = null,
    val carbsGrams: Double? = null,
    val fatGrams: Double? = null,
    val fiberGrams: Double? = null,
    val sugarGrams: Double? = null,
    val sodiumMg: Double? = null,
) {
    /** True when at least one macro or calorie field is populated. */
    val hasAnyValue: Boolean
        get() =
            caloriesKcal != null ||
                proteinGrams != null ||
                carbsGrams != null ||
                fatGrams != null ||
                fiberGrams != null ||
                sugarGrams != null ||
                sodiumMg != null

    /** Returns a copy with every populated value multiplied by [factor]. */
    fun scaledBy(factor: Double): RecipeNutrition {
        if (!factor.isFinite() || factor <= 0.0) return this
        return RecipeNutrition(
            caloriesKcal = caloriesKcal?.let { it * factor },
            proteinGrams = proteinGrams?.let { it * factor },
            carbsGrams = carbsGrams?.let { it * factor },
            fatGrams = fatGrams?.let { it * factor },
            fiberGrams = fiberGrams?.let { it * factor },
            sugarGrams = sugarGrams?.let { it * factor },
            sodiumMg = sodiumMg?.let { it * factor },
        )
    }
}

/** Unified immutable recipe view across starter, archive, and user Room stores. */
data class RecipeItem(
    val key: String,
    val sourceKind: RecipeSourceKind,
    val rawId: Long,
    val title: String,
    val description: String = "",
    val source: String = "",
    val cuisine: String = "",
    val category: String = "",
    val tags: List<String> = emptyList(),
    val prepMinutes: Int = 0,
    val cookMinutes: Int = 0,
    val totalMinutes: Int = 0,
    val servings: Double = 1.0,
    val ingredients: List<String> = emptyList(),
    val steps: List<String> = emptyList(),
    val nutrition: RecipeNutrition = RecipeNutrition(),
    val catalogRating: Double? = null,
    val reviewCount: Int = 0,
    val isFavorite: Boolean = false,
    val userRating: Int? = null,
    val userNotes: String = "",
) {
    /** Effective total time: uses explicit [totalMinutes], falling back to prep + cook. */
    val effectiveTotalMinutes: Int
        get() = if (totalMinutes > 0) totalMinutes else prepMinutes + cookMinutes

    /** True if this recipe can be edited or deleted by the user. */
    val isEditable: Boolean
        get() = sourceKind == RecipeSourceKind.USER

    /** True if total time is known and at most 30 minutes. */
    val isQuick: Boolean
        get() = effectiveTotalMinutes in 1..QUICK_MAX_MINUTES

    /** True if per-serving protein is at least 25 g. */
    val isHighProtein: Boolean
        get() = (nutrition.proteinGrams ?: 0.0) >= HIGH_PROTEIN_MIN_GRAMS

    /** True if tags or category classify this recipe as vegetarian or vegan. */
    val isVegetarian: Boolean
        get() =
            tags.any { it.equals("vegetarian", ignoreCase = true) || it.equals("vegan", ignoreCase = true) } ||
                category.equals("vegetarian", ignoreCase = true) ||
                category.equals("vegan", ignoreCase = true)

    /** Helpers for building and parsing stable cross-source recipe keys. */
    companion object {
        const val QUICK_MAX_MINUTES = 30
        const val HIGH_PROTEIN_MIN_GRAMS = 25.0

        fun starterKey(id: Long): String = "starter:$id"

        fun archiveKey(id: Long): String = "archive:$id"

        fun userKey(id: Long): String = "user:$id"

        fun parseKey(key: String): Pair<RecipeSourceKind, Long>? {
            val idx = key.indexOf(':')
            if (idx <= 0 || idx == key.lastIndex) return null
            val kind =
                when (key.substring(0, idx)) {
                    "starter" -> RecipeSourceKind.STARTER
                    "archive" -> RecipeSourceKind.ARCHIVE
                    "user" -> RecipeSourceKind.USER
                    else -> return null
                }
            val id = key.substring(idx + 1).toLongOrNull() ?: return null
            return kind to id
        }
    }
}

/**
 * Manifest published at `https://data.maproj.org/recipes/v1/manifest.json` describing the
 * downloadable offline SQLite + FTS5 `.marecipes` archive.
 */
@Serializable
data class ArchiveManifest(
    val version: String,
    val url: String,
    val sha256: String = "",
    @SerialName("size_bytes")
    val sizeBytes: Long = 0L,
    @SerialName("recipe_count")
    val recipeCount: Long = 0L,
    val notes: String = "",
)
