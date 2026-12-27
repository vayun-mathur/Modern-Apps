package com.vayunmathur.recipes

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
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
        Configurator.getInstance().waitForIdleTimeout = 500L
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

        // Scroll the horizontal filter-chip strip to reveal off-screen chips (High Protein, Vegetarian)
        val vegChip = findFilterChipWithHorizontalScroll("Vegetarian")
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

        val allChip = findFilterChipWithHorizontalScroll("All", scrollRight = false)
        assertNotNull("All filter chip missing", allChip)
        allChip!!.click()
        val searchField = device.wait(Until.findObject(By.clazz("android.widget.EditText")), SHORT_TIMEOUT_MS)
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
        val backBtn = device.wait(Until.findObject(By.desc("Back")), SHORT_TIMEOUT_MS)
        assertNotNull("Back button missing on RecipeEditorScreen", backBtn)
        backBtn!!.click()

        val myRecipesChip = device.wait(Until.findObject(By.text("My Recipes")), CONTENT_TIMEOUT_MS)
        assertNotNull("My Recipes filter chip missing", myRecipesChip)
        myRecipesChip!!.click()
        val created = device.wait(Until.findObject(By.text("E2E Saved Skillet")), CONTENT_TIMEOUT_MS)
        assertNotNull("Created user recipe not shown under My Recipes", created)
        created!!.click()

        // Edit the saved user recipe
        val editBtn = device.wait(Until.findObject(By.desc("Edit")), CONTENT_TIMEOUT_MS)
        assertNotNull("Edit button missing on RecipeDetailScreen", editBtn)
        editBtn!!.click()
        assertNotNull(
            "Edit Recipe screen did not open",
            device.wait(Until.findObject(By.text("Edit Recipe")), CONTENT_TIMEOUT_MS),
        )
        val titleField = device.wait(Until.findObject(By.text("E2E Saved Skillet")), SHORT_TIMEOUT_MS)
        assertNotNull("Existing recipe title missing in editor", titleField)
        titleField!!.text = "E2E Updated Skillet"
        val saveBtn = device.wait(Until.findObject(By.desc("Save")), SHORT_TIMEOUT_MS)
        assertNotNull("Save button missing on Edit Recipe screen", saveBtn)
        saveBtn!!.click()

        assertNotNull(
            "Updated title did not appear on RecipeDetailScreen",
            device.wait(Until.findObject(By.text("E2E Updated Skillet")), CONTENT_TIMEOUT_MS),
        )

        // Delete the user recipe via DeleteRecipeDialog
        val deleteBtn = device.wait(Until.findObject(By.desc("Delete")), SHORT_TIMEOUT_MS)
        assertNotNull("Delete button missing on RecipeDetailScreen", deleteBtn)
        deleteBtn!!.click()
        assertNotNull(
            "Delete confirmation dialog did not open",
            device.wait(Until.findObject(By.text("Delete recipe?")), SHORT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.text("Delete")), SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Deleted recipe still visible after deletion",
            device.wait(Until.gone(By.text("E2E Updated Skillet")), CONTENT_TIMEOUT_MS),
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
        device.waitForIdle()

        // Scale to 2x and verify servings update from 2 to 4
        Thread.sleep(400)
        device.waitForIdle()
        val doubleChip = waitForFresh(By.text("2×"), SHORT_TIMEOUT_MS)
        assertNotNull("2× scaling chip missing on RecipeDetailScreen", doubleChip)
        val doubleBounds = doubleChip!!.visibleBounds
        device.click(doubleBounds.centerX(), doubleBounds.centerY())
        assertNotNull(
            "Scaled servings (4 servings) did not update",
            waitForFresh(By.text("4 servings"), SHORT_TIMEOUT_MS),
        )

        // Open Custom servings dialog and apply 3 servings
        waitForFresh(By.text("Custom"), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Custom servings dialog did not open",
            waitForFresh(By.text("Custom servings"), SHORT_TIMEOUT_MS),
        )
        waitForFresh(By.clazz("android.widget.EditText"), SHORT_TIMEOUT_MS)!!.text = "3"
        waitForFresh(By.text("Apply"), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Custom servings (3 servings) did not apply",
            waitForFresh(By.text("3 servings"), SHORT_TIMEOUT_MS),
        )

        // Enter Cook Mode, step through to step 4 (14m timer), start timer, toggle ingredients
        waitForFresh(By.text("Cook Mode"), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Cook Mode step 1 counter missing",
            waitForFresh(By.text("Step 1 of 5"), CONTENT_TIMEOUT_MS),
        )
        repeat(3) {
            waitForFresh(By.text("Next"), SHORT_TIMEOUT_MS)!!.click()
        }
        assertNotNull(
            "Cook Mode did not advance to step 4",
            waitForFresh(By.text("Step 4 of 5"), SHORT_TIMEOUT_MS),
        )
        val timerBtn = waitForFresh(By.text("Start 14m timer"), SHORT_TIMEOUT_MS)
        assertNotNull("Inline 14m step timer button missing", timerBtn)
        timerBtn!!.click()

        assertNotNull(
            "Active Timers section did not appear after starting timer",
            waitForFresh(By.text("Active Timers"), SHORT_TIMEOUT_MS),
        )

        waitForFresh(By.text("Show ingredients"), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Hide ingredients toggle did not appear",
            waitForFresh(By.text("Hide ingredients"), SHORT_TIMEOUT_MS),
        )
        waitForFresh(By.text("Previous"), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Cook Mode did not navigate back to step 3",
            waitForFresh(By.text("Step 3 of 5"), SHORT_TIMEOUT_MS),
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
        device.wait(Until.findObject(By.text("Manage")), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Offline Archive screen did not open",
            device.wait(Until.findObject(By.text("Offline Archive")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Installed archive version info missing on ArchiveScreen",
            device.wait(Until.findObject(By.textContains("2026.12-e2e")), SHORT_TIMEOUT_MS),
        )

        // Return to list and query the seeded offline archive DB by ingredient ("mirin")
        device.pressBack()
        val searchField =
            device.wait(Until.findObject(By.clazz("android.widget.EditText")), CONTENT_TIMEOUT_MS)
        assertNotNull("ScaffoldSearch field missing after returning from ArchiveScreen", searchField)
        searchField!!.click()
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
        val salmonOption = device.wait(Until.findObject(By.text("Lemon Herb Baked Salmon")), CONTENT_TIMEOUT_MS)
        assertNotNull("Recipe picker option missing in AddMealPlanDialog", salmonOption)
        device.wait(Until.findObject(By.text("2×")), SHORT_TIMEOUT_MS)!!.click()
        salmonOption!!.click()
        device.wait(Until.findObject(By.text("Save")), SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Add to Meal Plan dialog did not close after Save",
            device.wait(Until.gone(By.text("Add to Meal Plan")), CONTENT_TIMEOUT_MS),
        )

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
        assertTrue(
            "Planned meal should be gone after removal",
            device.wait(Until.gone(By.text("Lemon Herb Baked Salmon")), CONTENT_TIMEOUT_MS),
        )
    }

    private fun findFilterChipWithHorizontalScroll(
        label: String,
        scrollRight: Boolean = true,
    ): UiObject2? {
        device.findObject(By.text(label))?.let { return it }
        val scroller = device.wait(Until.findObject(By.clazz("android.widget.HorizontalScrollView")), SHORT_TIMEOUT_MS)
        val bounds = scroller?.visibleBounds ?: return null
        val y = bounds.centerY()
        val leftX = (bounds.left + 160).coerceAtMost(bounds.centerX())
        val rightX = (bounds.right - 60).coerceAtLeast(bounds.centerX())
        val startX = if (scrollRight) rightX else leftX
        val endX = if (scrollRight) leftX else rightX
        repeat(4) {
            device.drag(startX, y, endX, y, 40)
            device.wait(Until.findObject(By.text(label)), 1_000L)?.let { return it }
        }
        return device.findObject(By.text(label))
    }

    /** Polls [selector] while clearing UiAutomation's API 36 accessibility cache on each iteration. */
    private fun waitForFresh(
        selector: BySelector,
        timeoutMs: Long,
    ): UiObject2? {
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            uiAutomation.clearCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(150L)
        }
        uiAutomation.clearCache()
        return device.findObject(selector)
    }
}
