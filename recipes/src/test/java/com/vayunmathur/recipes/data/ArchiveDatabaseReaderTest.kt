package com.vayunmathur.recipes.data

import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.vayunmathur.recipes.domain.RecipeFilter
import com.vayunmathur.recipes.domain.RecipeSourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ArchiveDatabaseReaderTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun verifiesExactFts5SchemaAndBm25MatchWithBundledSqlite() {
        val dbFile = tempFolder.newFile("fts5_recipes.db")
        val conn = BundledSQLiteDriver().open(dbFile.absolutePath)
        try {
            conn.execSQL(CREATE_RECIPES_SQL)
            conn.execSQL(CREATE_FTS5_SQL)
            conn.execSQL(INSERT_EGGPLANT_SQL)
            conn.execSQL(INSERT_STEAK_SQL)
            conn.execSQL("INSERT INTO recipes_fts(recipes_fts) VALUES('rebuild');")

            val ftsQuery = ArchiveDatabaseReader.buildFtsQuery("mirin eggplant")!!
            val stmt =
                conn.prepare(
                    "SELECT r.id, r.title FROM recipes r " +
                        "INNER JOIN recipes_fts f ON r.id = f.rowid " +
                        "WHERE recipes_fts MATCH ? ORDER BY bm25(recipes_fts)",
                )
            try {
                stmt.bindText(1, ftsQuery)
                assertTrue(stmt.step())
                assertEquals(1L, stmt.getLong(0))
                assertEquals("Miso Glazed Eggplant", stmt.getText(1))
                assertFalse(stmt.step())
            } finally {
                stmt.close()
            }
        } finally {
            conn.close()
        }
    }

    @Test
    fun searchesArchiveViaReaderByTitleIngredientAndFilters() {
        val dbFile = createBaseSchemaArchive()
        val reader = ArchiveDatabaseReader(dbFile)
        try {
            assertTrue(reader.isAvailable())
            assertEquals(2L, reader.countRecipes())
            assertEquals(2L, ArchiveDatabaseReader.verifyArchiveFile(dbFile))

            val byIngredient = reader.search("mirin", RecipeFilter.ALL)
            assertEquals(1, byIngredient.size)
            assertEquals("Miso Glazed Eggplant", byIngredient.first().title)
            assertEquals(RecipeSourceKind.ARCHIVE, byIngredient.first().sourceKind)

            val highProtein = reader.search("", RecipeFilter.HIGH_PROTEIN)
            assertEquals(1, highProtein.size)
            assertEquals("Steak Chimichurri", highProtein.first().title)

            val vegetarian = reader.search("", RecipeFilter.VEGETARIAN)
            assertEquals(1, vegetarian.size)
            assertEquals(1L, vegetarian.first().rawId)

            val fetched = reader.getById(2L)
            assertNotNull(fetched)
            assertEquals(46.0, fetched!!.nutrition.proteinGrams!!, 0.001)
        } finally {
            reader.close()
        }
    }

    @Test
    fun missingOrCorruptArchiveFailsGracefullyWithoutThrowing() {
        val missing = File(tempFolder.root, "does-not-exist.db")
        val reader = ArchiveDatabaseReader(missing)
        assertFalse(reader.isAvailable())
        assertEquals(0L, reader.countRecipes())
        assertTrue(reader.search("salmon", RecipeFilter.ALL).isEmpty())
        assertNull(reader.getById(1L))
        assertNull(ArchiveDatabaseReader.verifyArchiveFile(missing))
    }

    @Test
    fun buildsSanitizedFtsQueries() {
        assertEquals("\"garlic\"* \"pasta\"*", ArchiveDatabaseReader.buildFtsQuery("Garlic, pasta!"))
        assertNull(ArchiveDatabaseReader.buildFtsQuery("   --- \"\"   "))
    }

    private fun createBaseSchemaArchive(): File {
        val dbFile = tempFolder.newFile("recipes.db")
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(CREATE_RECIPES_SQL)
            db.execSQL(INSERT_EGGPLANT_SQL)
            db.execSQL(INSERT_STEAK_SQL)
        }
        return dbFile
    }

    private companion object {
        val CREATE_RECIPES_SQL =
            """
            CREATE TABLE recipes (
              id INTEGER PRIMARY KEY,
              title TEXT NOT NULL,
              description TEXT NOT NULL DEFAULT '',
              source TEXT NOT NULL DEFAULT '',
              cuisine TEXT NOT NULL DEFAULT '',
              category TEXT NOT NULL DEFAULT '',
              tags TEXT NOT NULL DEFAULT '',
              prep_minutes INTEGER NOT NULL DEFAULT 0,
              cook_minutes INTEGER NOT NULL DEFAULT 0,
              total_minutes INTEGER NOT NULL DEFAULT 0,
              servings REAL NOT NULL DEFAULT 1.0,
              ingredients_json TEXT NOT NULL,
              steps_json TEXT NOT NULL,
              calories_kcal REAL,
              protein_g REAL,
              carbs_g REAL,
              fat_g REAL,
              fiber_g REAL,
              sugar_g REAL,
              sodium_mg REAL,
              rating REAL,
              review_count INTEGER NOT NULL DEFAULT 0
            );
            """.trimIndent()

        val CREATE_FTS5_SQL =
            """
            CREATE VIRTUAL TABLE recipes_fts USING fts5(
              title, ingredients_json, tags, category,
              content='recipes', content_rowid='id', tokenize='porter unicode61'
            );
            """.trimIndent()

        val INSERT_EGGPLANT_SQL =
            """
            INSERT INTO recipes VALUES (
              1, 'Miso Glazed Eggplant', 'Caramelized roasted eggplant', 'Archive',
              'Japanese', 'Dinner', 'vegetarian,vegan,quick', 5, 20, 25, 2.0,
              '["2 Japanese eggplants","2 tbsp white miso","1 tbsp mirin"]',
              '["Score eggplant halves.","Roast for 20 minutes with miso glaze."]',
              240.0, 7.5, 32.0, 9.0, 6.0, 14.0, 720.0, 4.9, 250
            );
            """.trimIndent()

        val INSERT_STEAK_SQL =
            """
            INSERT INTO recipes VALUES (
              2, 'Steak Chimichurri', 'Seared flank steak with fresh herb sauce', 'Archive',
              'Argentinian', 'Dinner', 'high-protein,gluten-free', 15, 25, 40, 4.0,
              '["700 g flank steak","1 cup fresh parsley","3 cloves garlic"]',
              '["Sear steak for 5 minutes per side.","Rest 10 minutes and slice."]',
              480.0, 46.0, 3.0, 31.0, 1.0, 0.5, 510.0, 4.8, 190
            );
            """.trimIndent()
    }
}
