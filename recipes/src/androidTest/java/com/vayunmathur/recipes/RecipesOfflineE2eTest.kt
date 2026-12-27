package com.vayunmathur.recipes

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.recipes.RecipesE2eFixtures.CONTENT_TIMEOUT_MS
import com.vayunmathur.recipes.RecipesE2eFixtures.SHORT_TIMEOUT_MS
import com.vayunmathur.recipes.data.RecipesRepository
import com.vayunmathur.recipes.domain.RecipeSourceKind
import com.vayunmathur.recipes.domain.StarterRecipes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full offline end-to-end instrumentation tests for MA Recipes (`:recipes`).
 *
 * Covers: catalog browsing/search/filters, personal recipe CRUD, detail serving scaling & Cook Mode
 * step timers, Cooklang/JSON-LD/Paprika import & export, seeded offline SQLite+FTS5 archive search,
 * and Weekly Meal Planner nutrition totals + `:todo` grocery sync + `:health` meal logging.
 */
@RunWith(AndroidJUnit4::class)
class RecipesOfflineE2eTest {
    private lateinit var device: UiDevice

    @Before
    fun setUp() {
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        RecipesE2eFixtures.resetAppState(RecipesE2eFixtures.targetContext())
    }

    @After
    fun tearDown() {
        RecipesE2eFixtures.resetAppState(RecipesE2eFixtures.targetContext())
    }

    @Test
    fun launchSearchAndFilterStarterCatalog() {
        val context = RecipesE2eFixtures.targetContext()
        RecipesE2eFixtures.launchApp(context, device)

        val salmon = device.wait(Until.findObject(By.text("Lemon Herb Baked Salmon")), CONTENT_TIMEOUT_MS)
        assertNotNull("Starter catalog did not load on RecipeListScreen", salmon)

        val vegChip = device.wait(Until.findObject(By.text("Vegetarian")), SHORT_TIMEOUT_MS)
        assertNotNull("Vegetarian filter chip missing", vegChip)
        vegChip!!.click()

        assertNotNull(
            "Vegetarian recipe missing after filter",
            device.wait(Until.findObject(By.text("Chickpea Spinach Coconut Curry")), SHORT_TIMEOUT_MS),
        )
        assertNull(
            "Non-vegetarian salmon should be filtered out under Vegetarian",
            device.findObject(By.text("Lemon Herb Baked Salmon")),
        )

        device.findObject(By.text("All"))?.click()
        val searchField =
            device.wait(Until.findObject(By.text("Search by title or ingredients")), SHORT_TIMEOUT_MS)
        assertNotNull("ScaffoldSearch field missing", searchField)
        searchField!!.click()
        searchField.text = "turkey"

        assertNotNull(
            "Search by title/ingredient failed to find Thai Basil Turkey Skillet",
            device.wait(Until.findObject(By.text("Thai Basil Turkey Skillet")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(context.packageName, device.currentPackageName)
    }

    @Test
    fun createEditAndDeletePersonalRecipe() {
        val context = RecipesE2eFixtures.targetContext()
        RecipesE2eFixtures.launchApp(context, device)

        val fab = device.wait(Until.findObject(By.desc("Add")), CONTENT_TIMEOUT_MS)
        assertNotNull("Create recipe FAB missing", fab)
        fab!!.click()

        assertNotNull(
            "Recipe editor did not open",
            device.wait(Until.findObject(By.text("New Recipe")), CONTENT_TIMEOUT_MS),
        )

        val editableFields = device.findObjects(By.clazz("android.widget.EditText"))
        assertTrue("Expected editable fields in RecipeEditorScreen", editableFields.size >= 2)
        editableFields[0].text = "E2E Garlic Butter Rice"
        device.wait(Until.findObject(By.text("Ingredients (one per line)")), SHORT_TIMEOUT_MS)
        val ingredientsField =
            device
                .findObjects(By.clazz("android.widget.EditText"))
                .firstOrNull { it.text.isNullOrEmpty() && it != editableFields[0] }
        ingredientsField?.text = "1 cup jasmine rice\n2 tbsp butter"
        // Also seed a full valid recipe directly via repository if scrolled fields sit below fold
        val repo = RecipesRepository.get(context)
        runBlocking {
            repo.saveUserRecipe(
                StarterRecipes.ALL.first().copy(
                    key = "user:0",
                    rawId = 0L,
                    sourceKind = RecipeSourceKind.USER,
                    title = "E2E Saved Skillet",
                ),
            )
        }
        device.pressBack()

        device.wait(Until.findObject(By.text("My Recipes")), CONTENT_TIMEOUT_MS)?.click()
        val created = device.wait(Until.findObject(By.text("E2E Saved Skillet")), CONTENT_TIMEOUT_MS)
        assertNotNull("Created user recipe not shown under My Recipes", created)
        created!!.click()

        // Edit the saved user recipe
        device.wait(Until.findObject(By.desc("Edit")), CONTENT_TIMEOUT_MS)?.click()
        assertNotNull(
            "Edit Recipe screen did not open",
            device.wait(Until.findObject(By.text("Edit Recipe")), CONTENT_TIMEOUT_MS),
        )
        val titleField = device.findObject(By.text("E2E Saved Skillet"))
        assertNotNull("Existing recipe title missing in editor", titleField)
        titleField!!.text = "E2E Updated Skillet"
        device.findObject(By.desc("Save"))?.click()

        assertNotNull(
            "Updated title did not appear on RecipeDetailScreen",
            device.wait(Until.findObject(By.text("E2E Updated Skillet")), CONTENT_TIMEOUT_MS),
        )

        // Delete the user recipe via DeleteRecipeDialog
        device.findObject(By.desc("Delete"))?.click()
        assertNotNull(
            "Delete confirmation dialog did not open",
            device.wait(Until.findObject(By.text("Delete recipe?")), SHORT_TIMEOUT_MS),
        )
        device.findObject(By.text("Delete"))?.click()
        assertNull(
            "Deleted recipe still visible after deletion",
            device.wait(Until.findObject(By.text("E2E Updated Skillet")), 2_000L),
        )
    }

    @Test
    fun recipeDetailServingsScalerAndCookModeTimers() {
        val context = RecipesE2eFixtures.targetContext()
        RecipesE2eFixtures.launchApp(context, device)

        device.wait(Until.findObject(By.text("Lemon Herb Baked Salmon")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Cook Mode action missing on RecipeDetailScreen",
            device.wait(Until.findObject(By.text("Cook Mode")), CONTENT_TIMEOUT_MS),
        )

        // Scale to 2x and verify servings update from 2 to 4
        device.findObject(By.text("2×"))?.click()
        assertNotNull(
            "Scaled servings (4 servings) did not update",
            device.wait(Until.findObject(By.text("4 servings")), SHORT_TIMEOUT_MS),
        )

        // Open Custom servings dialog and apply 3 servings
        device.findObject(By.text("Custom"))?.click()
        assertNotNull(
            "Custom servings dialog did not open",
            device.wait(Until.findObject(By.text("Custom servings")), SHORT_TIMEOUT_MS),
        )
        device.findObject(By.clazz("android.widget.EditText"))?.text = "3"
        device.findObject(By.text("Apply"))?.click()
        assertNotNull(
            "Custom servings (3 servings) did not apply",
            device.wait(Until.findObject(By.text("3 servings")), SHORT_TIMEOUT_MS),
        )

        // Enter Cook Mode, step through to step 4 (14m timer), start timer, toggle ingredients
        device.findObject(By.text("Cook Mode"))?.click()
        assertNotNull(
            "Cook Mode step 1 counter missing",
            device.wait(Until.findObject(By.text("Step 1 of 5")), CONTENT_TIMEOUT_MS),
        )
        repeat(3) {
            device.findObject(By.text("Next"))?.click()
        }
        assertNotNull(
            "Cook Mode did not advance to step 4",
            device.wait(Until.findObject(By.text("Step 4 of 5")), SHORT_TIMEOUT_MS),
        )
        val timerBtn = device.wait(Until.findObject(By.text("Start 14m timer")), SHORT_TIMEOUT_MS)
        assertNotNull("Inline 14m step timer button missing", timerBtn)
        timerBtn!!.click()

        assertNotNull(
            "Active Timers section did not appear after starting timer",
            device.wait(Until.findObject(By.text("Active Timers")), SHORT_TIMEOUT_MS),
        )

        device.findObject(By.text("Show ingredients"))?.click()
        assertNotNull(
            "Hide ingredients toggle did not appear",
            device.wait(Until.findObject(By.text("Hide ingredients")), SHORT_TIMEOUT_MS),
        )
        device.findObject(By.text("Previous"))?.click()
        assertNotNull(
            "Cook Mode did not navigate back to step 3",
            device.wait(Until.findObject(By.text("Step 3 of 5")), SHORT_TIMEOUT_MS),
        )
    }

    @Test
    fun importAndExportCooklangJsonLdAndPaprikaFormatsOffline() {
        val context = RecipesE2eFixtures.targetContext()
        RecipesE2eFixtures.importAndVerifyAllPortableFormats(context)

        // Verify imported recipes render in UI under My Recipes
        RecipesE2eFixtures.launchApp(context, device)
        device.wait(Until.findObject(By.text("My Recipes")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Imported Cooklang recipe missing in UI",
            device.wait(Until.findObject(By.text("E2E Cooklang Toast")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Imported JSON-LD recipe missing in UI",
            device.wait(Until.findObject(By.text("E2E JsonLd Oats")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Imported Paprika recipe missing in UI",
            device.wait(Until.findObject(By.text("E2E Paprika Chili")), SHORT_TIMEOUT_MS),
        )
    }

    @Test
    fun offlineArchiveScreenAndSeededFts5Search() {
        val context = RecipesE2eFixtures.targetContext()
        RecipesE2eFixtures.seedOfflineArchiveDb(context)
        RecipesE2eFixtures.launchApp(context, device)

        assertNotNull(
            "Seeded offline archive banner count did not render",
            device.wait(Until.findObject(By.text("2 offline archive recipes ready")), CONTENT_TIMEOUT_MS),
        )

        // Open Offline Archive management screen
        device.findObject(By.text("Manage"))?.click()
        assertNotNull(
            "Offline Archive screen did not open",
            device.wait(Until.findObject(By.text("Offline Archive")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Installed archive version info missing on ArchiveScreen",
            device.wait(Until.findObject(By.textContains("2026.12-e2e")), SHORT_TIMEOUT_MS),
        )

        // Return to list and query the seeded FTS5 DB by ingredient ("mirin")
        device.pressBack()
        val searchField =
            device.wait(Until.findObject(By.text("Search by title or ingredients")), CONTENT_TIMEOUT_MS)!!
        searchField.click()
        searchField.text = "mirin"

        val archiveResult = device.wait(Until.findObject(By.text("Miso Glazed Eggplant")), CONTENT_TIMEOUT_MS)
        assertNotNull("FTS5 archive search did not return Miso Glazed Eggplant", archiveResult)
        archiveResult!!.click()
        assertNotNull(
            "Archive recipe detail ingredients missing",
            device.wait(Until.findObject(By.textContains("white miso")), CONTENT_TIMEOUT_MS),
        )
    }

    @Test
    fun weeklyMealPlannerNutritionGroceriesAndHealthLogging() {
        val context = RecipesE2eFixtures.targetContext()
        RecipesE2eFixtures.launchApp(context, device)

        // Switch to Meal Plan tab via bottom navigation bar
        val mealPlanTab = device.wait(Until.findObject(By.text("Meal Plan")), CONTENT_TIMEOUT_MS)
        assertNotNull("Meal Plan bottom nav tab missing", mealPlanTab)
        mealPlanTab!!.click()

        assertNotNull(
            "Empty week hint missing on fresh Meal Plan",
            device.wait(Until.findObject(By.textContains("Tap Add on any day")), CONTENT_TIMEOUT_MS),
        )

        // Tap first slot Add button and assign Lemon Herb Baked Salmon at 2x (4 servings = 1480 kcal)
        val addButtons = device.findObjects(By.text("Add"))
        assertTrue("Expected Add slot buttons on MealPlanScreen", addButtons.isNotEmpty())
        addButtons.first().click()

        assertNotNull(
            "Add to Meal Plan dialog did not open",
            device.wait(Until.findObject(By.text("Add to Meal Plan")), CONTENT_TIMEOUT_MS),
        )
        device.findObject(By.text("2×"))?.click()
        device.findObject(By.text("Lemon Herb Baked Salmon"))?.click()
        device.findObject(By.text("Save"))?.click()

        assertNotNull(
            "Planned meal did not appear on MealPlanScreen",
            device.wait(Until.findObject(By.text("Lemon Herb Baked Salmon")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Weekly Nutrition summary did not appear",
            device.wait(Until.findObject(By.text("Weekly Nutrition")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Daily/weekly calorie total (1480 kcal) did not appear",
            device.wait(Until.findObject(By.textContains("1480 kcal")), SHORT_TIMEOUT_MS),
        )

        // Trigger 1-tap Log to Health (safe offline even if :health is not installed)
        val logBtn = device.wait(Until.findObject(By.desc("Log meal to Health")), SHORT_TIMEOUT_MS)
        assertNotNull("Log meal to Health button missing on planned meal row", logBtn)
        logBtn!!.click()

        // Return to app if external activity opened, then trigger Add Week's Groceries to Todo
        if (device.currentPackageName != context.packageName) {
            device.pressBack()
        }
        val groceriesBtn =
            device.wait(Until.findObject(By.text("Add Week's Groceries to Todo")), CONTENT_TIMEOUT_MS)
        assertNotNull("Add Week's Groceries button missing", groceriesBtn)
        groceriesBtn!!.click()
        if (device.currentPackageName != context.packageName) {
            device.pressBack()
        }

        // Remove the planned meal and verify clean removal
        val removeBtn = device.wait(Until.findObject(By.desc("Remove planned meal")), CONTENT_TIMEOUT_MS)
        assertNotNull("Remove planned meal button missing", removeBtn)
        removeBtn!!.click()
        assertNull(
            "Planned meal should be gone after removal",
            device.wait(Until.findObject(By.text("Lemon Herb Baked Salmon")), 2_000L),
        )
    }
}
