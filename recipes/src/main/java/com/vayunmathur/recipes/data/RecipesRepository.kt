package com.vayunmathur.recipes.data

import android.content.Context
import com.vayunmathur.library.room.RoomRepository
import com.vayunmathur.recipes.domain.MealPlanMath
import com.vayunmathur.recipes.domain.MealSlot
import com.vayunmathur.recipes.domain.PlannedMeal
import com.vayunmathur.recipes.domain.RecipeFilter
import com.vayunmathur.recipes.domain.RecipeItem
import com.vayunmathur.recipes.domain.RecipeSourceKind
import com.vayunmathur.recipes.domain.StarterRecipes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Single owner of `:recipes` persistence: merges encrypted Room 3 user recipes & annotations
 * with the built-in [StarterRecipes] catalog and the optional read-only `.marecipes` SQLite
 * FTS5 archive (`filesDir/recipes/recipes.db`).
 */
class RecipesRepository private constructor(
    context: Context,
) : RoomRepository<RecipesDatabase>(context, RecipesDatabase::class, DB_NAME) {
    private val userDao get() = db.userRecipeDao()
    private val annotationDao get() = db.annotationDao()
    private val mealPlanDao get() = db.mealPlanDao()

    val archiveDir: File = File(appContext.filesDir, ARCHIVE_DIR_NAME)
    val archiveFile: File = File(archiveDir, ARCHIVE_FILE_NAME)
    private val archiveReader = ArchiveDatabaseReader(archiveFile)

    val userRecipesFlow: Flow<List<UserRecipe>> get() = userDao.getAllFlow()
    val annotationsFlow: Flow<List<RecipeAnnotation>> get() = annotationDao.getAllFlow()
    val mealPlanFlow: Flow<List<MealPlanEntry>> get() = mealPlanDao.getAllFlow()

    /** Checks whether the offline `.marecipes` SQLite archive is present and readable. */
    fun isArchiveAvailable(): Boolean = archiveReader.isAvailable()

    /** Counts recipes inside the installed offline archive, or 0 if not installed. */
    suspend fun archiveRecipeCount(): Long =
        withContext(Dispatchers.IO) {
            archiveReader.countRecipes()
        }

    /** Closes the read-only archive handle before replacing or removing the file. */
    fun closeArchiveReader() {
        archiveReader.close()
    }

    /** Removes the downloaded archive file and closes its reader cleanly. */
    suspend fun deleteArchiveFile() =
        withContext(Dispatchers.IO) {
            archiveReader.close()
            if (archiveFile.exists()) archiveFile.delete()
            File(archiveDir, "$ARCHIVE_FILE_NAME.part").delete()
        }

    /** Resolves any recipe by its unified [key] (`starter:…`, `archive:…`, or `user:…`). */
    suspend fun getRecipeByKey(key: String): RecipeItem? =
        withContext(Dispatchers.IO) {
            val parsed = RecipeItem.parseKey(key) ?: return@withContext null
            val annotation = annotationDao.getByKey(key)
            val base =
                when (parsed.first) {
                    RecipeSourceKind.STARTER -> StarterRecipes.findById(parsed.second)
                    RecipeSourceKind.ARCHIVE -> archiveReader.getById(parsed.second)
                    RecipeSourceKind.USER -> userDao.getById(parsed.second)?.toRecipeItem(annotation)
                } ?: return@withContext null
            applyAnnotation(base, annotation)
        }

    /** Searches user recipes, starter catalog, and (when installed) the FTS5 archive. */
    suspend fun searchRecipes(
        query: String,
        filter: RecipeFilter,
        userRecipes: List<UserRecipe>,
        annotations: Map<String, RecipeAnnotation>,
    ): List<RecipeItem> =
        withContext(Dispatchers.IO) {
            val trimmedQuery = query.trim().lowercase()
            val userItems = userRecipes.map { it.toRecipeItem(annotations[RecipeItem.userKey(it.id)]) }
            val starterItems = StarterRecipes.ALL.map { applyAnnotation(it, annotations[it.key]) }

            if (filter == RecipeFilter.MY_RECIPES) {
                return@withContext userItems.filter { matchesQuery(it, trimmedQuery) }
            }
            if (filter == RecipeFilter.FAVORITES) {
                return@withContext collectFavorites(userItems, starterItems, annotations, trimmedQuery)
            }

            val localMatches =
                (userItems + starterItems)
                    .filter { matchesFilter(it, filter) && matchesQuery(it, trimmedQuery) }
            val archiveMatches =
                if (archiveReader.isAvailable()) {
                    archiveReader.search(query, filter).map { applyAnnotation(it, annotations[it.key]) }
                } else {
                    emptyList()
                }
            localMatches + archiveMatches
        }

    /** Saves a new or edited user recipe and returns its persisted row id. */
    suspend fun saveUserRecipe(item: RecipeItem): Long =
        withContext(Dispatchers.IO) {
            val entity = UserRecipe.fromRecipeItem(item, System.currentTimeMillis())
            val insertedId = userDao.upsert(entity)
            val finalId = if (insertedId > 0L) insertedId else entity.id
            if (item.userRating != null || item.userNotes.isNotBlank() || item.isFavorite) {
                val key = RecipeItem.userKey(finalId)
                val existing = annotationDao.getByKey(key)
                annotationDao.upsert(
                    RecipeAnnotation(
                        recipeKey = key,
                        isFavorite = item.isFavorite || (existing?.isFavorite == true),
                        rating = item.userRating ?: existing?.rating,
                        notes = item.userNotes.ifBlank { existing?.notes.orEmpty() },
                        updatedAtMillis = System.currentTimeMillis(),
                    ),
                )
            }
            finalId
        }

    /** Imports multiple parsed recipes into Room 3 and returns how many were inserted. */
    suspend fun importUserRecipes(items: List<RecipeItem>): Int =
        withContext(Dispatchers.IO) {
            if (items.isEmpty()) return@withContext 0
            val now = System.currentTimeMillis()
            val entities = items.map { UserRecipe.fromRecipeItem(it.copy(rawId = 0L), now) }
            val ids = userDao.upsertAll(entities)
            items.forEachIndexed { idx, item ->
                val id = ids.getOrNull(idx) ?: return@forEachIndexed
                if (id > 0L && (item.userRating != null || item.userNotes.isNotBlank())) {
                    annotationDao.upsert(
                        RecipeAnnotation(
                            recipeKey = RecipeItem.userKey(id),
                            isFavorite = item.isFavorite,
                            rating = item.userRating,
                            notes = item.userNotes,
                            updatedAtMillis = now,
                        ),
                    )
                }
            }
            entities.size
        }

    /** Deletes a user recipe and its annotation row. */
    suspend fun deleteUserRecipe(id: Long) =
        withContext(Dispatchers.IO) {
            userDao.deleteById(id)
            annotationDao.deleteByKey(RecipeItem.userKey(id))
        }

    /** Toggles favorite status on any recipe (starter, archive, or user). */
    suspend fun toggleFavorite(recipeKey: String): Boolean =
        withContext(Dispatchers.IO) {
            val current = annotationDao.getByKey(recipeKey)
            val next = !(current?.isFavorite ?: false)
            annotationDao.upsert(
                RecipeAnnotation(
                    recipeKey = recipeKey,
                    isFavorite = next,
                    rating = current?.rating,
                    notes = current?.notes.orEmpty(),
                    updatedAtMillis = System.currentTimeMillis(),
                ),
            )
            next
        }

    /** Saves a user star rating (1..5 or null) and personal notes for any recipe. */
    suspend fun saveRatingAndNotes(
        recipeKey: String,
        rating: Int?,
        notes: String,
    ) = withContext(Dispatchers.IO) {
        val current = annotationDao.getByKey(recipeKey)
        annotationDao.upsert(
            RecipeAnnotation(
                recipeKey = recipeKey,
                isFavorite = current?.isFavorite ?: false,
                rating = rating?.coerceIn(MIN_RATING, MAX_RATING),
                notes = notes.trim(),
                updatedAtMillis = System.currentTimeMillis(),
            ),
        )
    }

    /** Inserts one planned meal entry into Room 3 and returns its row id. */
    suspend fun addMealPlanEntry(
        dateIso: String,
        slot: MealSlot,
        recipe: RecipeItem,
        servingsMultiplier: Double,
    ): Long =
        withContext(Dispatchers.IO) {
            mealPlanDao.upsert(
                MealPlanEntry(
                    dateIso = dateIso,
                    mealSlot = slot.wireValue,
                    recipeKey = recipe.key,
                    recipeTitle = recipe.title,
                    servingsMultiplier = MealPlanMath.sanitizeMultiplier(servingsMultiplier),
                    createdAtMillis = System.currentTimeMillis(),
                ),
            )
        }

    /** Updates an existing planned meal's date, slot, or servings multiplier. */
    suspend fun updateMealPlanEntry(
        entryId: Long,
        dateIso: String,
        slot: MealSlot,
        servingsMultiplier: Double,
    ) = withContext(Dispatchers.IO) {
        val existing = mealPlanDao.getById(entryId) ?: return@withContext
        mealPlanDao.upsert(
            existing.copy(
                dateIso = dateIso,
                mealSlot = slot.wireValue,
                servingsMultiplier = MealPlanMath.sanitizeMultiplier(servingsMultiplier),
            ),
        )
    }

    /** Removes a single planned meal entry by [entryId]. */
    suspend fun deleteMealPlanEntry(entryId: Long) =
        withContext(Dispatchers.IO) {
            mealPlanDao.deleteById(entryId)
        }

    /** Resolves raw [entries] against user, starter, and archive stores into domain [PlannedMeal]s. */
    suspend fun resolvePlannedMeals(
        entries: List<MealPlanEntry>,
        userRecipes: List<UserRecipe>,
        annotations: Map<String, RecipeAnnotation>,
    ): List<PlannedMeal> =
        withContext(Dispatchers.IO) {
            val localByKey =
                buildMap<String, RecipeItem> {
                    userRecipes.forEach { u ->
                        val key = RecipeItem.userKey(u.id)
                        put(key, u.toRecipeItem(annotations[key]))
                    }
                    StarterRecipes.ALL.forEach { s ->
                        put(s.key, applyAnnotation(s, annotations[s.key]))
                    }
                }
            entries.map { entry ->
                val resolved =
                    localByKey[entry.recipeKey]
                        ?: RecipeItem
                            .parseKey(entry.recipeKey)
                            ?.takeIf { it.first == RecipeSourceKind.ARCHIVE }
                            ?.let { (_, id) ->
                                archiveReader.getById(id)?.let { applyAnnotation(it, annotations[entry.recipeKey]) }
                            }
                entry.toPlannedMeal(resolved)
            }
        }

    private fun collectFavorites(
        userItems: List<RecipeItem>,
        starterItems: List<RecipeItem>,
        annotations: Map<String, RecipeAnnotation>,
        trimmedQuery: String,
    ): List<RecipeItem> {
        val localFavs = (userItems + starterItems).filter { it.isFavorite }
        val archiveFavs =
            annotations.values
                .filter { it.isFavorite && it.recipeKey.startsWith("archive:") }
                .mapNotNull { ann ->
                    val id = ann.recipeKey.substringAfter("archive:").toLongOrNull() ?: return@mapNotNull null
                    archiveReader.getById(id)?.let { applyAnnotation(it, ann) }
                }
        return (localFavs + archiveFavs).filter { matchesQuery(it, trimmedQuery) }
    }

    private fun applyAnnotation(
        item: RecipeItem,
        annotation: RecipeAnnotation?,
    ): RecipeItem {
        if (annotation == null) return item
        return item.copy(
            isFavorite = annotation.isFavorite,
            userRating = annotation.rating,
            userNotes = annotation.notes,
        )
    }

    private fun matchesFilter(
        item: RecipeItem,
        filter: RecipeFilter,
    ): Boolean =
        when (filter) {
            RecipeFilter.ALL -> true
            RecipeFilter.FAVORITES -> item.isFavorite
            RecipeFilter.MY_RECIPES -> item.sourceKind == RecipeSourceKind.USER
            RecipeFilter.QUICK -> item.isQuick
            RecipeFilter.HIGH_PROTEIN -> item.isHighProtein
            RecipeFilter.VEGETARIAN -> item.isVegetarian
        }

    private fun matchesQuery(
        item: RecipeItem,
        loweredQuery: String,
    ): Boolean {
        if (loweredQuery.isEmpty()) return true
        val terms = loweredQuery.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val haystack =
            buildString {
                append(item.title).append(' ')
                append(item.cuisine).append(' ')
                append(item.category).append(' ')
                append(item.tags.joinToString(" ")).append(' ')
                append(item.ingredients.joinToString(" "))
            }.lowercase()
        return terms.all { it in haystack }
    }

    /** Process-wide singleton access to [RecipesRepository]. */
    companion object {
        const val ARCHIVE_DIR_NAME = "recipes"
        const val ARCHIVE_FILE_NAME = "recipes.db"
        private const val MIN_RATING = 1
        private const val MAX_RATING = 5

        @Volatile
        private var instance: RecipesRepository? = null

        fun get(context: Context): RecipesRepository =
            instance ?: synchronized(this) {
                instance ?: RecipesRepository(context).also { instance = it }
            }
    }
}
