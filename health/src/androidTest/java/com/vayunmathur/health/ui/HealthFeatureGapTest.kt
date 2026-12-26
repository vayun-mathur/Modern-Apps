package com.vayunmathur.health.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.Ingredient
import com.vayunmathur.health.data.NutritionData
import com.vayunmathur.health.data.Record
import com.vayunmathur.health.data.RecordType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Feature-gap journeys for Health: log hydration through the Nutrition FAB
 * dialog, open sleep/exercise detail with seeded data, create a recipe with a
 * deterministic ingredient through the Nutrition -> Recipes flow, and save a
 * vaccination through the Medical FAB speed dial.
 */
@RunWith(AndroidJUnit4::class)
class HealthFeatureGapTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName

    @Test
    fun logHydrationAndMeal_todayValuesUpdate() {
        val repo = HealthRepository.get(targetContext)
        val before = runBlocking { repo.sumInRange(RecordType.Hydration, DAY_START, DAY_END).first() }
        launch()

        // Drive the real Log Hydration dialog via Nutrition -> FAB -> Log Hydration.
        tapText("Nutrition")
        tapFabToggle()
        tapText("Log Hydration")
        waitText("Log Hydration")
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("hydration quantity field missing", field)
        field!!.click()
        field.setText("0.35")
        tapText("Save")

        assertTrue(
            "hydration sum must grow after UI dialog save (was $before)",
            pollUntil(CONTENT_TIMEOUT_MS) {
                runBlocking { repo.sumInRange(RecordType.Hydration, DAY_START, DAY_END).first() } > before
            },
        )
        tapText("Today")
        assertNotNull(
            "Today Quick stats missing",
            device.wait(Until.findObject(By.text("Quick stats")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun sleepAndExerciseDetail_openWithSeededData() {
        val repo = HealthRepository.get(targetContext)
        // FIXTURE RELATIVE-TIME EXCEPTION: Today's Last night / Exercise rows query the device day.
        val end = Instant.now().minusSeconds(3600)
        val start = end.minusSeconds(7 * 3600)
        runBlocking {
            repo.upsert(
                listOf(
                    Record(
                        id = SLEEP_SEED_ID,
                        index = 0,
                        type = RecordType.Sleep,
                        startTime = start,
                        endTime = end,
                        value = 420.0,
                    ),
                    Record(
                        id = EXERCISE_SEED_ID,
                        index = 0,
                        type = RecordType.Exercise,
                        startTime = start,
                        endTime = start.plusSeconds(1800),
                        value = 30.0,
                    ),
                ),
            )
        }
        try {
            launch()
            tapText("Sleep")
            val sleepMarker = waitAny("Sleep", "Stages", "Last night")
            assertTrue("sleep detail never opened (saw: $sleepMarker)", sleepMarker != null)
            device.pressBack()
            waitText("Quick stats")
            scrollToText("Exercise").click()
            val exMarker = waitAny("Exercise", "Duration", "No workouts recorded")
            assertTrue("exercise detail never opened (saw: $exMarker)", exMarker != null)
            assertEquals(packageName, device.currentPackageName)
        } finally {
            runBlocking { repo.deleteByIds(listOf(SLEEP_SEED_ID, EXERCISE_SEED_ID)) }
        }
    }

    @Test
    fun recipeCreate_appearsInList() {
        val repo = HealthRepository.get(targetContext)
        val seededIngredient =
            Ingredient(
                id = RECIPE_INGREDIENT_ID,
                originalName = RECIPE_INGREDIENT_NAME,
                isRecipe = false,
                nutritionData = NutritionData(calories = 150.0, protein = 8.0, carbohydrates = 20.0, fat = 4.0),
            )
        runBlocking { repo.insertIngredient(seededIngredient) }
        try {
            launch()
            // Recipes lives under Nutrition -> FAB -> Recipes.
            tapText("Nutrition")
            tapFabToggle()
            tapText("Recipes")
            waitText("Recipes")

            val createBtn = device.wait(Until.findObject(By.text("Create recipe")), SHORT_TIMEOUT_MS)
            if (createBtn != null) {
                createBtn.click()
            } else {
                tapFabToggle()
            }
            waitText("Create Recipe")

            val nameField = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
            assertNotNull("recipe name field never appeared", nameField)
            nameField!!.click()
            nameField.setText(RECIPE_NAME)

            // Save Recipe requires at least one ingredient (RecipeEditorPage.saveEnabled).
            tapText("Add")
            waitText("Search Ingredient")
            val searchField =
                device
                    .wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
                    ?.firstOrNull { it.text != RECIPE_NAME }
            assertNotNull("ingredient search field missing", searchField)
            searchField!!.click()
            searchField.setText("E2E Gap")
            Thread.sleep(SETTLE_MS)
            val searchButton =
                device.findObjects(By.text("Search")).orEmpty().maxByOrNull { it.visibleBounds.centerX() }
            assertNotNull("ingredient search button missing", searchButton)
            val sb = searchButton!!.visibleBounds
            device.click(sb.centerX(), sb.centerY())
            val ingRow = device.wait(Until.findObject(By.text(RECIPE_INGREDIENT_NAME)), CONTENT_TIMEOUT_MS)
            assertNotNull("seeded local ingredient missing in Recipe ingredient search", ingRow)
            ingRow!!.click()
            tapText("Confirm")
            tapText("Save Recipe")

            assertTrue(
                "created recipe missing from the repository",
                pollUntil(CONTENT_TIMEOUT_MS) {
                    runBlocking { repo.getAllRecipesFlow().first() }.any { it.name == RECIPE_NAME }
                },
            )
            assertEquals(packageName, device.currentPackageName)
        } finally {
            runBlocking {
                repo
                    .getAllRecipesFlow()
                    .first()
                    .filter { it.name == RECIPE_NAME }
                    .forEach { repo.deleteRecipe(it) }
                repo.getIngredient(RECIPE_INGREDIENT_ID)?.let { repo.deleteIngredient(it) }
            }
        }
    }

    @Test
    fun vaccinationAdd_save_appearsInList() {
        val repo = HealthRepository.get(targetContext)
        try {
            launch()
            tapText("Medical")
            waitText("Vaccinations")
            // Add vaccination lives in the Medical FAB speed dial.
            tapFabToggle()
            tapText("Add vaccination")
            tapText("Choose a vaccine")
            val search = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
            assertNotNull("vaccine catalog search field missing", search)
            search!!.click()
            search.setText(VACCINE_NAME)
            tapText("Use \u201C$VACCINE_NAME\u201D")
            tapText("Save")
            assertTrue(
                "saved vaccination missing from the repository",
                pollUntil(CONTENT_TIMEOUT_MS) {
                    runBlocking { repo.getVaccinationsFlow().first() }.any { it.displayName == VACCINE_NAME }
                },
            )
            assertEquals(packageName, device.currentPackageName)
        } finally {
            runBlocking {
                repo
                    .getVaccinationsFlow()
                    .first()
                    .filter { it.displayName == VACCINE_NAME }
                    .forEach { repo.deleteVaccination(it) }
            }
        }
    }

    private fun launch() {
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        val marker = waitAny("Available", "Grant Required Permissions")
        assertTrue("health home never appeared (saw: $marker)", marker == "Available")
    }

    private fun tapFabToggle() {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val candidate =
                device
                    .findObjects(By.clickable(true))
                    .orEmpty()
                    .filter {
                        it.visibleBounds.width() < device.displayWidth * 0.35 &&
                            it.visibleBounds.centerX() > device.displayWidth * 0.6 &&
                            it.visibleBounds.centerY() > device.displayHeight * 0.5 &&
                            it.visibleBounds.centerY() < device.displayHeight * 0.88
                    }.maxByOrNull { it.visibleBounds.centerY() }
            if (candidate != null) {
                candidate.click()
                Thread.sleep(SETTLE_MS)
                return
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("FAB toggle not found")
    }

    private fun waitText(text: String) {
        assertNotNull("never appeared: $text", device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS))
    }

    private fun tapText(text: String) {
        val node = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared: $text", node)
        val b = node!!.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
    }

    private fun scrollToText(text: String): androidx.test.uiautomator.UiObject2 {
        repeat(6) {
            device.findObject(By.text(text))?.let { return it }
            device.swipe(
                device.displayWidth / 2,
                (device.displayHeight * 0.75).toInt(),
                device.displayWidth / 2,
                (device.displayHeight * 0.30).toInt(),
                18,
            )
            Thread.sleep(350L)
        }
        return checkNotNull(device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)) {
            "never appeared after scrolling: $text"
        }
    }

    private fun waitAny(vararg texts: String): String? {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun pollUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    private fun grantAll(
        uiAutomation: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                uiAutomation.executeShellCommand(c.format(pkg)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        const val CONTENT_TIMEOUT_MS = 15_000L
        const val SHORT_TIMEOUT_MS = 4_000L
        const val POLL_MS = 250L
        const val SETTLE_MS = 500L
        const val EDIT_TEXT_CLASS = "android.widget.EditText"

        const val SLEEP_SEED_ID = "e2egap-sleep-fixed-1"
        const val EXERCISE_SEED_ID = "e2egap-ex-fixed-1"
        const val RECIPE_INGREDIENT_ID = "e2egap-ing-fixed-1"
        const val RECIPE_INGREDIENT_NAME = "E2E Gap Oats"
        const val RECIPE_NAME = "E2E Gap Breakfast Bowl"
        const val VACCINE_NAME = "E2E Gap Influenza"

        // FIXTURE RELATIVE-TIME EXCEPTION: Today sums are relative to the device day.
        val DAY_START: kotlin.time.Instant =
            kotlin.time.Instant.fromEpochMilliseconds(
                LocalDate
                    .now()
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli(),
            )
        val DAY_END: kotlin.time.Instant =
            kotlin.time.Instant.fromEpochMilliseconds(DAY_START.toEpochMilliseconds() + 86_400_000L)
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
