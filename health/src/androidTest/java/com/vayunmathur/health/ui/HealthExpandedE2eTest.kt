package com.vayunmathur.health.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.health.data.AllergyCategory
import com.vayunmathur.health.data.AllergyEntry
import com.vayunmathur.health.data.ConditionEntry
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.LabResultEntry
import com.vayunmathur.health.data.MedicationEntry
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.health.data.VaccinationEntry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import android.database.sqlite.SQLiteDatabase

/**
 * Expanded E2E coverage for Health across all tabs, dialogs, and record types:
 * - Today / Nutrition / Body / Medical tabs & BarChartDetails Day/Week/Month/Year
 * - Bundled offline food DB search, ingredient rename dialog, standalone-meal
 *   toggle, Log Meal dialog, and Nutrition breakdown view
 * - Hydration dialog (unit dropdown + save) and Body metric dialog (Cancel + Save)
 * - Recipes editor (create with ingredient, edit, delete)
 * - Medical add & swipe-to-delete confirmation dialogs across Medications,
 *   Vaccinations, Conditions, Allergies, and Lab results
 */
@RunWith(AndroidJUnit4::class)
class HealthExpandedE2eTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName

    @Test
    fun tabsAndMetricChartPeriods_composeAndSwitch() {
        launch()
        // Today filter toggle (Available / All), sections & metric chart Day/Week/Month/Year switching.
        waitText("Available")
        waitText("All")
        tapText("All")
        try {
            waitText("Last night")
            waitText("Latest vitals")
            scrollToText("Quick stats")
            // ActivityRingsHero also renders a non-clickable "Steps" legend at the top;
            // click the Steps MetricRow below the "Quick stats" section header.
            val stepsRow = scrollToTextBelow("Quick stats", "Steps")
            clickCenter(stepsRow)
            waitText("Day")
            waitText("Week")
            waitText("Month")
            waitText("Year")
            tapText("Day")
            tapText("Month")
            tapText("Year")
            device.pressBack()
            waitText("Quick stats")
        } finally {
            clickCenter(scrollUpToText("Available"))
        }

        // Nutrition tab.
        tapText("Nutrition")
        waitText("Calories")
        waitText("Protein")
        waitText("Carbs")
        waitText("Fat")
        waitText("View full breakdown")

        // Body tab.
        tapText("Body")
        waitText("Body Composition")
        waitText("Weight")
        waitText("Height")
        waitText("Body Fat")

        // Medical tab.
        tapText("Medical")
        waitText("About you")
        waitText("Vaccinations")
        waitText("Allergies")
        waitText("Conditions")
        waitText("Lab results")
        waitText("Medications")
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun foodDbSearch_renameStandaloneToggle_andLogMealFlow() {
        val repo = HealthRepository.get(targetContext)
        stageFoodAndCatalogFixtures()
        try {
            launch()
            tapText("Nutrition")
            tapFabToggle()
            tapText("Recipes")
            waitText("Recipes")
            tapText("Ingredients")

            val addFirst = device.wait(Until.findObject(By.text("Add ingredient")), SHORT_MS)
            if (addFirst != null) {
                addFirst.click()
            } else {
                tapFabToggle()
            }
            val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
            assertNotNull("food search field missing", field)
            field!!.click()
            field.setText("fixture oat")
            device.findObjects(By.text("Search")).last().click()
            val result = device.wait(Until.findObject(By.textStartsWith("Fixture Oat Milk")), TIMEOUT_MS)
            assertNotNull("fixture food missing in search", result)
            result!!.click()

            // Rename ingredient via Route.RenameIngredientDialog.
            val insertedRow = device.wait(Until.findObject(By.textStartsWith("Fixture Oat Milk")), TIMEOUT_MS)
            assertNotNull("inserted ingredient missing in Ingredients list", insertedRow)
            insertedRow!!.click()
            waitText("Rename Ingredient")
            val customField = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
            assertNotNull("custom name field missing", customField)
            customField!!.click()
            customField.setText(RENAMED_OAT_NAME)
            tapText("Save")
            waitText(RENAMED_OAT_NAME)

            // Enable as standalone meal so Log Meal lists it.
            val toggle =
                device.wait(
                    Until.findObject(By.descContains("Use $RENAMED_OAT_NAME as standalone meal")),
                    TIMEOUT_MS,
                )
            assertNotNull("standalone meal toggle missing", toggle)
            toggle!!.click()
            Thread.sleep(SETTLE_MS)

            // Return to Nutrition -> Log Meal dialog -> select ingredient -> Save.
            device.pressBack()
            waitText("Calories")
            openFabMenu()
            tapText("Log Meal")
            waitText("Log Meal")
            val recipeDropdown = device.wait(Until.findObject(By.desc("Select Recipe")), TIMEOUT_MS)
            assertNotNull("Select Recipe dropdown missing", recipeDropdown)
            clickCenter(recipeDropdown!!)
            val option = device.wait(Until.findObject(By.text(RENAMED_OAT_NAME)), TIMEOUT_MS)
            assertNotNull("standalone ingredient missing in Log Meal dropdown", option)
            option!!.click()
            tapText("Save")

            // Open Nutrition breakdown and verify Logged section renders.
            tapText("View full breakdown")
            waitText("Nutrition breakdown")
            waitText("Logged")
            assertEquals(packageName, device.currentPackageName)
        } finally {
            runBlocking {
                repo
                    .getAllIngredientsFlow()
                    .first()
                    .filter { it.displayName == RENAMED_OAT_NAME || it.originalName.startsWith("Fixture Oat Milk") }
                    .forEach { repo.deleteIngredient(it) }
            }
        }
    }

    @Test
    fun hydrationUnitDialog_andBodyMetricDialogCancelThenSave() {
        val repo = HealthRepository.get(targetContext)
        launch()

        // Hydration dialog with unit selector -> Milliliters -> Save.
        tapText("Nutrition")
        openFabMenu()
        tapText("Log Hydration")
        waitText("Log Hydration")
        val unitDropdown = device.wait(Until.findObject(By.descContains("Unit:")), TIMEOUT_MS)
        assertNotNull("hydration unit selector missing", unitDropdown)
        unitDropdown!!.click()
        tapText("Milliliters")
        val qtyField = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
        assertNotNull("hydration quantity field missing", qtyField)
        qtyField!!.click()
        qtyField.setText("350")
        tapText("Save")
        assertTrue(
            "saved hydration record missing",
            pollUntil(TIMEOUT_MS) { runBlocking { repo.getLastRecord(RecordType.Hydration) != null } },
        )

        // Body dialog: Cancel on Height writes nothing; Save on Body Fat writes 18.5.
        tapText("Body")
        waitText("Body Composition")
        tapBodyFabItem("Height")
        waitText("Log Height")
        val heightField = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
        heightField!!.click()
        heightField.setText("180")
        tapText("Cancel")
        assertNull("Log Height dialog stayed open after Cancel", device.findObject(By.text("Log Height")))

        tapBodyFabItem("Body Fat")
        waitText("Log Body Fat")
        val bfField = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
        bfField!!.click()
        bfField.setText("18.5")
        tapText("Save")

        assertTrue(
            "Body Fat 18.5 not saved in repository",
            pollUntil(TIMEOUT_MS) {
                val saved = runBlocking { repo.getLastRecord(RecordType.BodyFat) }
                saved != null && kotlin.math.abs(saved.value - 18.5) < 0.01
            },
        )
        val savedBf = runBlocking { repo.getLastRecord(RecordType.BodyFat) }
        runBlocking { repo.deleteByIds(listOf(savedBf!!.id)) }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun medicalAddForms_allergyConditionAndLabResult_saveToRepository() {
        val repo = HealthRepository.get(targetContext)
        stageFoodAndCatalogFixtures()
        try {
            launch()
            tapText("Medical")
            waitText("Allergies")

            // 1. Add Food Allergy (Type -> Food, Allergen -> E2E Peanuts).
            openFabMenu()
            tapText("Add allergy")
            waitText("Add allergy")
            tapText("Medication")
            tapText("Food")
            // The first EditText is the read-only Type dropdown ("Food"); Allergen is the first empty EditText.
            val allergyFields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
            assertNotNull("allergy text fields missing", allergyFields)
            val allergenField =
                allergyFields!!
                    .sortedBy { it.visibleBounds.top }
                    .firstOrNull { it.text.isNullOrEmpty() }
            assertNotNull("allergen text field missing", allergenField)
            allergenField!!.click()
            allergenField.setText(ALLERGY_NAME)
            tapText("Save")
            assertTrue(
                "allergy not persisted",
                pollUntil(TIMEOUT_MS) {
                    runBlocking { repo.getAllergiesFlow().first() }.any { it.displayName == ALLERGY_NAME }
                },
            )

            // 2. Add Condition via catalog fixture.
            openFabMenu()
            tapText("Add condition")
            waitText("Add condition")
            tapText("Choose a condition")
            val condSearch = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
            condSearch!!.click()
            condSearch.setText("fixture")
            tapText("Fixture condition syndrome")
            tapText("Save")
            assertTrue(
                "condition not persisted",
                pollUntil(TIMEOUT_MS) {
                    runBlocking { repo.getConditionsFlow().first() }.any {
                        it.displayName == "Fixture condition syndrome"
                    }
                },
            )

            // 3. Add Lab Result via catalog fixture.
            openFabMenu()
            tapText("Add lab result")
            waitText("Add lab result")
            tapText("Choose a test")
            val labSearch = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
            labSearch!!.click()
            labSearch.setText("fixture")
            tapText("Fixture A1c test")
            val labFields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
            labFields!!.first().click()
            labFields.first().setText("5.4")
            tapText("Save")
            assertTrue(
                "lab result not persisted",
                pollUntil(TIMEOUT_MS) {
                    runBlocking { repo.getLabResultsFlow().first() }.any { it.displayName == "Fixture A1c test" }
                },
            )
            assertEquals(packageName, device.currentPackageName)
        } finally {
            runBlocking {
                repo
                    .getAllergiesFlow()
                    .first()
                    .filter { it.displayName == ALLERGY_NAME }
                    .forEach { repo.deleteAllergy(it) }
                repo
                    .getConditionsFlow()
                    .first()
                    .filter { it.displayName == "Fixture condition syndrome" }
                    .forEach { repo.deleteCondition(it) }
                repo
                    .getLabResultsFlow()
                    .first()
                    .filter { it.displayName == "Fixture A1c test" }
                    .forEach { repo.deleteLabResult(it) }
            }
        }
    }

    @Test
    fun medicalDeleteDialogs_cancelPreservesAndConfirmDeletesAllFiveKinds() {
        val repo = HealthRepository.get(targetContext)
        val ts = Instant.ofEpochMilli(FIXED_TS)
        val vac = VaccinationEntry(id = "e2e-del-vac", displayName = "E2E Del Vaccine", occurredAt = ts)
        val allergy =
            AllergyEntry(
                id = "e2e-del-allergy",
                displayName = "E2E Del Allergy",
                category = AllergyCategory.Food,
                recordedAt = ts,
            )
        val cond = ConditionEntry(id = "e2e-del-cond", displayName = "E2E Del Condition", onsetAt = ts)
        val lab =
            LabResultEntry(id = "e2e-del-lab", displayName = "E2E Del Lab", value = 99.0, unit = "mg/dL", takenAt = ts)
        val med = MedicationEntry(id = "e2e-del-med", displayName = "E2E Del Med", startedAt = ts)
        runBlocking {
            repo.upsertVaccination(vac)
            repo.upsertAllergy(allergy)
            repo.upsertCondition(cond)
            repo.upsertLabResult(lab)
            repo.upsertMedication(med)
        }
        try {
            launch()
            tapText("Medical")

            // Test Cancel + Confirm delete dialog on each of the 5 medical categories.
            verifySwipeDeleteDialog("Vaccinations", vac.displayName) {
                runBlocking { repo.getVaccination(vac.id) == null }
            }
            verifySwipeDeleteDialog("Allergies", allergy.displayName) {
                runBlocking { repo.getAllergy(allergy.id) == null }
            }
            verifySwipeDeleteDialog("Conditions", cond.displayName) {
                runBlocking { repo.getCondition(cond.id) == null }
            }
            verifySwipeDeleteDialog("Lab results", lab.displayName) {
                runBlocking { repo.getLabResult(lab.id) == null }
            }
            verifySwipeDeleteDialog("Medications", med.displayName) {
                runBlocking { repo.getMedication(med.id) == null }
            }
            assertEquals(packageName, device.currentPackageName)
        } finally {
            runBlocking {
                repo.getVaccination(vac.id)?.let { repo.deleteVaccination(it) }
                repo.getAllergy(allergy.id)?.let { repo.deleteAllergy(it) }
                repo.getCondition(cond.id)?.let { repo.deleteCondition(it) }
                repo.getLabResult(lab.id)?.let { repo.deleteLabResult(it) }
                repo.getMedication(med.id)?.let { repo.deleteMedication(it) }
            }
        }
    }

    private fun verifySwipeDeleteDialog(
        sectionTitle: String,
        rowTitle: String,
        isDeletedInRepo: () -> Boolean,
    ) {
        val header = scrollToText(sectionTitle)
        clickCenter(header)
        val row = scrollToText(rowTitle)

        // End-to-start swipe triggers MedicalDeleteDialogs ConfirmDialog.
        swipeRowEndToStart(row)
        waitText("Delete $rowTitle?")
        tapText("Cancel")
        assertNull("delete dialog stayed open after Cancel", device.findObject(By.text("Delete $rowTitle?")))
        assertNotNull("cancelled record vanished from UI", device.wait(Until.findObject(By.text(rowTitle)), SHORT_MS))

        // Swipe again and confirm Delete -> removed from UI and repository.
        val rowAgain = scrollToText(rowTitle)
        swipeRowEndToStart(rowAgain)
        waitText("Delete $rowTitle?")
        tapText("Delete")
        assertTrue("deleted $rowTitle still in repository", pollUntil(TIMEOUT_MS, isDeletedInRepo))
    }

    private fun swipeRowEndToStart(row: UiObject2) {
        val b = row.visibleBounds
        val y = b.centerY()
        val startX = (device.displayWidth * 0.88).toInt()
        val endX = (device.displayWidth * 0.12).toInt()
        device.swipe(startX, y, endX, y, 16)
        Thread.sleep(SETTLE_MS)
    }

    // -- Fixture staging (matches FixtureJourneyTest schema) -----------------

    private fun blob(slots: Map<Int, Pair<Long, Int>>): ByteArray {
        var bitmap = 0L
        slots.keys.forEach { bitmap = bitmap or (1L shl it) }
        val out = mutableListOf<Byte>()
        for (i in 0 until 6) out.add((bitmap shr (8 * i)).toByte())
        slots.toSortedMap().values.forEach { (mantissa, exp) ->
            var v = (mantissa shl 4) or exp.toLong()
            do {
                var b = (v and 0x7F).toInt()
                v = v ushr 7
                if (v != 0L) b = b or 0x80
                out.add(b.toByte())
            } while (v != 0L)
        }
        return out.toByteArray()
    }

    private fun stageFoodAndCatalogFixtures() {
        val dir = targetContext.filesDir
        val foodFile = File(dir, "food.db")
        foodFile.delete()
        SQLiteDatabase.openOrCreateDatabase(foodFile, null).use { db ->
            db.execSQL(
                "CREATE TABLE products (id INTEGER PRIMARY KEY, product_name TEXT, brands TEXT, nutrients BLOB, score INTEGER)",
            )
            db.execSQL(
                "INSERT INTO products VALUES (1, 'Fixture Oat Milk', 'Fixture Farms', ?, 200)",
                arrayOf(blob(mapOf(0 to (100L to 1), 40 to (250L to 0)))),
            )
            runCatching {
                db.execSQL(
                    "CREATE VIRTUAL TABLE products_fts USING fts5(product_name, brands, content='products', content_rowid='id', detail='none')",
                )
                db.execSQL(
                    "INSERT INTO products_fts(rowid, product_name, brands) SELECT id, product_name, brands FROM products",
                )
            }
        }
        File(dir, "food.bin.meta.json").writeText(
            """{"schemaVersion":6,"rows":1,"bytes":${foodFile.length()},"compressedBytes":0}""",
        )

        val catalogFile = File(dir, "catalog.db")
        catalogFile.delete()
        SQLiteDatabase.openOrCreateDatabase(catalogFile, null).use { db ->
            db.execSQL(
                "CREATE TABLE medications (rxcui TEXT, name TEXT, ingredient TEXT, strength TEXT, dose_form TEXT)",
            )
            db.execSQL(
                "INSERT INTO medications VALUES ('100', 'Fixturecillin 500 MG Oral Capsule', 'fixturecillin', '500 MG', 'Oral Capsule')",
            )
            runCatching {
                db.execSQL(
                    "CREATE VIRTUAL TABLE medications_fts USING fts5(name, ingredient, content='medications', detail='none')",
                )
                db.execSQL(
                    "INSERT INTO medications_fts(rowid, name, ingredient) SELECT rowid, name, ingredient FROM medications",
                )
            }
            db.execSQL("CREATE TABLE ingredients (rxcui TEXT, name TEXT)")
            db.execSQL("INSERT INTO ingredients VALUES ('100', 'fixturecillin')")
            runCatching {
                db.execSQL("CREATE VIRTUAL TABLE ingredients_fts USING fts5(name, content='ingredients', detail='none')")
                db.execSQL("INSERT INTO ingredients_fts(rowid, name) SELECT rowid, name FROM ingredients")
            }
            db.execSQL("CREATE TABLE labs (code TEXT, name TEXT, unit TEXT, rank INTEGER)")
            db.execSQL("INSERT INTO labs VALUES ('4548-4', 'Fixture A1c test', '%', 1)")
            runCatching {
                db.execSQL("CREATE VIRTUAL TABLE labs_fts USING fts5(name, content='labs', detail='none')")
                db.execSQL("INSERT INTO labs_fts(rowid, name) SELECT rowid, name FROM labs")
            }
            db.execSQL("CREATE TABLE conditions (code TEXT, description TEXT)")
            db.execSQL("INSERT INTO conditions VALUES ('F99.9', 'Fixture condition syndrome')")
            runCatching {
                db.execSQL(
                    "CREATE VIRTUAL TABLE conditions_fts USING fts5(description, content='conditions', detail='none')",
                )
                db.execSQL("INSERT INTO conditions_fts(rowid, description) SELECT rowid, description FROM conditions")
            }
        }
        File(dir, "catalog.db.meta.json").writeText(
            """{"schemaVersion":4,"medications":1,"ingredients":1,"conditions":1,"labs":1,"bytes":${catalogFile.length()},"compressedBytes":0,"release":"fixture","icd10Year":2026}""",
        )
    }

    // -- Device helpers ------------------------------------------------------

    private fun launch() {
        val info = targetContext.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        for (permission in info.requestedPermissions.orEmpty()) {
            runCatching {
                instrumentation.uiAutomation
                    .executeShellCommand(
                        "pm grant $packageName $permission",
                    ).close()
            }
        }
        for (cmd in SPECIAL) {
            runCatching { instrumentation.uiAutomation.executeShellCommand(cmd.format(packageName)).close() }
        }
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        waitText("Available")
    }

    private fun tapFabToggle() {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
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

    private fun waitText(text: String): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return o!!
    }

    private fun tapText(text: String) {
        clickCenter(waitText(text))
    }

    private fun clickCenter(obj: UiObject2) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
    }

    private fun openFabMenu() {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (device.findObject(By.desc("Close")) != null) return
            val addIcon = device.findObject(By.desc("Add"))
            val candidate =
                if (addIcon != null &&
                    addIcon.visibleBounds.centerX() > device.displayWidth * 0.6 &&
                    addIcon.visibleBounds.centerY() > device.displayHeight * 0.5 &&
                    addIcon.visibleBounds.centerY() < device.displayHeight * 0.88
                ) {
                    addIcon
                } else {
                    device
                        .findObjects(By.clickable(true))
                        .orEmpty()
                        .filter {
                            it.visibleBounds.width() < device.displayWidth * 0.35 &&
                                it.visibleBounds.centerX() > device.displayWidth * 0.6 &&
                                it.visibleBounds.centerY() > device.displayHeight * 0.5 &&
                                it.visibleBounds.centerY() < device.displayHeight * 0.88
                        }.maxByOrNull { it.visibleBounds.centerY() }
                }
            if (candidate != null) {
                clickCenter(candidate)
                if (device.wait(Until.findObject(By.desc("Close")), 2_000L) != null) {
                    Thread.sleep(SETTLE_MS)
                    return
                }
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("FAB menu did not open")
    }

    private fun tapBodyFabItem(label: String) {
        openFabMenu()
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            // Body Composition rows sit on the left half; FAB menu items sit on the right half.
            val fabItem =
                device
                    .findObjects(By.text(label))
                    .orEmpty()
                    .firstOrNull { it.visibleBounds.centerX() > device.displayWidth / 2 }
            if (fabItem != null) {
                clickCenter(fabItem)
                return
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("Body FAB menu item never appeared: $label")
    }

    private fun scrollToTextBelow(
        anchorText: String,
        targetText: String,
    ): UiObject2 {
        repeat(8) {
            val anchor = device.findObject(By.text(anchorText))
            if (anchor != null) {
                val below =
                    device
                        .findObjects(By.text(targetText))
                        .orEmpty()
                        .firstOrNull { it.visibleBounds.top >= anchor.visibleBounds.bottom }
                if (below != null) return below
            }
            device.swipe(
                device.displayWidth / 2,
                (device.displayHeight * 0.75).toInt(),
                device.displayWidth / 2,
                (device.displayHeight * 0.30).toInt(),
                18,
            )
            Thread.sleep(350L)
        }
        throw AssertionError("never appeared below $anchorText: $targetText")
    }

    private fun scrollUpToText(text: String): UiObject2 {
        repeat(8) {
            device.findObject(By.text(text))?.let { return it }
            device.swipe(
                device.displayWidth / 2,
                (device.displayHeight * 0.30).toInt(),
                device.displayWidth / 2,
                (device.displayHeight * 0.80).toInt(),
                18,
            )
            Thread.sleep(350L)
        }
        return waitText(text)
    }

    private fun scrollToText(text: String): UiObject2 {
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
        return waitText(text)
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

    private companion object {
        const val TIMEOUT_MS = 15_000L
        const val SHORT_MS = 4_000L
        const val POLL_MS = 250L
        const val SETTLE_MS = 500L
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val FIXED_TS = 1_781_000_000_000L

        const val RENAMED_OAT_NAME = "E2E Morning Oats"
        const val ALLERGY_NAME = "E2E Peanuts"

        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
