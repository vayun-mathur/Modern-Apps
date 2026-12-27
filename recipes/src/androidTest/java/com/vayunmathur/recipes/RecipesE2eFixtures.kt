package com.vayunmathur.recipes

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.recipes.data.ArchiveInstallInfo
import com.vayunmathur.recipes.data.RecipesPrefs
import com.vayunmathur.recipes.data.RecipesRepository
import com.vayunmathur.recipes.domain.CooklangCodec
import com.vayunmathur.recipes.domain.JsonLdRecipeCodec
import com.vayunmathur.recipes.domain.PaprikaCodec
import com.vayunmathur.recipes.domain.RecipeExportFormat
import com.vayunmathur.recipes.domain.RecipeItem
import com.vayunmathur.recipes.domain.RecipeNutrition
import com.vayunmathur.recipes.domain.RecipeSourceKind
import com.vayunmathur.recipes.domain.StarterRecipes
import com.vayunmathur.recipes.platform.RecipesImportExport
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.File

/**
 * Deterministic offline fixture builders and cleanup helpers for [RecipesOfflineE2eTest].
 */
internal object RecipesE2eFixtures {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    private const val FIXED_INSTALL_TS = 1_798_300_000_000L

    fun launchApp(
        context: Context,
        device: UiDevice,
    ) {
        val launch =
            requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName)) {
                "Missing launcher intent for ${context.packageName}"
            }
        launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        device.wait(Until.hasObject(By.pkg(context.packageName).depth(0)), CONTENT_TIMEOUT_MS)
    }

    fun resetAppState(context: Context) {
        val repo = RecipesRepository.get(context)
        val prefs = RecipesPrefs(context)
        runBlocking {
            repo.userRecipesFlow.first().forEach { repo.deleteUserRecipe(it.id) }
            repo.mealPlanFlow.first().forEach { repo.deleteMealPlanEntry(it.id) }
            repo.deleteArchiveFile()
            prefs.clearArchiveInfo()
        }
    }

    /** Seeds a real read-only SQLite + FTS5 archive DB at `filesDir/recipes/recipes.db`. */
    fun seedOfflineArchiveDb(context: Context): File {
        val repo = RecipesRepository.get(context)
        repo.closeArchiveReader()
        repo.archiveDir.mkdirs()
        val dbFile = repo.archiveFile
        if (dbFile.exists()) dbFile.delete()

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(CREATE_RECIPES_SQL)
            runCatching { db.execSQL(CREATE_FTS5_SQL) }
            db.execSQL(INSERT_EGGPLANT_SQL)
            db.execSQL(INSERT_STEAK_SQL)
            runCatching { db.execSQL("INSERT INTO recipes_fts(recipes_fts) VALUES('rebuild');") }
        }
        runBlocking {
            RecipesPrefs(context).saveArchiveInfo(
                ArchiveInstallInfo(
                    version = "2026.12-e2e",
                    sha256 = "e2e-fixture-sha256",
                    recipeCount = 2L,
                    installedAtMillis = FIXED_INSTALL_TS,
                ),
            )
        }
        return dbFile
    }

    fun writeCooklangFixture(cacheDir: File): Uri {
        val recipe =
            samplePortableRecipe(
                title = "E2E Cooklang Toast",
                ingredients = listOf("2 slices sourdough bread", "1 avocado"),
                steps = listOf("Toast sourdough for 3 minutes and top with mashed avocado."),
            )
        val file = File(cacheDir, "e2e_toast.cook")
        file.writeText(CooklangCodec.serialize(recipe))
        return Uri.fromFile(file)
    }

    fun writeJsonLdFixture(cacheDir: File): Uri {
        val recipe =
            samplePortableRecipe(
                title = "E2E JsonLd Oats",
                ingredients = listOf("1 cup rolled oats", "2 cups almond milk"),
                steps = listOf("Simmer oats and almond milk for 8 minutes until thick."),
            )
        val file = File(cacheDir, "e2e_oats.jsonld")
        file.writeText(JsonLdRecipeCodec.serialize(recipe))
        return Uri.fromFile(file)
    }

    fun writePaprikaFixture(cacheDir: File): Uri {
        val recipe =
            samplePortableRecipe(
                title = "E2E Paprika Chili",
                ingredients = listOf("2 cans black beans", "1 tbsp chili powder"),
                steps = listOf("Simmer beans and spices for 15 minutes."),
            )
        val file = File(cacheDir, "e2e_chili.paprikarecipe")
        file.writeBytes(PaprikaCodec.exportSingle(recipe))
        return Uri.fromFile(file)
    }

    fun writePaprikaArchiveFixture(cacheDir: File): Uri {
        val recipe =
            samplePortableRecipe(
                title = "E2E Paprika Archive Ramen",
                ingredients = listOf("200 g ramen noodles", "2 cups broth"),
                steps = listOf("Boil noodles in broth for 4 minutes."),
            )
        val file = File(cacheDir, "e2e_bundle.paprikarecipes")
        file.writeBytes(PaprikaCodec.exportArchive(listOf(recipe)))
        return Uri.fromFile(file)
    }

    /** Imports all 4 portable fixture formats into Room and verifies export round-trips for every format. */
    fun importAndVerifyAllPortableFormats(context: Context) {
        val repo = RecipesRepository.get(context)
        val uris =
            listOf(
                writeCooklangFixture(context.cacheDir),
                writeJsonLdFixture(context.cacheDir),
                writePaprikaFixture(context.cacheDir),
                writePaprikaArchiveFixture(context.cacheDir),
            )
        runBlocking {
            val allParsed = uris.flatMap { RecipesImportExport.importFromUri(context, it) }
            assertEquals("All 4 portable fixture formats should import cleanly", 4, allParsed.size)
            repo.importUserRecipes(allParsed)
        }
        val sourceRecipe = StarterRecipes.ALL.first()
        RecipeExportFormat.entries.forEach { format ->
            val outFile = File(context.cacheDir, "e2e_export.${format.extension}")
            val outUri = Uri.fromFile(outFile)
            RecipesImportExport.exportToUri(context, outUri, sourceRecipe, format)
            assertTrue("Exported ${format.name} file was empty", outFile.length() > 0L)
            val reimported = RecipesImportExport.importFromUri(context, outUri)
            assertTrue("Re-importing exported ${format.name} failed", reimported.isNotEmpty())
            outFile.delete()
        }
    }

    private fun samplePortableRecipe(
        title: String,
        ingredients: List<String>,
        steps: List<String>,
    ): RecipeItem =
        RecipeItem(
            key = "user:0",
            sourceKind = RecipeSourceKind.USER,
            rawId = 0L,
            title = title,
            description = "Offline E2E fixture recipe",
            cuisine = "Test",
            category = "Dinner",
            tags = listOf("quick"),
            prepMinutes = 5,
            cookMinutes = 10,
            totalMinutes = 15,
            servings = 2.0,
            ingredients = ingredients,
            steps = steps,
            nutrition = RecipeNutrition(caloriesKcal = 320.0, proteinGrams = 18.0, carbsGrams = 40.0, fatGrams = 9.0),
        )

    fun targetContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    private val CREATE_RECIPES_SQL =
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

    private val CREATE_FTS5_SQL =
        """
        CREATE VIRTUAL TABLE recipes_fts USING fts5(
          title, ingredients_json, tags, category,
          content='recipes', content_rowid='id', tokenize='porter unicode61'
        );
        """.trimIndent()

    private val INSERT_EGGPLANT_SQL =
        """
        INSERT INTO recipes VALUES (
          1, 'Miso Glazed Eggplant', 'Caramelized roasted eggplant', 'Archive',
          'Japanese', 'Dinner', 'vegetarian,vegan,quick', 5, 20, 25, 2.0,
          '["2 Japanese eggplants","2 tbsp white miso","1 tbsp mirin"]',
          '["Score eggplant halves.","Roast for 20 minutes with miso glaze."]',
          240.0, 7.5, 32.0, 9.0, 6.0, 14.0, 720.0, 4.9, 250
        );
        """.trimIndent()

    private val INSERT_STEAK_SQL =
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
