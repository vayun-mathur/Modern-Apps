package com.vayunmathur.recipes.data

import androidx.room3.ColumnTypeConverter
import androidx.room3.ColumnTypeConverters
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import androidx.sqlite.execSQL
import com.vayunmathur.library.util.DatabaseMigrations
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

const val DB_NAME = "recipes-db"

/** Non-throwing Room 3 converters for JSON-encoded string lists. */
class RecipesConverters {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    private val listSerializer = ListSerializer(String.serializer())

    @ColumnTypeConverter
    fun fromStringList(value: List<String>): String =
        runCatching { json.encodeToString(listSerializer, value) }.getOrDefault("[]")

    @ColumnTypeConverter
    fun toStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString(listSerializer, raw) }.getOrDefault(emptyList())
    }
}

/** Room 3 DAO for user-created and imported recipes. */
@Dao
interface UserRecipeDao {
    @Query("SELECT * FROM UserRecipe ORDER BY updatedAtMillis DESC, id DESC")
    fun getAllFlow(): Flow<List<UserRecipe>>

    @Query("SELECT * FROM UserRecipe ORDER BY updatedAtMillis DESC, id DESC")
    suspend fun getAll(): List<UserRecipe>

    @Query("SELECT * FROM UserRecipe WHERE id = :id")
    suspend fun getById(id: Long): UserRecipe?

    @Upsert
    suspend fun upsert(recipe: UserRecipe): Long

    @Upsert
    suspend fun upsertAll(recipes: List<UserRecipe>): List<Long>

    @Query("DELETE FROM UserRecipe WHERE id = :id")
    suspend fun deleteById(id: Long): Int
}

/** Room 3 DAO for favorites, star ratings, and personal kitchen notes. */
@Dao
interface RecipeAnnotationDao {
    @Query("SELECT * FROM RecipeAnnotation")
    fun getAllFlow(): Flow<List<RecipeAnnotation>>

    @Query("SELECT * FROM RecipeAnnotation WHERE recipeKey = :key")
    suspend fun getByKey(key: String): RecipeAnnotation?

    @Upsert
    suspend fun upsert(annotation: RecipeAnnotation)

    @Query("DELETE FROM RecipeAnnotation WHERE recipeKey = :key")
    suspend fun deleteByKey(key: String)
}

/** Encrypted Room 3 database storing user recipes, annotations, and weekly meal plan entries. */
@Database(
    entities = [UserRecipe::class, RecipeAnnotation::class, MealPlanEntry::class],
    version = 2,
    exportSchema = true,
)
@ColumnTypeConverters(RecipesConverters::class)
abstract class RecipesDatabase : RoomDatabase() {
    abstract fun userRecipeDao(): UserRecipeDao

    abstract fun annotationDao(): RecipeAnnotationDao

    abstract fun mealPlanDao(): MealPlanDao

    /** Schema migrations for [RecipesDatabase]. */
    companion object : DatabaseMigrations {
        internal val MIGRATION_1_2: Migration =
            Migration(1, 2) { conn ->
                conn.execSQL(
                    "CREATE TABLE IF NOT EXISTS `meal_plan_entries` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`dateIso` TEXT NOT NULL, " +
                        "`mealSlot` TEXT NOT NULL, " +
                        "`recipeKey` TEXT NOT NULL, " +
                        "`recipeTitle` TEXT NOT NULL, " +
                        "`servingsMultiplier` REAL NOT NULL, " +
                        "`createdAtMillis` INTEGER NOT NULL)",
                )
                conn.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_meal_plan_entries_dateIso_mealSlot` " +
                        "ON `meal_plan_entries` (`dateIso`, `mealSlot`)",
                )
            }

        override val migrations: List<Migration> = listOf(MIGRATION_1_2)
    }
}
