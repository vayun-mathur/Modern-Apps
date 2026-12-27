package com.vayunmathur.recipes.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.vayunmathur.library.log.Log
import com.vayunmathur.recipes.domain.RecipeFilter
import com.vayunmathur.recipes.domain.RecipeItem
import com.vayunmathur.recipes.domain.RecipeNutrition
import com.vayunmathur.recipes.domain.RecipeSourceKind
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Thread-safe, strictly read-only SQLite + FTS5 reader for the downloaded `.marecipes`
 * offline archive (`recipes.db`).
 *
 * Schema contract (documented verbatim in `recipes/AGENTS.md`):
 * - `recipes(id, title, description, source, cuisine, category, tags, prep_minutes,
 *   cook_minutes, total_minutes, servings, ingredients_json, steps_json, calories_kcal,
 *   protein_g, carbs_g, fat_g, fiber_g, sugar_g, sodium_mg, rating, review_count)`
 * - `recipes_fts(title, ingredients_json, tags, category, content='recipes', content_rowid='id',
 *   tokenize='porter unicode61')`
 */
class ArchiveDatabaseReader(
    private val dbFile: File,
) {
    private val lock = Any()
    private var db: SQLiteDatabase? = null
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    private val listSerializer = ListSerializer(String.serializer())

    /** True when the archive file exists on disk and opens cleanly in read-only mode. */
    fun isAvailable(): Boolean = synchronized(lock) { openIfNeeded() != null }

    /** Closes any cached read-only handle (call before swapping or deleting `recipes.db`). */
    fun close() =
        synchronized(lock) {
            runCatching { db?.close() }
            db = null
        }

    /** Returns total row count in `recipes`, or `0` if unavailable. */
    fun countRecipes(): Long =
        synchronized(lock) {
            val database = openIfNeeded() ?: return 0L
            runCatching {
                database.rawQuery("SELECT COUNT(*) FROM recipes", null).use { c ->
                    if (c.moveToFirst()) c.getLong(0) else 0L
                }
            }.getOrDefault(0L)
        }

    /** Fetches one archive recipe by its primary key [id], or `null` if absent. */
    fun getById(id: Long): RecipeItem? =
        synchronized(lock) {
            val database = openIfNeeded() ?: return null
            runCatching {
                database
                    .rawQuery(
                        "SELECT $SELECT_COLUMNS FROM recipes WHERE id = ? LIMIT 1",
                        arrayOf(id.toString()),
                    ).use { cursor ->
                        if (cursor.moveToFirst()) readRow(cursor) else null
                    }
            }.getOrNull()
        }

    /**
     * Searches the read-only archive using FTS5 (`recipes_fts`) when [query] is non-blank,
     * falling back to case-insensitive `LIKE` matching if the SQLite runtime lacks FTS5.
     */
    fun search(
        query: String,
        filter: RecipeFilter,
        limit: Int = DEFAULT_LIMIT,
        offset: Int = 0,
    ): List<RecipeItem> =
        synchronized(lock) {
            val database = openIfNeeded() ?: return emptyList()
            val ftsQuery = buildFtsQuery(query)
            val filterClause = filterWhereClause(filter)
            val boundedLimit = limit.coerceIn(1, MAX_LIMIT)
            val boundedOffset = offset.coerceAtLeast(0)

            if (ftsQuery == null) {
                return queryBrowse(database, filterClause, boundedLimit, boundedOffset)
            }
            return try {
                queryFts5(database, ftsQuery, filterClause, boundedLimit, boundedOffset)
            } catch (err: SQLiteException) {
                Log.debug(TAG, "FTS5 unavailable, falling back to LIKE search", err)
                queryLikeFallback(database, query, filterClause, boundedLimit, boundedOffset)
            }
        }

    private fun queryFts5(
        database: SQLiteDatabase,
        ftsQuery: String,
        filterClause: String,
        limit: Int,
        offset: Int,
    ): List<RecipeItem> {
        val sql =
            buildString {
                append("SELECT $SELECT_PREFIXED_COLUMNS FROM recipes r ")
                append("INNER JOIN recipes_fts f ON r.id = f.rowid ")
                append("WHERE recipes_fts MATCH ?")
                if (filterClause.isNotEmpty()) append(" AND $filterClause")
                append(" ORDER BY bm25(recipes_fts), COALESCE(r.rating, 0.0) DESC")
                append(" LIMIT ? OFFSET ?")
            }
        return queryRows(database, sql, arrayOf(ftsQuery, limit.toString(), offset.toString()))
    }

    private fun queryLikeFallback(
        database: SQLiteDatabase,
        rawQuery: String,
        filterClause: String,
        limit: Int,
        offset: Int,
    ): List<RecipeItem> {
        val tokens = extractQueryTokens(rawQuery)
        if (tokens.isEmpty()) return queryBrowse(database, filterClause, limit, offset)
        val tokenClauses =
            tokens.joinToString(" AND ") {
                "(LOWER(r.title) LIKE ? OR LOWER(r.ingredients_json) LIKE ? OR LOWER(r.tags) LIKE ?)"
            }
        val sql =
            buildString {
                append("SELECT $SELECT_PREFIXED_COLUMNS FROM recipes r WHERE ")
                append(tokenClauses)
                if (filterClause.isNotEmpty()) append(" AND $filterClause")
                append(" ORDER BY COALESCE(r.rating, 0.0) DESC, r.review_count DESC")
                append(" LIMIT ? OFFSET ?")
            }
        val args =
            buildList {
                for (token in tokens) {
                    val pattern = "%$token%"
                    add(pattern)
                    add(pattern)
                    add(pattern)
                }
                add(limit.toString())
                add(offset.toString())
            }.toTypedArray()
        return runCatching { queryRows(database, sql, args) }.getOrDefault(emptyList())
    }

    private fun queryBrowse(
        database: SQLiteDatabase,
        filterClause: String,
        limit: Int,
        offset: Int,
    ): List<RecipeItem> {
        val sql =
            buildString {
                append("SELECT $SELECT_PREFIXED_COLUMNS FROM recipes r")
                if (filterClause.isNotEmpty()) append(" WHERE $filterClause")
                append(" ORDER BY COALESCE(r.rating, 0.0) DESC, r.review_count DESC, r.id ASC")
                append(" LIMIT ? OFFSET ?")
            }
        return runCatching {
            queryRows(database, sql, arrayOf(limit.toString(), offset.toString()))
        }.getOrDefault(emptyList())
    }

    private fun queryRows(
        database: SQLiteDatabase,
        sql: String,
        args: Array<String>,
    ): List<RecipeItem> {
        val items = mutableListOf<RecipeItem>()
        database.rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) {
                items += readRow(cursor)
            }
        }
        return items
    }

    private fun openIfNeeded(): SQLiteDatabase? {
        val current = db
        if (current != null && current.isOpen) return current
        if (!dbFile.isFile || dbFile.length() < MIN_SQLITE_BYTES) return null
        return runCatching {
            SQLiteDatabase
                .openDatabase(
                    dbFile.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READONLY,
                ).also { opened ->
                    db = opened
                }
        }.onFailure { err ->
            Log.error(TAG, "Failed to open archive DB read-only", err)
        }.getOrNull()
    }

    private fun readRow(c: Cursor): RecipeItem {
        val id = c.getLong(COL_ID)
        val tagsRaw = c.getString(COL_TAGS).orEmpty()
        val tags =
            tagsRaw
                .split(',')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
        return RecipeItem(
            key = RecipeItem.archiveKey(id),
            sourceKind = RecipeSourceKind.ARCHIVE,
            rawId = id,
            title = c.getString(COL_TITLE).orEmpty(),
            description = c.getString(COL_DESCRIPTION).orEmpty(),
            source = c.getString(COL_SOURCE).orEmpty(),
            cuisine = c.getString(COL_CUISINE).orEmpty(),
            category = c.getString(COL_CATEGORY).orEmpty(),
            tags = tags,
            prepMinutes = c.getInt(COL_PREP_MIN),
            cookMinutes = c.getInt(COL_COOK_MIN),
            totalMinutes = c.getInt(COL_TOTAL_MIN),
            servings = c.getDouble(COL_SERVINGS).takeIf { it.isFinite() && it > 0.0 } ?: 1.0,
            ingredients = decodeJsonList(c.getString(COL_INGREDIENTS)),
            steps = decodeJsonList(c.getString(COL_STEPS)),
            nutrition =
                RecipeNutrition(
                    caloriesKcal = c.nullableDouble(COL_CALORIES),
                    proteinGrams = c.nullableDouble(COL_PROTEIN),
                    carbsGrams = c.nullableDouble(COL_CARBS),
                    fatGrams = c.nullableDouble(COL_FAT),
                    fiberGrams = c.nullableDouble(COL_FIBER),
                    sugarGrams = c.nullableDouble(COL_SUGAR),
                    sodiumMg = c.nullableDouble(COL_SODIUM),
                ),
            catalogRating = c.nullableDouble(COL_RATING),
            reviewCount = c.getInt(COL_REVIEWS),
        )
    }

    private fun decodeJsonList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString(listSerializer, raw) }.getOrDefault(emptyList())
    }

    private fun Cursor.nullableDouble(columnIndex: Int): Double? =
        if (isNull(columnIndex)) null else getDouble(columnIndex).takeIf { it.isFinite() }

    private fun filterWhereClause(filter: RecipeFilter): String =
        when (filter) {
            RecipeFilter.QUICK -> "r.total_minutes > 0 AND r.total_minutes <= ${RecipeItem.QUICK_MAX_MINUTES}"
            RecipeFilter.HIGH_PROTEIN -> "r.protein_g >= ${RecipeItem.HIGH_PROTEIN_MIN_GRAMS}"
            RecipeFilter.VEGETARIAN ->
                "(LOWER(r.tags) LIKE '%vegetarian%' OR LOWER(r.tags) LIKE '%vegan%' " +
                    "OR LOWER(r.category) LIKE '%vegetarian%' OR LOWER(r.category) LIKE '%vegan%')"
            RecipeFilter.ALL, RecipeFilter.FAVORITES, RecipeFilter.MY_RECIPES -> ""
        }

    /** Schema validation and query sanitisation helpers. */
    companion object {
        private const val TAG = "ArchiveDatabaseReader"
        private const val DEFAULT_LIMIT = 80
        private const val MAX_LIMIT = 200
        private const val MAX_QUERY_TOKENS = 8
        private const val MIN_SQLITE_BYTES = 100L
        private val TOKEN_REGEX = Regex("""[\p{L}\p{N}]+""")

        private const val COL_ID = 0
        private const val COL_TITLE = 1
        private const val COL_DESCRIPTION = 2
        private const val COL_SOURCE = 3
        private const val COL_CUISINE = 4
        private const val COL_CATEGORY = 5
        private const val COL_TAGS = 6
        private const val COL_PREP_MIN = 7
        private const val COL_COOK_MIN = 8
        private const val COL_TOTAL_MIN = 9
        private const val COL_SERVINGS = 10
        private const val COL_INGREDIENTS = 11
        private const val COL_STEPS = 12
        private const val COL_CALORIES = 13
        private const val COL_PROTEIN = 14
        private const val COL_CARBS = 15
        private const val COL_FAT = 16
        private const val COL_FIBER = 17
        private const val COL_SUGAR = 18
        private const val COL_SODIUM = 19
        private const val COL_RATING = 20
        private const val COL_REVIEWS = 21

        private const val SELECT_COLUMNS =
            "id, title, description, source, cuisine, category, tags, prep_minutes, cook_minutes, " +
                "total_minutes, servings, ingredients_json, steps_json, calories_kcal, protein_g, " +
                "carbs_g, fat_g, fiber_g, sugar_g, sodium_mg, rating, review_count"

        private const val SELECT_PREFIXED_COLUMNS =
            "r.id, r.title, r.description, r.source, r.cuisine, r.category, r.tags, r.prep_minutes, " +
                "r.cook_minutes, r.total_minutes, r.servings, r.ingredients_json, r.steps_json, " +
                "r.calories_kcal, r.protein_g, r.carbs_g, r.fat_g, r.fiber_g, r.sugar_g, " +
                "r.sodium_mg, r.rating, r.review_count"

        private fun extractQueryTokens(rawQuery: String): List<String> =
            TOKEN_REGEX
                .findAll(rawQuery.trim())
                .map { it.value.lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(MAX_QUERY_TOKENS)
                .toList()

        /**
         * Converts arbitrary user text into a safe FTS5 MATCH expression by extracting
         * alphanumeric tokens and quoting each as a prefix query (`"garlic"* "pasta"*`).
         */
        fun buildFtsQuery(rawQuery: String): String? {
            val tokens = extractQueryTokens(rawQuery)
            if (tokens.isEmpty()) return null
            return tokens.joinToString(" ") { "\"$it\"*" }
        }

        /** Verifies that [candidate] is a readable SQLite archive with the expected `recipes` table. */
        fun verifyArchiveFile(candidate: File): Long? {
            if (!candidate.isFile || candidate.length() < MIN_SQLITE_BYTES) return null
            return runCatching {
                SQLiteDatabase
                    .openDatabase(
                        candidate.absolutePath,
                        null,
                        SQLiteDatabase.OPEN_READONLY,
                    ).use { db ->
                        db.rawQuery("SELECT COUNT(*) FROM recipes", null).use { c ->
                            if (c.moveToFirst()) c.getLong(0) else null
                        }
                    }
            }.getOrNull()
        }
    }
}
