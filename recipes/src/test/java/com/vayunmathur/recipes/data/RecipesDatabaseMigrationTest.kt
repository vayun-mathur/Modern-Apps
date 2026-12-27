package com.vayunmathur.recipes.data

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.recipes.domain.MealSlot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RecipesDatabaseMigrationTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun migratesV1SchemaToV2AndPreservesUserRecipes() =
        runTest {
            val dbFile = tempFolder.newFile("recipes_v1_to_v2.db")
            // Seed exact v1 schema from schemas/com.vayunmathur.recipes.data.RecipesDatabase/1.json
            val v1Conn = BundledSQLiteDriver().open(dbFile.absolutePath)
            try {
                v1Conn.execSQL(V1_USER_RECIPE_SQL)
                v1Conn.execSQL(V1_ANNOTATION_SQL)
                v1Conn.execSQL(
                    "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
                )
                v1Conn.execSQL(
                    "INSERT OR REPLACE INTO room_master_table (id,identity_hash) " +
                        "VALUES(42, '26140c90b98f13b825007e12bfe82a88')",
                )
                v1Conn.execSQL(
                    "INSERT INTO UserRecipe (title, description, source, cuisine, category, tags, " +
                        "prepMinutes, cookMinutes, totalMinutes, servings, ingredients, steps, updatedAtMillis) " +
                        "VALUES ('Legacy Pasta', '', '', 'Italian', 'Dinner', '[]', 5, 10, 15, 2.0, " +
                        "'[\"200 g pasta\"]', '[\"Boil pasta.\"]', 1798300000000)",
                )
                v1Conn.execSQL("PRAGMA user_version = 1")
            } finally {
                v1Conn.close()
            }

            val context = ApplicationProvider.getApplicationContext<Context>()
            val migrated =
                Room
                    .databaseBuilder<RecipesDatabase>(context = context, name = dbFile.absolutePath)
                    .setDriver(BundledSQLiteDriver())
                    .addMigrations(*RecipesDatabase.migrations.toTypedArray())
                    .allowMainThreadQueries()
                    .build()
            try {
                val recipes = migrated.userRecipeDao().getAll()
                assertEquals(1, recipes.size)
                assertEquals("Legacy Pasta", recipes.single().title)

                val dao = migrated.mealPlanDao()
                val insertedId =
                    dao.upsert(
                        MealPlanEntry(
                            dateIso = "2026-12-21",
                            mealSlot = MealSlot.DINNER.wireValue,
                            recipeKey = "user:${recipes.single().id}",
                            recipeTitle = "Legacy Pasta",
                            servingsMultiplier = 2.0,
                            createdAtMillis = 1_798_300_000_000L,
                        ),
                    )
                val loaded = dao.getById(insertedId)
                assertNotNull(loaded)
                assertEquals(2.0, loaded!!.servingsMultiplier, 0.001)

                val range = dao.getForDateRangeFlow("2026-12-21", "2026-12-27").first()
                assertEquals(1, range.size)

                dao.deleteById(insertedId)
                assertNull(dao.getById(insertedId))
            } finally {
                migrated.close()
            }
        }

    private companion object {
        const val V1_USER_RECIPE_SQL =
            "CREATE TABLE IF NOT EXISTS `UserRecipe` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, " +
                "`description` TEXT NOT NULL, `source` TEXT NOT NULL, `cuisine` TEXT NOT NULL, " +
                "`category` TEXT NOT NULL, `tags` TEXT NOT NULL, `prepMinutes` INTEGER NOT NULL, " +
                "`cookMinutes` INTEGER NOT NULL, `totalMinutes` INTEGER NOT NULL, `servings` REAL NOT NULL, " +
                "`ingredients` TEXT NOT NULL, `steps` TEXT NOT NULL, `caloriesKcal` REAL, " +
                "`proteinGrams` REAL, `carbsGrams` REAL, `fatGrams` REAL, `fiberGrams` REAL, " +
                "`sugarGrams` REAL, `sodiumMg` REAL, `updatedAtMillis` INTEGER NOT NULL)"

        const val V1_ANNOTATION_SQL =
            "CREATE TABLE IF NOT EXISTS `RecipeAnnotation` (" +
                "`recipeKey` TEXT NOT NULL, `isFavorite` INTEGER NOT NULL, `rating` INTEGER, " +
                "`notes` TEXT NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`recipeKey`))"
    }
}
